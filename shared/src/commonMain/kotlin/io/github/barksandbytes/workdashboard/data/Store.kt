package io.github.barksandbytes.workdashboard.data

import io.github.barksandbytes.workdashboard.model.LogEntry
import io.github.barksandbytes.workdashboard.model.Measurement
import io.github.barksandbytes.workdashboard.model.Normalized
import io.github.barksandbytes.workdashboard.model.Project
import io.github.barksandbytes.workdashboard.model.Settings
import io.github.barksandbytes.workdashboard.model.Task
import io.github.barksandbytes.workdashboard.model.decodeRecord
import io.github.barksandbytes.workdashboard.model.newId
import io.github.barksandbytes.workdashboard.model.normalizeLogEntry
import io.github.barksandbytes.workdashboard.model.normalizeMeasurement
import io.github.barksandbytes.workdashboard.model.normalizeProject
import io.github.barksandbytes.workdashboard.model.normalizeSettings
import io.github.barksandbytes.workdashboard.model.normalizeTask
import io.github.barksandbytes.workdashboard.model.recordJson
import io.github.barksandbytes.workdashboard.model.todayIso
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The record collections. Settings is one record, id [SETTINGS_ID]. */
enum class Coll(val key: String, internal val normalize: (JsonObject) -> Normalized) {
    PROJECTS("projects", ::normalizeProject),
    TASKS("tasks", ::normalizeTask),
    LOG("log", ::normalizeLogEntry),
    MEASUREMENTS("measurements", ::normalizeMeasurement),
    SETTINGS("settings", ::normalizeSettings),
    ;

    companion object {
        fun byKey(key: String) = entries.firstOrNull { it.key == key }
    }
}

const val SETTINGS_ID = "settings"

class Rec(val id: String, val createdAt: String, val fields: JsonObject)

/**
 * Where local edits go so other devices get them (the app connects this to Leash). [fields] holds
 * only the fields that changed, plus "createdAt" for a new record.
 */
interface ChangeListener {
    fun changed(coll: Coll, id: String, fields: JsonObject)
    fun deleted(coll: Coll, id: String)
}

class ValidationError(val errors: List<String>) : Exception(errors.joinToString(" "))

/** A passcode record (PBKDF2 hash, never the passcode). */
@Serializable
data class PasscodeRecord(val salt: String, val hash: String, val iterations: Int)

@Serializable
data class KioskState(val enabled: Boolean = false, val passcode: PasscodeRecord? = null)

@Serializable
data class Lockout(val fails: Int = 0, val until: Long = 0)

/**
 * Quick log on the lock screen (Android): off, or only while a Wi-Fi network is in range, or only
 * within [radiusM] metres of a place. Device-local; the network name and place stay encrypted here.
 */
@Serializable
data class LockScreenConfig(
    val mode: String = "off", // off | wifi | place
    val ssid: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val radiusM: Int = 200,
    val showProjects: Boolean = true,
)

/** Device-local state: saved with the data, never synced. */
@Serializable
data class LocalState(
    val lastSync: Map<String, String> = emptyMap(),
    val lastBackup: String? = null,
    val appLock: PasscodeRecord? = null,
    val kiosk: KioskState? = null,
    val lockout: Lockout = Lockout(),
    val anywhere: Boolean = false,
    val autoUpdate: Boolean = true,
    val lockScreen: LockScreenConfig = LockScreenConfig(),
)

private val ID_RE = Regex("^[A-Za-z0-9_-]{1,64}$")
private const val MAX_RECORDS = 50_000
const val SCHEMA_VERSION = 2

/**
 * All records, validated on every way in (forms, disk, other devices). Screens watch [version],
 * which goes up after every change.
 */
class Store(private val now: () -> Instant = { Clock.System.now() }) {
    private val data: Map<Coll, LinkedHashMap<String, Rec>> = Coll.entries.associateWith { LinkedHashMap() }
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    /** Returns a reason when local edits aren't allowed (view-only device, locked kiosk). */
    var guard: () -> String? = { null }
    var listener: ChangeListener? = null

    var local: LocalState = LocalState()
        private set

    private fun bump() { _version.value++ }

    fun updateLocal(change: (LocalState) -> LocalState) {
        local = change(local)
        bump()
    }

    // ---- Reading ----------------------------------------------------------------

    fun rec(c: Coll, id: String): Rec? = data.getValue(c)[id]
    fun recs(c: Coll): Collection<Rec> = data.getValue(c).values

    fun projects(): List<Project> = recs(Coll.PROJECTS).map { decodeRecord(it.id, it.createdAt, it.fields) }
    fun project(id: String?): Project? = id?.let { rec(Coll.PROJECTS, it) }?.let { decodeRecord(it.id, it.createdAt, it.fields) }
    fun tasks(): List<Task> = recs(Coll.TASKS).map { decodeRecord(it.id, it.createdAt, it.fields) }
    fun log(): List<LogEntry> = recs(Coll.LOG).map { decodeRecord(it.id, it.createdAt, it.fields) }
    fun logEntry(id: String): LogEntry? = rec(Coll.LOG, id)?.let { decodeRecord(it.id, it.createdAt, it.fields) }
    fun measurements(): List<Measurement> = recs(Coll.MEASUREMENTS).map { decodeRecord(it.id, it.createdAt, it.fields) }

