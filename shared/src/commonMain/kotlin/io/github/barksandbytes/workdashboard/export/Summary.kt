package io.github.barksandbytes.workdashboard.export

import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.model.LogEntry
import io.github.barksandbytes.workdashboard.model.PROJECT_TYPES
import io.github.barksandbytes.workdashboard.model.Project
import io.github.barksandbytes.workdashboard.model.describeChange
import io.github.barksandbytes.workdashboard.model.fmt
import io.github.barksandbytes.workdashboard.model.todayIso
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

// Work summary builder (spec 8). Written for a manager or performance review: leads with results
// and numbers, uses confident active wording, and stays factual: nothing is invented.

val RESULT_IMPACTS = listOf("time", "cost", "quality", "safety", "delivery")
private val IMPACT_LABEL = mapOf("time" to "Time", "cost" to "Cost", "quality" to "Quality", "safety" to "Safety", "delivery" to "Delivery")

data class Period(val from: String, val to: String, val label: String)

private val MONTH_NAMES = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
private val MONTH_SHORT = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "Nov 26, 2026" */
fun fmtDate(iso: String?): String {
    if (iso.isNullOrEmpty()) return ""
    val d = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso
    return "${MONTH_SHORT[d.month.number - 1]} ${d.dayOfMonth}, ${d.year}"
}

private fun pad(n: Int) = n.toString().padStart(2, '0')

