package io.github.barksandbytes.workdashboard.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

// Typed, read-only views of the stored JSON records, for the screens and summaries.

@Serializable
data class Project(
    val id: String = "",
    val createdAt: String = "",
    val name: String = "",
    val description: String = "",
    val type: String = "other",
    val stage: Int = 0,
    val status: String = "Active",
    val priority: String = "Normal",
    val startDate: String? = null,
    val dueDate: String? = null,
    val tags: List<String> = emptyList(),
    val archived: Boolean = false,
    val sortOrder: Double = 0.0,
    val customer: String = "",
    val partNumbers: List<String> = emptyList(),
    val orderNo: String = "",
    val quantity: Double? = null,
    val shipDate: String? = null,
    val scope: String = "",
    val partOrFamily: String = "",
    val metric: String = "",
    val unit: String = "",
    val baseline: Double? = null,
    val target: Double? = null,
    val system: String = "",
    val vendor: String = "",
    val location: String = "",
    val expectedBenefit: String = "",
) {
    val typeInfo: ProjectType get() = PROJECT_TYPES.getValue(type)
    val stages: List<String> get() = typeInfo.stages
    val stageName: String? get() = stages.getOrNull(stage)
    val atFinalStage: Boolean get() = stages.isNotEmpty() && stage == stages.lastIndex
}

@Serializable
data class Task(
    val id: String = "",
    val createdAt: String = "",
    val projectId: String = "",
    val title: String = "",
    val dueDate: String? = null,
    val done: Boolean = false,
    val doneAt: String? = null,
    val sortOrder: Double = 0.0,
)

@Serializable
data class LogEntry(
    val id: String = "",
    val createdAt: String = "",
    val projectId: String? = null,
    val type: String = "note",
    val text: String = "",
    val lesson: String = "",
    val date: String = "",
    val source: String = "typed",
    val impact: List<String> = emptyList(),
    val impactValue: Double? = null,
    val impactUnit: String = "",
    val starred: Boolean = false,
    val from: String = "",
    val resolved: Boolean = false,
)

@Serializable
data class Measurement(
    val id: String = "",
    val createdAt: String = "",
    val projectId: String = "",
    val date: String = "",
    val value: Double = 0.0,
    val note: String = "",
)

@Serializable
data class Settings(
    val palette: String = "A",
    val mode: String = "auto",
    val exportIncludeFailures: Boolean = false,
    val exportDefaultRange: String = "quarter",
    val lastReviewDate: String? = null,
    val weeklyNudge: Boolean = false,
    val autoLogStage: Boolean = true,
    val autoLogTasks: Boolean = true,
    val ownerName: String = "",
    val exportIncludeTasks: Boolean = false,
    val exportIncludeRecognition: Boolean = true,
    val claudeAddon: Boolean = false,
)

internal val recordJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

internal inline fun <reified T> decodeRecord(id: String, createdAt: String, fields: JsonObject): T =
    recordJson.decodeFromJsonElement(JsonObject(fields + mapOf("id" to JsonPrimitive(id), "createdAt" to JsonPrimitive(createdAt))))