    fun settings(): Settings {
        val r = rec(Coll.SETTINGS, SETTINGS_ID) ?: return Settings()
        return recordJson.decodeFromJsonElement(r.fields)
    }

    fun readOnlyReason(): String? = guard()

    // ---- Local edits ------------------------------------------------------------

    private fun checkGuard() {
        guard()?.let { throw ValidationError(listOf(it)) }
    }

    fun create(c: Coll, fields: JsonObject, id: String? = null): Rec {
        checkGuard()
        val n = c.normalize(fields)
        if (n.errors.isNotEmpty()) throw ValidationError(n.errors)
        val map = data.getValue(c)
        if (map.size >= MAX_RECORDS) throw ValidationError(listOf("Storage limit reached."))
        val rid = id ?: newId()
        require(ID_RE.matches(rid) && rid !in map) { "Invalid or existing id" }
        val r = Rec(rid, now().toString(), n.value)
        map[rid] = r
        listener?.changed(c, rid, JsonObject(n.value + ("createdAt" to JsonPrimitive(r.createdAt))))
        bump()
        return r
    }

    fun update(c: Coll, id: String, patch: JsonObject): Rec {
        val existing = rec(c, id) ?: throw NoSuchElementException("Record not found")
        checkGuard()
        val n = c.normalize(JsonObject(existing.fields + patch))
        if (n.errors.isNotEmpty()) throw ValidationError(n.errors)
        val changed = n.value.filter { (k, v) -> existing.fields[k] != v }
        if (changed.isEmpty()) return existing
        val r = Rec(id, existing.createdAt, n.value)
        data.getValue(c)[id] = r
        listener?.changed(c, id, JsonObject(changed))
        bump()
        return r
    }

    fun remove(c: Coll, id: String) {
        if (rec(c, id) == null) return
        checkGuard()
        data.getValue(c).remove(id)
        listener?.deleted(c, id)
        if (c == Coll.PROJECTS) {
            // Child records go with their project.
            for (child in listOf(Coll.TASKS, Coll.LOG, Coll.MEASUREMENTS)) {
                val ids = recs(child).filter { it.fields["projectId"]?.jsonPrimitive?.contentOrNull == id }.map { it.id }
                for (cid in ids) {
                    data.getValue(child).remove(cid)
                    listener?.deleted(child, cid)
                }
            }
        }
        bump()
    }

    fun updateSettings(patch: JsonObject): Settings {
        checkGuard()
        if (rec(Coll.SETTINGS, SETTINGS_ID) == null) create(Coll.SETTINGS, patch, SETTINGS_ID) else update(Coll.SETTINGS, SETTINGS_ID, patch)
        return settings()
    }

    // ---- Domain helpers ---------------------------------------------------------

    fun advanceStage(projectId: String, direction: Int = 1): Project? {
        val p = project(projectId) ?: return null
        val next = p.stage + direction
        if (next < 0 || next >= p.stages.size) return p
        update(Coll.PROJECTS, projectId, buildJsonObject { put("stage", next) })
        if (direction > 0 && settings().autoLogStage) {
            create(Coll.LOG, buildJsonObject { put("projectId", projectId); put("type", "success"); put("text", "Reached ${p.stages[next]}"); put("date", todayIso()) })
        }
        return project(projectId)
    }

    fun setTaskDone(taskId: String, done: Boolean) {
        val t = rec(Coll.TASKS, taskId)?.let { decodeRecord<Task>(it.id, it.createdAt, it.fields) } ?: return
        update(Coll.TASKS, taskId, buildJsonObject { put("done", done); put("doneAt", if (done) now().toString() else null) })
        if (done && !t.done && settings().autoLogTasks) {
            create(Coll.LOG, buildJsonObject { put("projectId", t.projectId); put("type", "success"); put("text", "Completed: ${t.title}"); put("date", todayIso()) })
        }
    }

    fun latestMeasurement(projectId: String): Measurement? =
        measurements().filter { it.projectId == projectId }.maxWithOrNull(compareBy<Measurement>({ it.date }, { it.createdAt }))

    // ---- From other devices -----------------------------------------------------

    /**
     * Applies a record as another device has it (values = all its fields, null = deleted). Untrusted:
     * re-validated; a new record that doesn't validate is dropped. Returns false if dropped.
     */
    fun applyRemote(c: Coll, id: String, values: JsonObject?): Boolean {
        if (!ID_RE.matches(id)) return false
        val map = data.getValue(c)
        if (values == null) {
            map.remove(id)
            bump()
            return true
        }
        val n = c.normalize(values)
        val existing = map[id]
        if (existing == null && n.errors.isNotEmpty()) return false
        if (existing == null && map.size >= MAX_RECORDS) return false
        val createdAt = existing?.createdAt ?: values["createdAt"]?.jsonPrimitive?.contentOrNull?.takeIf { runCatching { Instant.parse(it) }.isSuccess } ?: now().toString()
        map[id] = Rec(id, createdAt, n.value)
        bump()
        return true
    }