private fun monthEnd(y: Int, m: Int): String {
    val last = when (m) {
        2 -> if ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    return "$y-${pad(m)}-${pad(last)}"
}

fun periodRange(kind: String, today: String = todayIso(), lastReviewDate: String? = null, from: String? = null, to: String? = null): Period {
    val y = today.substring(0, 4).toInt()
    val m = today.substring(5, 7).toInt()
    return when (kind) {
        "month" -> Period("$y-${pad(m)}-01", monthEnd(y, m), "${MONTH_NAMES[m - 1]} $y")
        "quarter" -> {
            val q = (m - 1) / 3
            Period("$y-${pad(q * 3 + 1)}-01", monthEnd(y, q * 3 + 3), "Q${q + 1} $y")
        }
        "year" -> Period("$y-01-01", "$y-12-31", y.toString())
        "review" -> {
            val f = lastReviewDate ?: "$y-01-01"
            Period(f, today, "Since ${fmtDate(f)}")
        }
        else -> {
            val f = from ?: "$y-${pad(m)}-01"
            val t = to ?: today
            Period(f, t, "${fmtDate(f)} to ${fmtDate(t)}")
        }
    }
}

// ---- Wording -----------------------------------------------------------------------

private val FILLER = Regex("^(?:i\\s+|we\\s+)?(?:was able to|were able to|managed to|finally|eventually|basically)\\s+", RegexOption.IGNORE_CASE)
private val PRONOUN_ED = Regex("^(?:i|we)\\s+(?=\\w+ed\\b)", RegexOption.IGNORE_CASE)

data class Reworded(val text: String, val changed: Boolean)

/**
 * Accomplishment wording: action, then result, then number. Keeps the user's words; only removes
 * filler, tightens weak openings, and adds the measured result if the text doesn't state it.
 */
fun reword(text: String, impactValue: Double? = null, impactUnit: String = ""): Reworded {
    val original = text.trim()
    var t = original.replace(Regex("\\s+"), " ").replace(Regex("[.!]+$"), "")
    t = t.replace(FILLER, "")
    t = t.replace(PRONOUN_ED, "")
    val rules = listOf<Pair<Regex, (MatchResult) -> String>>(
        Regex("^helped (?:out )?with\\s+(.+)$", RegexOption.IGNORE_CASE) to { m -> "Supported ${m.groupValues[1]}" },
        Regex("^got\\s+(.+?)\\s+(?:done|finished|completed)$", RegexOption.IGNORE_CASE) to { m -> "Completed ${m.groupValues[1]}" },
        Regex("^got\\s+(.+?)\\s+fixed$", RegexOption.IGNORE_CASE) to { m -> "Resolved ${m.groupValues[1]}" },
        Regex("^got\\s+(.+?)\\s+(?:working|running|going)$", RegexOption.IGNORE_CASE) to { m -> "Brought ${m.groupValues[1]} into service" },
        Regex("^fixed\\s+(.+)$", RegexOption.IGNORE_CASE) to { m -> "Resolved ${m.groupValues[1]}" },
    )
    for ((re, f) in rules) {
        val m = re.find(t) ?: continue
        t = f(m)
        break
    }
    if (impactValue != null) {
        val num = fmt(impactValue) + if (impactUnit.isNotEmpty()) " $impactUnit" else ""
        if (!t.contains(fmt(impactValue))) t += ", $num"
    }
    t = t.replaceFirstChar { it.uppercaseChar() }
    return Reworded(t, t != original.replace(Regex("[.!]+$"), ""))
}

// ---- Summary -----------------------------------------------------------------------

data class Line(val id: String, val text: String, val project: String, val reworded: Boolean)
data class ResultGroup(val impact: String, val items: List<Line>)
data class Delivered(val type: String, val name: String, val stage: String, val metric: String, val done: Boolean)
data class RecognitionItem(val id: String, val quote: String, val from: String, val date: String, val project: String)
data class Challenge(val id: String, val challenge: String, val lesson: String, val project: String)
data class Item(val text: String, val project: String, val due: String? = null)
data class Change(val id: String, val original: String, val reworded: String)
data class Single(val name: String, val type: String)

data class Summary(
    val title: String,
    val prepared: String,
    val period: Period,
    val single: Single?,
    val highlights: List<Line>,
    val totals: List<String>,
    val results: List<ResultGroup>,
    val otherResults: List<Line>,
    val delivered: List<Delivered>,
    val projectsHeading: String,
    val capability: List<Line>,
    val recognition: List<RecognitionItem>,
    val challenges: List<Challenge>,
    val tasks: List<Item>,
    val nextPriorities: List<Item>,
    val changes: List<Change>,
    val empty: Boolean,
)

data class SummaryOptions(
    val period: Period,
    val projectIds: List<String>? = null,
    val type: String? = null,
    val includeChallenges: Boolean = false,
    val includeTasks: Boolean = false,
    val includeRecognition: Boolean = true,
    val keepOriginal: Set<String> = emptySet(),
    val ownerName: String = "",
    val today: String = todayIso(),
)

private fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

fun buildSummary(store: Store, o: SummaryOptions): Summary {
    val period = o.period
    fun inPeriod(d: String?) = d != null && d.isNotEmpty() && d >= period.from && d <= period.to
    val projects = store.projects().filter { (o.projectIds == null || it.id in o.projectIds) && (o.type == null || it.type == o.type) }
    val projectIds = projects.map { it.id }.toSet()
    val byId = projects.associateBy { it.id }
    // General notes (no project) count when the summary covers all projects.
    val withGeneral = o.projectIds == null && o.type == null
    val entries = store.log().filter { (if (it.projectId != null) it.projectId in projectIds else withGeneral) && inPeriod(it.date) }
        .sortedWith(compareBy<LogEntry>({ it.date }, { it.createdAt }))
    val measurements = store.measurements().filter { it.projectId in projectIds && inPeriod(it.date) }
    val tasksDone = store.tasks().filter { it.projectId in projectIds && it.done && inPeriod(it.doneAt?.take(10)) }
    val touched = (entries.mapNotNull { it.projectId } + measurements.map { it.projectId } + tasksDone.map { it.projectId }).toSet()
    val active = projects.filter { it.id in touched }

    val changes = ArrayList<Change>()
    fun line(e: LogEntry): Line {
        val r = if (e.id in o.keepOriginal) Reworded(e.text.trim().replace(Regex("[.!]+$"), ""), false) else reword(e.text, e.impactValue, e.impactUnit)
        if (r.changed) changes += Change(e.id, e.text, r.text)
        return Line(e.id, r.text, byId[e.projectId]?.name ?: "", r.changed)
    }

    val successes = entries.filter { it.type == "success" }
    val ranked = successes.sortedWith(
        compareByDescending<LogEntry> { it.starred }.thenByDescending { it.impactValue ?: -1.0 }.thenByDescending { it.date },
    )
    val highlights = ranked.filter { it.starred || it.impactValue != null }.take(5).map(::line).toMutableList()
    for (p in active.filter { it.type == "ci" }) {
        if (highlights.size >= 5) break
        val last = store.latestMeasurement(p.id)
        val change = last?.let { describeChange(p.metric, p.unit, p.baseline, p.target, it.value) } ?: ""
        if (change.isNotEmpty() && p.baseline != null && last!!.value != p.baseline) highlights += Line("ci-${p.id}", change, p.name, false)
    }

    fun atFinal(p: Project) = p.atFinalStage
    val totals = ArrayList<String>()
    if (active.isNotEmpty()) totals += plural(active.size, "project")
    val fto = active.count { it.type == "fto" && (atFinal(it) || it.status == "Done") }
    if (fto > 0) totals += plural(fto, "first-time order") + " shipped"
    val auto = active.count { it.type == "auto" && (atFinal(it) || it.status == "Done") }
    if (auto > 0) totals += plural(auto, "automation project") + " handed off"
    val ciGains = active.count { p -> p.type == "ci" && measurements.any { it.projectId == p.id } }
    if (ciGains > 0) totals += plural(ciGains, "improvement project") + " with measured results"
    val sums = LinkedHashMap<String, Pair<String, Double>>()
    for (e in successes) {
        val v = e.impactValue ?: continue
        if (e.impactUnit.isBlank()) continue
        val key = e.impactUnit.trim().lowercase()
        sums[key] = e.impactUnit.trim() to ((sums[key]?.second ?: 0.0) + v)
    }
    for ((unit, total) in sums.values) totals += "est. ${fmt(total)} $unit"
    if (successes.isNotEmpty()) totals += plural(successes.size, "logged win")

    val results = RESULT_IMPACTS.map { k -> ResultGroup(IMPACT_LABEL.getValue(k), successes.filter { k in it.impact }.map(::line)) }.filter { it.items.isNotEmpty() }
    val grouped = successes.filter { e -> e.impact.any { it in RESULT_IMPACTS } }.map { it.id }.toSet()
    val capabilityEntries = successes.filter { "capability" in it.impact || "helped others" in it.impact }
    val capIds = capabilityEntries.map { it.id }.toSet()
    val otherResults = successes.filter { it.id !in grouped && it.id !in capIds }.map(::line)

    val delivered = active.map { p ->
        val last = if (p.type == "ci") store.latestMeasurement(p.id) else null
        Delivered(
            type = p.typeInfo.label,
            name = p.name,
            stage = if (p.stages.isNotEmpty()) p.stages[p.stage] else p.status,
            metric = last?.let { describeChange(p.metric, p.unit, p.baseline, p.target, it.value) } ?: "",
            done = atFinal(p) || p.status == "Done",
        )
    }.sortedWith(compareByDescending<Delivered> { it.done }.thenBy { it.name })

    val recognition = if (o.includeRecognition) {
        entries.filter { it.type == "recognition" }.map { RecognitionItem(it.id, it.text.trim(), it.from, it.date, byId[it.projectId]?.name ?: "") }
    } else emptyList()
    val challenges = if (o.includeChallenges) {
        entries.filter { it.type == "failure" }.map { Challenge(it.id, it.text.trim(), it.lesson, byId[it.projectId]?.name ?: "") }
    } else emptyList()
    val tasks = if (o.includeTasks) tasksDone.map { Item(it.title, byId[it.projectId]?.name ?: "") } else emptyList()
    val next = (
        store.tasks().filter { it.projectId in projectIds && !it.done }.map { Item(it.title, byId[it.projectId]?.name ?: "", it.dueDate) } +
            projects.filter { it.status != "Done" && !it.archived && it.stages.isNotEmpty() && !atFinal(it) }
                .map { Item("Next stage: ${it.stages[it.stage + 1]}", it.name, it.dueDate) }
        ).sortedBy { it.due ?: "9999" }.take(8)

    val heading = if (delivered.isNotEmpty() && delivered.all { it.done }) "Projects delivered" else "Projects"
    val owner = o.ownerName.trim()
    val capability = capabilityEntries.map(::line).distinctBy { it.id }
    return Summary(
        title = "Work Summary${if (owner.isNotEmpty()) ": $owner" else ""}, ${period.label}",
        prepared = o.today,
        period = period,
        single = if (projects.size == 1) Single(projects[0].name, projects[0].typeInfo.label) else null,
        highlights = highlights,
        totals = totals,
        results = results,
        otherResults = otherResults,
        delivered = delivered,
        projectsHeading = heading,
        capability = capability,
        recognition = recognition,
        challenges = challenges,
        tasks = tasks,
        nextPriorities = next,
        changes = changes.distinctBy { it.id },
        empty = entries.isEmpty() && measurements.isEmpty() && tasksDone.isEmpty(),
    )
}

// ---- Plain text (copy into email, Teams or an HR form) ---------------------------

fun summaryToText(s: Summary): String {
    val out = mutableListOf(s.title, "Prepared: ${fmtDate(s.prepared)}", "")
    fun sec(title: String, lines: List<String>) { if (lines.isNotEmpty()) { out += title; out += lines; out += "" } }
    fun item(x: Line) = "• ${x.text}${if (x.project.isNotEmpty() && s.single == null) " (${x.project})" else ""}"
    sec("Highlights", s.highlights.map(::item))
    if (s.totals.isNotEmpty()) { out += "By the numbers"; out += s.totals.joinToString(" · "); out += "" }
    for (g in s.results) sec("Results: ${g.impact}", g.items.map(::item))
    sec("Other results", s.otherResults.map(::item))
    sec(s.projectsHeading, s.delivered.map { "• ${it.type} · ${it.name} · ${it.stage}${if (it.metric.isNotEmpty()) " · ${it.metric}" else ""}" })
    sec("Capability built", s.capability.map(::item))
    sec("Recognition", s.recognition.map { "• \"${it.quote}\"" + if (it.from.isNotEmpty()) " (${it.from}, ${fmtDate(it.date)})" else " (${fmtDate(it.date)})" })
    sec("Tasks completed", s.tasks.map { "• ${it.text}${if (s.single != null) "" else " (${it.project})"}" })
    sec("Challenges handled", s.challenges.map { "• Challenge: ${it.challenge}${if (it.lesson.isNotEmpty()) "  Lesson: ${it.lesson}" else ""}" })
    sec("Next priorities", s.nextPriorities.map { "• ${it.text}${if (s.single != null) "" else " (${it.project})"}${it.due?.let { d -> ", due ${fmtDate(d)}" } ?: ""}" })
    return out.joinToString("\n").trimEnd() + "\n"
}

// ---- CSV of raw log entries (spec 8; checklist item 8) ------------------------------

fun csvCell(v: Any?): String {
    var s = v?.toString() ?: ""
    if (s.isNotEmpty() && s[0] in "=+-@\t\r") s = "'$s" // spreadsheets must not run it as a formula
    return if (s.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) "\"${s.replace("\"", "\"\"")}\"" else s
}

