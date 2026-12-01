package io.github.barksandbytes.workdashboard.model

import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.uuid.Uuid

// Data model: constants, limits and validation (spec sections 3 and 5).
// Records are JSON objects. Every normalize* function takes untrusted input (a form, the disk,
// another device) and returns a complete, safe record plus the problems a form should show
// (security checklist item 7). Field names and values match the earlier app's, so its data loads.

object Limits {
    const val PROJECT_NAME = 120
    const val LOG_TEXT = 2000
    const val TAGS_PER_PROJECT = 10
    const val TAG_LENGTH = 40
    const val SHORT_TEXT = 200
    const val DESCRIPTION = 2000
}

val STATUSES = listOf("Planned", "Active", "On hold", "Done")
val PRIORITIES = listOf("High", "Normal", "Low")
val LOG_TYPES = listOf("success", "failure", "note", "blocker", "decision", "recognition")
val LOG_TYPE_LABELS = mapOf(
    "success" to "Success", "failure" to "Failure", "note" to "Note",
    "blocker" to "Blocker", "decision" to "Decision", "recognition" to "Recognition",
)
val IMPACTS = listOf("time", "cost", "quality", "safety", "delivery", "capability", "helped others")

enum class FieldKind { TEXT, LIST, NUMBER, DATE, OPTIONS }

data class FieldDef(val key: String, val label: String, val kind: FieldKind = FieldKind.TEXT, val options: List<String> = emptyList())

data class ProjectType(val label: String, val fields: List<FieldDef>, val stages: List<String>)

// Each type adds its own fields and its own stage track (spec 3.1).
val PROJECT_TYPES: Map<String, ProjectType> = linkedMapOf(
    "fto" to ProjectType(
        "First-time order",
        listOf(
            FieldDef("customer", "Customer"),
            FieldDef("partNumbers", "Part number(s)", FieldKind.LIST),
            FieldDef("orderNo", "Order or PO number"),
            FieldDef("quantity", "Quantity", FieldKind.NUMBER),
            FieldDef("shipDate", "Ship date", FieldKind.DATE),
        ),
        listOf("Order review", "Programming", "Tooling and fixturing", "First article inspection", "Production run", "Shipped"),
    ),
    "ci" to ProjectType(
        "Continuous improvement",
        listOf(
            FieldDef("scope", "Scope", FieldKind.OPTIONS, listOf("Single part", "Product family")),
            FieldDef("partOrFamily", "Part number or family name"),
            FieldDef("metric", "Metric (e.g. setup time)"),
            FieldDef("unit", "Unit (e.g. min)"),
            FieldDef("baseline", "Baseline", FieldKind.NUMBER),
            FieldDef("target", "Target", FieldKind.NUMBER),
        ),
        listOf("Identify", "Measure baseline", "Trial", "Implement", "Verify and sustain"),
    ),
    "auto" to ProjectType(
        "Automation or technology",
        listOf(
            FieldDef("system", "System or equipment"),
            FieldDef("vendor", "Vendor"),
            FieldDef("location", "Cell or location"),
            FieldDef("expectedBenefit", "Expected benefit"),
        ),
        listOf("Proposal", "Approval", "Install", "Validate", "Hand off to production"),
    ),
    "other" to ProjectType("Other", emptyList(), emptyList()),
)

fun newId(): String = Uuid.random().toString()

fun todayIso(): String = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()

data class Normalized(val value: JsonObject, val errors: List<String>)

// ---- Reading untrusted JSON --------------------------------------------------------

private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")
private val DATE_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

private fun JsonObject.raw(k: String): String? = when (val v = this[k]) {
    null, JsonNull -> null
    is JsonPrimitive -> v.content
    else -> null
}

/** Text, control characters removed, trimmed, cut to [max]. */
internal fun JsonObject.str(k: String, max: Int): String = (raw(k) ?: "").replace(CONTROL, "").trim().take(max)

