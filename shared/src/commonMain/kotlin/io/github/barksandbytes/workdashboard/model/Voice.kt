package io.github.barksandbytes.workdashboard.model

// A spoken or typed keyword at the start picks the entry type: "Win: ..." -> Success (spec 9).
private val KEYWORDS = listOf(
    Regex("^(?:win|success|good news)\\b[\\s:,.\\-]*", RegexOption.IGNORE_CASE) to "success",
    Regex("^(?:problem|failure|fail|issue)\\b[\\s:,.\\-]*", RegexOption.IGNORE_CASE) to "failure",
    Regex("^(?:blocked|blocker)\\b[\\s:,.\\-]*", RegexOption.IGNORE_CASE) to "blocker",
    Regex("^(?:decision)\\b[\\s:,.\\-]*", RegexOption.IGNORE_CASE) to "decision",
    Regex("^(?:note)\\b[\\s:,.\\-]*", RegexOption.IGNORE_CASE) to "note",
    Regex("^(?:recognition|kudos|praise)\\b[\\s:,.\\-]*", RegexOption.IGNORE_CASE) to "recognition",
)

data class Detected(val type: String?, val text: String)

fun detectType(input: String): Detected {
    val t = input.trim()
    for ((re, type) in KEYWORDS) {
        val m = re.find(t) ?: continue
        val rest = t.substring(m.range.last + 1)
        return Detected(type, rest.replaceFirstChar { it.uppercaseChar() })
    }
    return Detected(null, t)
}