fun entriesToCsv(store: Store, period: Period, projectIds: List<String>? = null): String {
    val projects = store.projects().associateBy { it.id }
    val rows = store.log().filter {
        (if (it.projectId != null) projectIds == null || it.projectId in projectIds else projectIds == null) && it.date >= period.from && it.date <= period.to
    }.sortedBy { it.date }
    val lines = mutableListOf(listOf("Date", "Project", "Project type", "Entry type", "Text", "Lesson", "Impact", "Amount", "Unit", "Highlight", "From").joinToString(",") { csvCell(it) })
    for (e in rows) {
        val p = projects[e.projectId]
        lines += listOf(
            e.date, p?.name ?: if (e.projectId == null) "General" else "", p?.let { PROJECT_TYPES.getValue(it.type).label } ?: "", e.type, e.text, e.lesson,
            e.impact.joinToString("; "), e.impactValue?.let(::fmt), e.impactUnit, if (e.starred) "yes" else "", e.from,
        ).joinToString(",") { csvCell(it) }
    }
    return lines.joinToString("\r\n") + "\r\n"
}

// ---- Copy for Claude (spec 10): entries plus a ready-made prompt -------------------

const val CLAUDE_PROMPT = "Write a confident, factual self-assessment for my performance review from these entries. Lead with results and numbers. Do not add anything that isn't in them."