/** Length before cutting, to report "too long". */
private fun JsonObject.rawLength(k: String): Int = (raw(k) ?: "").trim().length

private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true

/** A number, or null when empty. Returns Result.failure for something that isn't a number. */
private fun JsonObject.num(k: String): Result<Double?> {
    val v = this[k] ?: return Result.success(null)
    if (v is JsonNull) return Result.success(null)
    val p = v as? JsonPrimitive ?: return Result.failure(IllegalArgumentException())
    if (p.content.isBlank()) return Result.success(null)
    val d = p.doubleOrNull ?: p.content.trim().toDoubleOrNull()
    return if (d != null && d.isFinite()) Result.success(d) else Result.failure(IllegalArgumentException())
}

fun validDate(s: String): Boolean = DATE_RE.matches(s) && runCatching { LocalDate.parse(s) }.isSuccess

/** A YYYY-MM-DD date or null when empty; failure when malformed. */
private fun JsonObject.date(k: String): Result<String?> {
    val s = raw(k)?.trim().orEmpty()
    if (s.isEmpty()) return Result.success(null)
    return if (validDate(s)) Result.success(s) else Result.failure(IllegalArgumentException())
}

private fun JsonObject.strList(k: String, max: Int, limit: Int): List<String> {
    val items = when (val v = this[k]) {
        is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.content }
        is JsonPrimitive -> if (v is JsonNull) emptyList() else v.content.split(',')
        else -> emptyList()
    }
    return items.map { it.replace(CONTROL, "").trim().take(max) }.filter { it.isNotEmpty() }.distinct().take(limit)
}

private fun prim(s: String?): JsonElement = if (s == null) JsonNull else JsonPrimitive(s)
private fun prim(d: Double?): JsonElement = if (d == null) JsonNull else JsonPrimitive(d)
private fun list(l: List<String>) = JsonArray(l.map { JsonPrimitive(it) })

// ---- Records -----------------------------------------------------------------------

fun normalizeProject(input: JsonObject): Normalized {
    val errors = ArrayList<String>()
    val type = input.raw("type")?.takeIf { it in PROJECT_TYPES } ?: "other"
    val name = input.str("name", Limits.PROJECT_NAME)
    if (name.isEmpty()) errors += "Name is required."
    if (input.rawLength("name") > Limits.PROJECT_NAME) errors += "Name is limited to ${Limits.PROJECT_NAME} characters."
    val rawTags = input.strList("tags", Limits.TAG_LENGTH, Int.MAX_VALUE)
    if (rawTags.size > Limits.TAGS_PER_PROJECT) errors += "Up to ${Limits.TAGS_PER_PROJECT} tags per project."
    val stages = PROJECT_TYPES.getValue(type).stages
    val stageIn = (input["stage"] as? JsonPrimitive)?.intOrNull ?: 0
    val stage = if (stageIn >= 0 && stageIn < maxOf(stages.size, 1)) stageIn else 0
    val out = linkedMapOf<String, JsonElement>(
        "name" to JsonPrimitive(name),
        "description" to JsonPrimitive(input.str("description", Limits.DESCRIPTION)),
        "type" to JsonPrimitive(type),
        "stage" to JsonPrimitive(stage),
        "status" to JsonPrimitive(input.raw("status")?.takeIf { it in STATUSES } ?: "Active"),
        "priority" to JsonPrimitive(input.raw("priority")?.takeIf { it in PRIORITIES } ?: "Normal"),
        "tags" to list(rawTags.take(Limits.TAGS_PER_PROJECT)),
        "archived" to JsonPrimitive(input.bool("archived")),
        "sortOrder" to JsonPrimitive(input.num("sortOrder").getOrNull() ?: 0.0),
    )
    for ((key, label) in listOf("startDate" to "Start", "dueDate" to "Due")) {
        val d = input.date(key)
        if (d.isFailure) errors += "$label date must be YYYY-MM-DD."
        out[key] = prim(d.getOrNull())
    }
    val start = input.date("startDate").getOrNull()
    val due = input.date("dueDate").getOrNull()
    if (start != null && due != null && due < start) errors += "Due date is before the start date."
    for (f in PROJECT_TYPES.getValue(type).fields) {
        out[f.key] = when (f.kind) {
            FieldKind.LIST -> list(input.strList(f.key, Limits.SHORT_TEXT, 50))
            FieldKind.NUMBER -> input.num(f.key).let { r -> if (r.isFailure) errors += "${f.label} must be a number."; prim(r.getOrNull()) }
            FieldKind.DATE -> input.date(f.key).let { r -> if (r.isFailure) errors += "${f.label} must be YYYY-MM-DD."; prim(r.getOrNull()) }
            FieldKind.OPTIONS -> JsonPrimitive(input.raw(f.key)?.takeIf { it in f.options } ?: f.options.first())
            FieldKind.TEXT -> JsonPrimitive(input.str(f.key, Limits.SHORT_TEXT))
        }
    }
    return Normalized(JsonObject(out), errors)
}

