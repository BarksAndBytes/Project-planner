package io.github.barksandbytes.workdashboard.export

// Word (.docx) export of a work summary (spec 8), built in the app with no outside library: a
// .docx is a ZIP of a few XML files. Always plain black on white, whatever theme is chosen.

private val BAD_XML = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\uFFFE\\uFFFF]")

private fun esc(s: String) = s.replace(BAD_XML, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun run(text: String, bold: Boolean = false, italic: Boolean = false, color: String? = null): String {
    val props = if (bold || italic || color != null) "<w:rPr>${if (bold) "<w:b/>" else ""}${if (italic) "<w:i/>" else ""}${color?.let { "<w:color w:val=\"$it\"/>" } ?: ""}</w:rPr>" else ""
    return "<w:r>$props<w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r>"
}

private fun para(runs: String, style: String? = null) = "<w:p>${style?.let { "<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>" } ?: ""}$runs</w:p>"
private fun heading(text: String) = para(run(text), "Heading1")
private fun bullet(runs: String) = para(runs, "ListBullet")
private fun muted(text: String) = run(text, color = "555555")

private fun table(header: List<String>, rows: List<List<String>>): String {
    fun cell(content: String, bold: Boolean) = "<w:tc><w:tcPr><w:tcW w:w=\"0\" w:type=\"auto\"/></w:tcPr><w:p>${run(content, bold)}</w:p></w:tc>"
    val borders = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>" }
    return "<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>$borders</w:tblBorders><w:tblCellMar><w:left w:w=\"80\" w:type=\"dxa\"/><w:right w:w=\"80\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr>" +
        "<w:tr>${header.joinToString("") { cell(it, true) }}</w:tr>" +
        rows.joinToString("") { r -> "<w:tr>${r.joinToString("") { cell(it, false) }}</w:tr>" } +
        "</w:tbl>"
}

fun summaryToDocxXml(s: Summary): String {
    val body = StringBuilder()
    fun proj(project: String) = if (project.isNotEmpty() && s.single == null) muted(" ($project)") else ""
    body.append(para(run(s.title), "Title"))
    body.append(para(muted("Prepared ${fmtDate(s.prepared)}${s.single?.let { " · ${it.type}: ${it.name}" } ?: ""}")))
    if (s.highlights.isNotEmpty()) {
        body.append(heading("Highlights"))
        for (x in s.highlights) body.append(bullet(run(x.text) + proj(x.project)))
    }
    if (s.totals.isNotEmpty()) {
        body.append(heading("By the numbers"))
        body.append(para(run(s.totals.joinToString("  ·  "), bold = true)))
    }
    if (s.results.isNotEmpty() || s.otherResults.isNotEmpty()) {
        body.append(heading("Results by impact"))
        for (g in s.results) {
            body.append(para(run(g.impact, bold = true)))
            for (x in g.items) body.append(bullet(run(x.text) + proj(x.project)))
        }
        if (s.otherResults.isNotEmpty()) {
            body.append(para(run("Other results", bold = true)))
            for (x in s.otherResults) body.append(bullet(run(x.text) + proj(x.project)))
        }
    }
    if (s.delivered.isNotEmpty()) {
        body.append(heading(s.projectsHeading))
        body.append(table(listOf("Type", "Project", "Stage reached", "Before → after"), s.delivered.map { listOf(it.type, it.name, it.stage, it.metric) }))
    }
    if (s.capability.isNotEmpty()) {
        body.append(heading("Capability built"))
        for (x in s.capability) body.append(bullet(run(x.text) + proj(x.project)))
    }
    if (s.recognition.isNotEmpty()) {
        body.append(heading("Recognition"))
        for (r in s.recognition) body.append(bullet(run("“${r.quote}”", italic = true) + muted(" (${listOf(r.from, fmtDate(r.date)).filter { it.isNotEmpty() }.joinToString(", ")})")))
    }
    if (s.tasks.isNotEmpty()) {
        body.append(heading("Tasks completed"))
        for (t in s.tasks) body.append(bullet(run(t.text) + proj(t.project)))
    }
    if (s.challenges.isNotEmpty()) {
        body.append(heading("Challenges handled"))
        for (c in s.challenges) body.append(bullet(run("Challenge: ", bold = true) + run(c.challenge) + (if (c.lesson.isNotEmpty()) run("  Lesson: ", bold = true) + run(c.lesson) else "") + proj(c.project)))
    }
    if (s.nextPriorities.isNotEmpty()) {
        body.append(heading("Next priorities"))
        for (n in s.nextPriorities) body.append(bullet(run(n.text) + proj(n.project) + (n.due?.let { muted(", due ${fmtDate(it)}") } ?: "")))
    }
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><w:body>$body" +
        "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1080\" w:right=\"1080\" w:bottom=\"1080\" w:left=\"1080\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
}

private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val CT = XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/><Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/><Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>"
private const val ROOT_RELS = XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>"
private const val DOC_RELS = XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/></Relationships>"
private const val STYLES = XML + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/><w:color w:val=\"000000\"/><w:lang w:val=\"en-US\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"80\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
    "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>" +
    "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/><w:pPr><w:spacing w:after=\"40\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"36\"/><w:szCs w:val=\"36\"/></w:rPr></w:style>" +
    "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"80\"/><w:outlineLvl w:val=\"0\"/><w:pBdr><w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"1\" w:color=\"999999\"/></w:pBdr></w:pPr><w:rPr><w:b/><w:sz w:val=\"26\"/><w:szCs w:val=\"26\"/></w:rPr></w:style>" +
    "<w:style w:type=\"paragraph\" w:styleId=\"ListBullet\"><w:name w:val=\"List Bullet\"/><w:basedOn w:val=\"Normal\"/><w:qFormat/><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr><w:spacing w:after=\"40\"/></w:pPr></w:style>" +
    "</w:styles>"
private const val NUMBERING = XML + "<w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\"singleLevel\"/><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"•\"/><w:lvlJc w:val=\"left\"/><w:pPr><w:ind w:left=\"360\" w:hanging=\"360\"/></w:pPr></w:lvl></w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>"

private fun coreProps(title: String, nowIso: String) = XML +
    "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><dc:title>${esc(title)}</dc:title><dc:creator>Work Dashboard</dc:creator><dcterms:created xsi:type=\"dcterms:W3CDTF\">$nowIso</dcterms:created></cp:coreProperties>"

/** The .docx file. [nowIso]: e.g. "2026-11-30T12:00:00Z". */
fun summaryToDocx(s: Summary, nowIso: String): ByteArray = zip(
    listOf(
        "[Content_Types].xml" to CT,
        "_rels/.rels" to ROOT_RELS,
        "docProps/core.xml" to coreProps(s.title, nowIso),
        "word/_rels/document.xml.rels" to DOC_RELS,
        "word/document.xml" to summaryToDocxXml(s),
        "word/styles.xml" to STYLES,
        "word/numbering.xml" to NUMBERING,
    ).map { (n, t) -> n to t.encodeToByteArray() },
)