fun claudePrompt(store: Store, period: Period, projectIds: List<String>? = null, type: String? = null, includeChallenges: Boolean = false): String {
    val projects = store.projects().associateBy { it.id }
    fun ok(p: Project?) = p != null && (projectIds == null || p.id in projectIds) && (type == null || p.type == type)
    fun general(e: LogEntry) = e.projectId == null && projectIds == null && type == null
    val rows = store.log().filter { (ok(projects[it.projectId]) || general(it)) && it.date >= period.from && it.date <= period.to && (includeChallenges || it.type != "failure") }
        .sortedBy { it.date }
    val lines = rows.map { e ->
        val p = projects[e.projectId]
        val extra = listOf(
            if (e.impact.isNotEmpty()) "improved: ${e.impact.joinToString(", ")}" else "",
            e.impactValue?.let { "${fmt(it)} ${e.impactUnit}".trim() } ?: "",
            if (e.lesson.isNotEmpty()) "lesson: ${e.lesson}" else "",
            if (e.from.isNotEmpty()) "from: ${e.from}" else "",
            if (e.starred) "highlight" else "",
        ).filter { it.isNotEmpty() }.joinToString("; ")
        "- ${e.date} | ${if (p != null) "${p.name} (${p.typeInfo.label})" else "General"} | ${e.type} | ${e.text.trim()}${if (extra.isNotEmpty()) " [$extra]" else ""}"
    }
    return "$CLAUDE_PROMPT\n\nPeriod: ${period.label}\n\nEntries:\n${lines.joinToString("\n").ifEmpty { "(none)" }}\n"
}
