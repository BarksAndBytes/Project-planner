package io.github.barksandbytes.workdashboard.sync

import io.github.barksandbytes.leash.pairing.PairMode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncServiceTest {
    private object Plain : KeyWrapper {
        override fun wrap(key: ByteArray) = key
        override fun unwrap(blob: ByteArray) = blob
    }

    /** A tiny in-memory "app": collection/id -> fields. */
    private class Data : LocalData {
        val rows = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, JsonObject>()
        override fun records() = rows.map { (k, v) -> Triple(k.first, k.second, v) }
        override fun apply(collection: String, id: String, values: JsonObject?) {
            if (values == null) rows.remove(collection to id) else rows[collection to id] = values
        }
    }

    private class Ui : PairingUi {
        override fun confirm(check: String, peerName: String) = true
        override fun show(check: String, peerName: String) {}
        override fun progress(text: String) {}
    }

    private fun service(name: String, data: Data, computer: Boolean) =
        SyncService(Vault(Files.createTempDirectory(name).toFile(), Plain), data, name, computer, { null }, {})

    private fun fields(vararg kv: Pair<String, String>) = JsonObject(kv.associate { it.first to JsonPrimitive(it.second) })

    /** Computer shows [mode]; phone scans. Both run at once. */
    private fun pair(pc: SyncService, phone: SyncService, mode: PairMode): Pair<String, String> {
        val code = CompletableFuture<String>()
        val host = CompletableFuture.supplyAsync { pc.showCode(mode, Ui(), { false }) { code.complete(it) } }
        val scanned = phone.scan(code.get(10, TimeUnit.SECONDS), Ui())
        return host.get(30, TimeUnit.SECONDS) to scanned
    }

    @Test
    fun aPhoneJoinsOverTheLocalNetworkAndDataFlowsBothWays() {
        val pcData = Data().apply { rows["projects" to "p1"] = fields("name" to "Made before pairing", "createdAt" to "2026-11-01T00:00:00Z") }
        val phoneData = Data().apply { rows["log" to "l1"] = fields("text" to "From the phone", "type" to "note") }
        val pc = service("PC", pcData, true)
        val phone = service("Phone", phoneData, false)
        pc.createGroup()
        val (hostMsg, scanMsg) = pair(pc, phone, PairMode.INVITE)
        assertTrue(hostMsg.startsWith("Synced with Phone"), hostMsg)
        assertTrue(scanMsg.startsWith("Synced with PC"), scanMsg)
        assertEquals("Made before pairing", phoneData.rows["projects" to "p1"]!!["name"]!!.jsonPrimitive.content)
        assertEquals("From the phone", pcData.rows["log" to "l1"]!!["text"]!!.jsonPrimitive.content)
        assertEquals(2, pc.status().members.size)

        // Everyday sync: edits to different fields on each side both survive; deletes spread.
        pc.localChanged("projects", "p1", fields("status" to "Done"))
        pcData.rows["projects" to "p1"] = JsonObject(pcData.rows["projects" to "p1"]!! + ("status" to JsonPrimitive("Done")))
        phone.localChanged("projects", "p1", fields("name" to "Renamed on the phone"))
        phone.localDeleted("log", "l1"); phoneData.rows.remove("log" to "l1")
        pair(pc, phone, PairMode.SYNC)
        for (d in listOf(pcData, phoneData)) {
            val p = d.rows["projects" to "p1"]!!
            assertEquals("Renamed on the phone", p["name"]!!.jsonPrimitive.content)
            assertEquals("Done", p["status"]!!.jsonPrimitive.content)
            assertNull(d.rows["log" to "l1"])
        }

        // A removed phone can't sync any more.
        pc.removeMember(phone.myId)
        val failed = runCatching { pair(pc, phone, PairMode.SYNC) }
        assertTrue(failed.isFailure)
    }
}