fun normalizeTask(input: JsonObject): Normalized {
    val errors = ArrayList<String>()
    val title = input.str("title", Limits.SHORT_TEXT)
    if (title.isEmpty()) errors += "Task title is required."
    val projectId = input.str("projectId", 64)
    if (projectId.isEmpty()) errors += "Task needs a project."
    val due = input.date("dueDate")
    if (due.isFailure) errors += "Due date must be YYYY-MM-DD."
    return Normalized(
        JsonObject(
            linkedMapOf(
                "projectId" to JsonPrimitive(projectId),
                "title" to JsonPrimitive(title),
                "dueDate" to prim(due.getOrNull()),
                "done" to JsonPrimitive(input.bool("done")),
                "doneAt" to prim(input.raw("doneAt")?.take(40)),
                "sortOrder" to JsonPrimitive(input.num("sortOrder").getOrNull() ?: 0.0),
            ),
        ),
        errors,
    )
}

fun normalizeLogEntry(input: JsonObject): Normalized {
    val errors = ArrayList<String>()
    val text = input.str("text", Limits.LOG_TEXT)
    if (text.isEmpty()) errors += "Entry text is required."
    if (input.rawLength("text") > Limits.LOG_TEXT) errors += "Entries are limited to ${Limits.LOG_TEXT} characters."
    val date = input.date("date")
    if (date.isFailure) errors += "Date must be YYYY-MM-DD."
    val impactValue = input.num("impactValue")
    if (impactValue.isFailure) errors += "Impact value must be a number."
    val type = input.raw("type")?.takeIf { it in LOG_TYPES } ?: "note"
    val impact = (input["impact"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.filter { it in IMPACTS }?.distinct() ?: emptyList()
    // null = a general note that isn't about one project.
    val projectId = input.str("projectId", 64).ifEmpty { null }
    return Normalized(
        JsonObject(
            linkedMapOf(
                "projectId" to prim(projectId),
                "type" to JsonPrimitive(type),
                "text" to JsonPrimitive(text),
                "lesson" to JsonPrimitive(input.str("lesson", Limits.SHORT_TEXT * 2)),
                "date" to JsonPrimitive(date.getOrNull() ?: todayIso()),
                "source" to JsonPrimitive(if (input.raw("source") == "voice") "voice" else "typed"),
                "impact" to list(impact),
                "impactValue" to prim(impactValue.getOrNull()),
                "impactUnit" to JsonPrimitive(input.str("impactUnit", 40)),
                "starred" to JsonPrimitive(input.bool("starred")),
                "from" to JsonPrimitive(input.str("from", Limits.SHORT_TEXT)),
                "resolved" to JsonPrimitive(type == "blocker" && input.bool("resolved")),
            ),
        ),
        errors,
    )
}

fun normalizeMeasurement(input: JsonObject): Normalized {
    val errors = ArrayList<String>()
    val value = input.num("value")
    if (value.getOrNull() == null) errors += "Measurement must be a number."
    val projectId = input.str("projectId", 64)
    if (projectId.isEmpty()) errors += "Measurement needs a project."
    val date = input.date("date")
    if (date.isFailure) errors += "Date must be YYYY-MM-DD."
    return Normalized(
        JsonObject(
            linkedMapOf(
                "projectId" to JsonPrimitive(projectId),
                "date" to JsonPrimitive(date.getOrNull() ?: todayIso()),
                "value" to JsonPrimitive(value.getOrNull() ?: 0.0),
                "note" to JsonPrimitive(input.str("note", Limits.SHORT_TEXT)),
            ),
        ),
        errors,
    )
}

val DEFAULT_SETTINGS: JsonObject = JsonObject(
    linkedMapOf(
        "palette" to JsonPrimitive("A"),
        "mode" to JsonPrimitive("auto"),
        "exportIncludeFailures" to JsonPrimitive(false),
        "exportDefaultRange" to JsonPrimitive("quarter"),
        "lastReviewDate" to JsonNull,
        "weeklyNudge" to JsonPrimitive(false),
        "autoLogStage" to JsonPrimitive(true),
        "autoLogTasks" to JsonPrimitive(true),
        "ownerName" to JsonPrimitive(""),
        "exportIncludeTasks" to JsonPrimitive(false),
        "exportIncludeRecognition" to JsonPrimitive(true),
        "claudeAddon" to JsonPrimitive(false),
    ),
)

private val SETTING_FLAGS = listOf("exportIncludeFailures", "weeklyNudge", "autoLogStage", "autoLogTasks", "exportIncludeTasks", "exportIncludeRecognition", "claudeAddon")

fun normalizeSettings(input: JsonObject): Normalized {
    val s = LinkedHashMap(DEFAULT_SETTINGS)
    input.raw("palette")?.takeIf { it in listOf("A", "B", "C") }?.let { s["palette"] = JsonPrimitive(it) }
    input.raw("mode")?.takeIf { it in listOf("light", "dark", "auto") }?.let { s["mode"] = JsonPrimitive(it) }
    if (input.containsKey("ownerName")) s["ownerName"] = JsonPrimitive(input.str("ownerName", 60))
    for (k in SETTING_FLAGS) (input[k] as? JsonPrimitive)?.booleanOrNull?.let { s[k] = JsonPrimitive(it) }
    input.raw("exportDefaultRange")?.takeIf { it in listOf("month", "quarter", "year", "review") }?.let { s["exportDefaultRange"] = JsonPrimitive(it) }
    input.date("lastReviewDate").getOrNull()?.let { s["lastReviewDate"] = JsonPrimitive(it) }
    return Normalized(JsonObject(s), emptyList())
}

/** "Setup time 42 min to 28 min, down 33%, target 25 min" */
fun describeChange(metric: String, unit: String, baseline: Double?, target: Double?, current: Double?): String {
    if (baseline == null || current == null) return ""
    val u = if (unit.isNotEmpty()) " $unit" else ""
    val label = if (metric.isNotEmpty()) metric.replaceFirstChar { it.uppercaseChar() } + " " else ""
    var text = "$label${fmt(baseline)}$u to ${fmt(current)}$u"
    if (baseline != 0.0) {
        // Rounds halves up, like the earlier app.
        val pct = kotlin.math.floor((current - baseline) / abs(baseline) * 100 + 0.5).toLong()
        text += if (pct != 0L) ", ${if (pct < 0) "down" else "up"} ${abs(pct)}%" else ", no change"
    }
    if (target != null) text += ", target ${fmt(target)}$u"
    return text
}

/** 42.0 -> "42", 3.14159 -> "3.14" */
fun fmt(n: Double): String =
    if (n == kotlin.math.floor(n) && abs(n) < 1e15) n.toLong().toString()
    else ((n * 100).roundToLong() / 100.0).toString()
