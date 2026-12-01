package io.github.barksandbytes.workdashboard

import io.github.barksandbytes.workdashboard.data.ChangeListener
import io.github.barksandbytes.workdashboard.data.Coll
import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.data.ValidationError
import io.github.barksandbytes.workdashboard.data.dashboardStats
import io.github.barksandbytes.workdashboard.model.describeChange
import io.github.barksandbytes.workdashboard.model.normalizeProject
import kotlinx.datetime.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoreTest {
    private var t = Instant.parse("2026-11-30T12:00:00Z")
    private fun store() = Store { t }

    private fun obj(vararg kv: Pair<String, Any?>) = buildJsonObject {
        for ((k, v) in kv) when (v) {
            null -> put(k, null as String?)
            is String -> put(k, v)
            is Number -> put(k, v)
            is Boolean -> put(k, v)
            is List<*> -> putJsonArray(k) { v.forEach { add(JsonPrimitive(it as String)) } }
        }
    }

    @Test
    fun createValidatesAndStoresNothingOnError() {
        val s = store()
        val e = assertFailsWith<ValidationError> { s.create(Coll.PROJECTS, obj("name" to "  ")) }
        assertTrue(e.errors.contains("Name is required."))
        assertTrue(s.projects().isEmpty())
        val p = s.create(Coll.PROJECTS, obj("name" to "Vane fixture", "type" to "ci", "baseline" to 42, "tags" to listOf("a", "a", "b")))
        val proj = s.project(p.id)!!
        assertEquals("Vane fixture", proj.name)
        assertEquals(42.0, proj.baseline)
        assertEquals(listOf("a", "b"), proj.tags)
        assertEquals("Single part", proj.scope)
    }

    @Test
    fun typeFieldsAndDatesAreChecked() {
        val n = normalizeProject(obj("name" to "x", "type" to "fto", "quantity" to "lots", "dueDate" to "2026-13-40"))
        assertTrue(n.errors.contains("Quantity must be a number."))
        assertTrue(n.errors.contains("Due date must be YYYY-MM-DD."))
        val m = normalizeProject(obj("name" to "x", "startDate" to "2026-12-01", "dueDate" to "2026-11-01"))
        assertTrue(m.errors.contains("Due date is before the start date."))
    }

    @Test
    fun updatesReportOnlyChangedFieldsToTheListener() {
        val s = store()
        val seen = ArrayList<Pair<String, JsonObject>>()
        s.listener = object : ChangeListener {
            override fun changed(coll: Coll, id: String, fields: JsonObject) { seen += id to fields }
            override fun deleted(coll: Coll, id: String) { seen += id to JsonObject(emptyMap()) }
        }
        val p = s.create(Coll.PROJECTS, obj("name" to "A"))
        assertTrue("createdAt" in seen.last().second)
        s.update(Coll.PROJECTS, p.id, obj("status" to "Done"))
        assertEquals(setOf("status"), seen.last().second.keys)
        val before = seen.size
        s.update(Coll.PROJECTS, p.id, obj("status" to "Done"))
        assertEquals(before, seen.size, "no change, nothing sent")
    }

    @Test
    fun generalNotesAndCascadeDelete() {
        val s = store()
        val p = s.create(Coll.PROJECTS, obj("name" to "Vane fixture"))
        s.create(Coll.LOG, obj("projectId" to p.id, "type" to "success", "text" to "On the project", "date" to "2026-11-29"))
        val n = s.create(Coll.LOG, obj("type" to "note", "text" to "Order more stock", "date" to "2026-11-30"))
        assertNull(s.logEntry(n.id)!!.projectId)
        val st = dashboardStats(s, "2026-11-30")
        assertEquals("General notes", st.projectUpdates.first { it.projectId == null }.project)
        assertEquals("Vane fixture", st.recentWins.single().project)
        s.remove(Coll.PROJECTS, p.id)
        assertEquals(listOf(n.id), s.log().map { it.id })
    }

    @Test
    fun stagesLogSuccessWhenAdvancing() {
        val s = store()
        val p = s.create(Coll.PROJECTS, obj("name" to "FTO", "type" to "fto"))
        s.advanceStage(p.id)
        assertEquals(1, s.project(p.id)!!.stage)
        assertEquals("Reached Programming", s.log().single().text)
        s.advanceStage(p.id, -1)
        assertEquals(1, s.log().size)
    }

    @Test
    fun saveAndLoadRoundTrip() {
        val s = store()
        val p = s.create(Coll.PROJECTS, obj("name" to "Round trip", "type" to "fto", "partNumbers" to listOf("Z3860")))
        s.create(Coll.LOG, obj("projectId" to p.id, "text" to "hello", "impact" to listOf("time", "bogus")))
        s.updateSettings(obj("ownerName" to "Me"))
        val copy = store()
        assertEquals(0, copy.load(s.serialize()))
        assertEquals(listOf("Z3860"), copy.project(p.id)!!.partNumbers)
        assertEquals(listOf("time"), copy.log().single().impact)
        assertEquals("Me", copy.settings().ownerName)
    }

    @Test
    fun loadsTheEarlierAppsData() {
        val legacy = """{"schemaVersion":1,"settings":{"palette":"B","ownerName":"Old","_c":{}},
            "local":{"lastBackup":"2026-11-20T10:00:00.000Z","anywhere":true},
            "projects":[{"id":"p1","name":"Old project","type":"ci","baseline":42,"createdAt":"2026-11-01T00:00:00.000Z","_c":{}},
                        {"id":"gone","deleted":true,"_d":"x"}],
            "log":[{"id":"l1","projectId":null,"type":"note","text":"general","date":"2026-11-02","_c":{}}],
            "devices":[{"id":"d1","name":"Phone"}]}"""
        val s = store()
        assertEquals(0, s.load(legacy))
        assertEquals(listOf("Old project"), s.projects().map { it.name })
        assertEquals("2026-11-01T00:00:00Z", Instant.parse(s.project("p1")!!.createdAt).toString())
        assertEquals("B", s.settings().palette)
        assertTrue(s.local.anywhere)
        assertEquals("general", s.log().single().text)
    }

    @Test
    fun remoteRecordsAreValidated() {
        val s = store()
        assertFalse(s.applyRemote(Coll.PROJECTS, "p1", obj("name" to "")))
        assertFalse(s.applyRemote(Coll.PROJECTS, "bad id!", obj("name" to "x")))
        assertTrue(s.applyRemote(Coll.PROJECTS, "p1", obj("name" to "From phone", "createdAt" to "2026-11-01T00:00:00Z")))
        assertEquals("From phone", s.project("p1")!!.name)
        assertTrue(s.applyRemote(Coll.PROJECTS, "p1", null))
        assertNull(s.project("p1"))
    }

    @Test
    fun guardBlocksLocalEdits() {
        val s = store()
        s.guard = { "View-only" }
        assertFailsWith<ValidationError> { s.create(Coll.PROJECTS, obj("name" to "x")) }
    }

    @Test
    fun changeDescriptions() {
        assertEquals("Setup time 42 min to 28 min, down 33%, target 25 min", describeChange("setup time", "min", 42.0, 25.0, 28.0))
        assertEquals("5 to 5, no change", describeChange("", "", 5.0, null, 5.0))
        assertEquals("", describeChange("", "", null, null, 5.0))
    }
}