    /**
     * Restores from a backup (either app's format): adds every record this device doesn't have,
     * and overwrites nothing. Added records go to the other devices too. Returns how many.
     */
    fun mergeMissing(text: String): Int {
        val other = Store(now)
        other.load(text)
        var added = 0
        for (c in Coll.entries) {
            for (r in other.recs(c)) {
                if (rec(c, r.id) != null) continue
                data.getValue(c)[r.id] = r
                listener?.changed(c, r.id, JsonObject(r.fields + ("createdAt" to JsonPrimitive(r.createdAt))))
                added++
            }
        }
        if (added > 0) bump()
        return added
    }

    // ---- Saving -----------------------------------------------------------------

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun serialize(): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put("local", json.encodeToJsonElement(local))
            put("records", buildJsonObject {
                for (c in Coll.entries) {
                    put(c.key, buildJsonArray {
                        for (r in recs(c)) add(buildJsonObject { put("id", r.id); put("createdAt", r.createdAt); put("fields", r.fields) })
                    })
                }
            })
        },
    )

    /**
     * Loads saved data: this app's format, or the earlier app's (whose devices and edit stamps are
     * left behind, since Leash keeps its own). Everything is re-validated. Returns the number of
     * records dropped as invalid.
     */
    fun load(text: String): Int {
        val doc = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw IllegalArgumentException("Saved data is not valid JSON") }
        val schema = doc["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 1
        require(schema <= SCHEMA_VERSION) { "Saved data is from a newer version of the app. Update the app to open it." }
        data.values.forEach { it.clear() }
        var dropped = 0
        fun keep(c: Coll, id: String?, createdAt: String?, fields: JsonObject) {
            if (id == null || !ID_RE.matches(id)) { dropped++; return }
            val n = c.normalize(fields)
            if (n.errors.isNotEmpty()) { dropped++; return }
            val created = createdAt?.takeIf { runCatching { Instant.parse(it) }.isSuccess } ?: now().toString()
            data.getValue(c)[id] = Rec(id, created, n.value)
        }
        if (schema >= 2) {
            val records = doc["records"] as? JsonObject ?: JsonObject(emptyMap())
            for (c in Coll.entries) {
                for (row in (records[c.key] as? JsonArray).orEmpty().take(MAX_RECORDS)) {
                    val o = row as? JsonObject
                    if (o == null) { dropped++; continue }
                    keep(c, o["id"]?.jsonPrimitive?.contentOrNull, o["createdAt"]?.jsonPrimitive?.contentOrNull, o["fields"] as? JsonObject ?: JsonObject(emptyMap()))
                }
            }
            local = (doc["local"] as? JsonObject)?.let { runCatching { json.decodeFromJsonElement<LocalState>(it) }.getOrNull() } ?: LocalState()
        } else {
            for (c in listOf(Coll.PROJECTS, Coll.TASKS, Coll.LOG, Coll.MEASUREMENTS)) {
                for (row in (doc[c.key] as? JsonArray).orEmpty().take(MAX_RECORDS)) {
                    val o = row as? JsonObject ?: continue
                    if (o["deleted"]?.jsonPrimitive?.booleanOrNull == true) continue
                    keep(c, o["id"]?.jsonPrimitive?.contentOrNull, o["createdAt"]?.jsonPrimitive?.contentOrNull, o)
                }
            }
            (doc["settings"] as? JsonObject)?.let { keep(Coll.SETTINGS, SETTINGS_ID, null, it) }
            local = legacyLocal(doc["local"] as? JsonObject)
        }
        bump()
        return dropped
    }

    private fun legacyLocal(o: JsonObject?): LocalState {
        if (o == null) return LocalState()
        fun pass(e: JsonElement?): PasscodeRecord? = (e as? JsonObject)?.let { runCatching { json.decodeFromJsonElement<PasscodeRecord>(it) }.getOrNull() }
            ?.takeIf { Regex("^[0-9a-f]{32}$").matches(it.salt) && Regex("^[0-9a-f]{64}$").matches(it.hash) }
        val kiosk = (o["kiosk"] as? JsonObject)?.let { k -> pass(k["passcode"])?.let { KioskState(k["enabled"]?.jsonPrimitive?.booleanOrNull == true, it) } }
        val lockout = (o["lockout"] as? JsonObject)?.let { runCatching { json.decodeFromJsonElement<Lockout>(it) }.getOrNull() } ?: Lockout()
        return LocalState(
            lastBackup = o["lastBackup"]?.jsonPrimitive?.contentOrNull,
            appLock = pass(o["appLock"]),
            kiosk = kiosk,
            lockout = lockout,
            anywhere = o["anywhere"]?.jsonPrimitive?.booleanOrNull == true,
        )
    }
}
