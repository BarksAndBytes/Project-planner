package io.github.barksandbytes.workdashboard.sync

import io.github.barksandbytes.leash.channel.Link
import io.github.barksandbytes.leash.crypto.Ed25519
import io.github.barksandbytes.leash.crypto.X25519
import io.github.barksandbytes.leash.lan.LanConnector
import io.github.barksandbytes.leash.lan.LanListener
import io.github.barksandbytes.leash.lan.LanNetwork
import io.github.barksandbytes.leash.membership.MembershipLog
import io.github.barksandbytes.leash.pairing.ConfirmCheck
import io.github.barksandbytes.leash.pairing.DeviceIdentity
import io.github.barksandbytes.leash.pairing.DeviceInfo
import io.github.barksandbytes.leash.pairing.MemberSession
import io.github.barksandbytes.leash.pairing.PairMode
import io.github.barksandbytes.leash.pairing.Pairing
import io.github.barksandbytes.leash.pairing.PairingConfig
import io.github.barksandbytes.leash.pairing.PairingException
import io.github.barksandbytes.leash.pairing.PairingResult
import io.github.barksandbytes.leash.pairing.QrPayload
import io.github.barksandbytes.leash.pairing.ShowCheck
import io.github.barksandbytes.leash.sync.Change
import io.github.barksandbytes.leash.sync.Command
import io.github.barksandbytes.leash.sync.FieldRecord
import io.github.barksandbytes.leash.sync.FileChangeStore
import io.github.barksandbytes.leash.sync.RecordType
import io.github.barksandbytes.leash.sync.SyncAdapter
import io.github.barksandbytes.leash.sync.SyncEngine
import io.github.barksandbytes.leash.sync.SyncStats
import io.github.barksandbytes.leash.tor.OnionService
import io.github.barksandbytes.leash.tor.TorListener
import io.github.barksandbytes.leash.tor.TorProcess
import io.github.barksandbytes.leash.tor.TorTransport
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue

/** Every collection the app syncs merges field by field; "devices" carries each computer's onion address. */
object SyncTypes {
    val DATA = listOf("projects", "tasks", "log", "measurements", "settings")
    const val DEVICES = "devices"
    val ALL: List<RecordType> = (DATA + DEVICES).map { RecordType.perField(it) }
}

/** The app's records, as the sync service sees them. */
interface LocalData {
    /** Every record: (collection, id, all fields including "createdAt"). */
    fun records(): List<Triple<String, String, JsonObject>>
    /** A record as another device has it (null = deleted). Called on a background thread. */
    fun apply(collection: String, id: String, values: JsonObject?)
}

/** Shown to the user during pairing and sync. */
interface PairingUi {
    /** The member's side of adding a device: do both screens show [check]? */
    fun confirm(check: String, peerName: String): Boolean
    fun show(check: String, peerName: String)
    fun progress(text: String)
}

class SyncFailure(message: String) : Exception(message)

data class MemberView(val id: String, val name: String, val isMe: Boolean, val onion: String?, val lastSync: String?)

data class SyncStatus(
    val inGroup: Boolean,
    val myName: String,
    val members: List<MemberView>,
    val anywhere: Boolean,
    val tor: String,
)

/**
 * Pairing and sync through Leash (spec 6.2, 6.3). Devices pair by QR code (Noise XXpsk3 keyed by
 * the code, plus a 4-word check), keep a signed member list, and swap signed, per-field changes.
 * Connections go over the local network, or through Tor from anywhere: a computer with Sync from
 * anywhere on publishes an onion address (shared with the group in its "devices" record).
 *
 * Every connection starts with one routing byte before Leash's handshake: 'P' for pairing with a
 * code on screen, 'M' for a member's session. Leash authenticates everything after it.
 */
class SyncService(
    private val vault: Vault,
    private val data: LocalData,
    defaultName: String,
    private val isComputer: Boolean,
    private val torBinary: () -> File?,
    private val onChanged: () -> Unit,
) {
    companion object {
        const val APP_ID = "work-dashboard"
        val CONFIG = PairingConfig(APP_ID)
        private const val PAIR: Int = 'P'.code
        private const val MEMBER: Int = 'M'.code
        private val b64 = Base64.getUrlEncoder().withoutPadding()
        private val unb64 = Base64.getUrlDecoder()
    }

    @Serializable
    private data class SavedIdentity(val noise: String, val signing: String, val name: String)

    @Serializable
    private data class SavedState(val anywhere: Boolean = false, val onionKey: String? = null, val lastSync: Map<String, String> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var identity: DeviceIdentity = loadIdentity(defaultName)
    @Volatile var membership: MembershipLog? = vault.readText("members")?.let { MembershipLog.fromJson(it) }
        private set
    @Volatile private var state: SavedState = vault.readText("sync-state")?.let { runCatching { json.decodeFromString(SavedState.serializer(), it) }.getOrNull() } ?: SavedState()
    private val changes = FileChangeStore(vault.path("changes.log"), vault.codec)
    @Volatile private var engine: SyncEngine? = null
    private val onions = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile var torText: String = "Off."
        private set

    val myId: String get() = identity.info.id

    private fun loadIdentity(name: String): DeviceIdentity {
        vault.readText("identity")?.let { text ->
            val s = json.decodeFromString(SavedIdentity.serializer(), text)
            return DeviceIdentity(X25519.fromPrivate(unb64.decode(s.noise)), Ed25519.fromPrivate(unb64.decode(s.signing)), s.name)
        }
        val id = DeviceIdentity.generate(name.take(DeviceInfo.MAX_NAME).ifBlank { "Device" })
        saveIdentity(id)
        return id
    }

    private fun saveIdentity(id: DeviceIdentity) =
        vault.writeText("identity", json.encodeToString(SavedIdentity.serializer(), SavedIdentity(b64.encodeToString(id.noise.privateKey), b64.encodeToString(id.signing.privateKey), id.name)))

    private fun saveState(change: (SavedState) -> SavedState) {
        synchronized(this) {
            state = change(state)
            vault.writeText("sync-state", json.encodeToString(SavedState.serializer(), state))
        }
        onChanged()
    }

    private fun saveMembership(log: MembershipLog) {
        membership = log
        vault.writeText("members", log.toJson())
        onChanged()
    }

    // ---- The engine and local changes ----------------------------------------------------

    private val adapter = object : SyncAdapter {
        override val recordTypes = SyncTypes.ALL
        override fun apply(changes: List<Change>) {
            for (c in changes) {
                val values = c.body?.let { runCatching { FieldRecord.values(it) }.getOrNull() }
                if (c.type == SyncTypes.DEVICES) {
                    val onion = values?.get("onion")?.jsonPrimitive?.contentOrNull
                    if (onion != null && Regex("^[a-z2-7]{56}$").matches(onion)) onions[c.id] = onion else onions.remove(c.id)
                } else {
                    data.apply(c.type, c.id, values)
                }
            }
            onChanged()
        }
        override fun onCommand(command: Command) = "unsupported"
    }

    private fun startEngine(log: MembershipLog) {
        val e = engine
        if (e != null) { e.updateMembership(log); return }
        val created = SyncEngine(APP_ID, identity, log, changes, adapter, onMembershipChanged = { saveMembership(it) })
        engine = created
        // Onion addresses already known from earlier syncs.
        for (c in changes.since(emptyMap())) {
            if (c.type == SyncTypes.DEVICES && changes.current(c.type, c.id) == c) adapter.apply(listOf(c))
        }
        seed()
    }

    /** Puts local records Leash hasn't seen yet (made before pairing, or restored) into the change log. */
    fun seed() {
        val e = engine ?: return
        for ((type, id, fields) in data.records()) {
            if (changes.current(type, id) == null && fields.isNotEmpty()) runCatching { e.recordFields(type, id, fields) }
        }
    }

    fun localChanged(collection: String, id: String, fields: JsonObject) {
        val e = engine ?: return
        runCatching { e.recordFields(collection, id, fields) }
    }

    fun localDeleted(collection: String, id: String) {
        val e = engine ?: return
        if (changes.current(collection, id) != null) runCatching { e.record(collection, id, null) }
    }

    // ---- Group ---------------------------------------------------------------------------

    fun status(): SyncStatus {
        val log = membership
        val me = identity.info
        val members = log?.members?.map { MemberView(it.id, it.name, it.id == me.id, onions[it.id], state.lastSync[it.id]) }
            ?.sortedWith(compareBy({ !it.isMe }, { it.name.lowercase() })) ?: emptyList()
        return SyncStatus(log != null, identity.name, members, state.anywhere, torText)
    }

    fun createGroup() {
        if (membership != null) return
        val log = MembershipLog.found(identity)
        saveMembership(log)
        startEngine(log)
    }

    fun removeMember(id: String) {
        val log = membership ?: return
        val who = log.members.firstOrNull { it.id == id } ?: return
        if (who.id == myId) return
        val updated = log.remove(identity, who)
        saveMembership(updated)
        engine?.updateMembership(updated)
    }

    fun rename(name: String) {
        val clean = name.trim().take(DeviceInfo.MAX_NAME)
        if (clean.isEmpty()) return
        identity = DeviceIdentity(identity.noise, identity.signing, clean)
        saveIdentity(identity)
        membership?.let { log ->
            val updated = log.rename(identity, identity.info, clean)
            saveMembership(updated)
            engine?.updateMembership(updated)
        }
        onChanged()
    }

    private fun synced(peer: DeviceInfo) {
        saveState { it.copy(lastSync = it.lastSync + (peer.id to Instant.now().toString())) }
    }

    private fun runSync(r: PairingResult, initiator: Boolean): String {
        saveMembership(r.membership)
        startEngine(r.membership)
        return r.channel.use { ch ->
            val stats = engine!!.syncOver(ch, r.peer, initiator)
            synced(r.peer)
            describe(r.peer, stats)
        }
    }

    private fun describe(peer: DeviceInfo, s: SyncStats) = "Synced with ${peer.name}: ${s.applied} change(s) received, ${s.sent} sent."

    // ---- Showing a code (host) -----------------------------------------------------------

    private var pendingPair: LinkedBlockingQueue<Link>? = null

    /**
     * Shows a code and waits (up to its lifetime) for the other device. [onCode] gets the QR text.
     * Returns a message for the screen. Blocking; call from a background thread.
     */
    fun showCode(mode: PairMode, ui: PairingUi, cancel: () -> Boolean, onCode: (String) -> Unit): String {
        val log = membership
        if (mode != PairMode.JOIN && log == null) throw SyncFailure("This device isn't in a sync group yet.")
        if (mode == PairMode.JOIN && log != null) throw SyncFailure("This device is already in a sync group.")
        val lan = openLanListener()
        val queue = LinkedBlockingQueue<Link>()
        pendingPair = queue
        try {
            val addresses = LanNetwork.localAddresses(allowCgnat = true)
            val onion = currentService?.address
            if (addresses.isEmpty() && onion == null) throw SyncFailure("This device isn't on a network. Connect to Wi-Fi or turn on its hotspot, or turn on Sync from anywhere.")
            val code = Pairing.newCode(CONFIG, identity, mode, addresses, lan?.port ?: 0, onion)
            onCode(code.encode())
            ui.progress(if (onion != null) "Waiting for the other device. It can be on any network." else "Waiting for the other device…")
            val deadline = code.expiresAtSeconds * 1000
            while (System.currentTimeMillis() < deadline) {
                if (cancel()) throw SyncFailure("Cancelled.")
                val link = queue.poll() ?: lan?.accept(300)?.let { l -> if (l.input.read() == PAIR) l else { l.close(); null } }
                if (link == null) {
                    if (lan == null) Thread.sleep(300)
                    continue
                }
                val result = try {
                    Pairing.host(link, code, CONFIG, identity, membership, ConfirmCheck { c, p -> ui.confirm(c, p.name) }, ShowCheck { c, p -> ui.show(c, p.name) })
                } catch (e: PairingException) {
                    if (e.message?.contains("already used") == true || e.message?.contains("cancelled") == true || e.message?.contains("declined") == true) throw SyncFailure(e.message ?: "Pairing failed.")
                    continue // a wrong or broken attempt: keep waiting for the right device
                }
                ui.progress("Connected to ${result.peer.name}. Syncing…")
                return runSync(result, initiator = false)
            }
            throw SyncFailure("The code expired. Show a new one.")
        } finally {
            pendingPair = null
            lan?.close()
        }
    }

    private fun openLanListener(): LanListener? {
        for (port in 47100..47109) {
            runCatching { return LanListener(port, allowCgnat = true) }
        }
        return runCatching { LanListener(0, allowCgnat = true) }.getOrNull()
    }

    // ---- Scanning (phone) -----------------------------------------------------------------

    /** Pairs with (or syncs through) a scanned code: local network first, then Tor. Blocking. */
    fun scan(text: String, ui: PairingUi): String {
        val code = runCatching { QrPayload.parse(text) }.getOrElse { throw SyncFailure("That isn't a Work Dashboard sync code.") }
        if (code.appId != APP_ID) throw SyncFailure("That code is for a different app.")
        ui.progress("Connecting…")
        val link = try {
            if (code.addresses.isEmpty()) throw java.io.IOException("no local address")
            LanConnector.connect(code.addresses, code.port, allowCgnat = true)
        } catch (e: Exception) {
            val onion = code.onion ?: throw SyncFailure("Couldn't reach the other device on this network. Check both are on the same Wi-Fi, or turn on Sync from anywhere on the computer.")
            ui.progress("Couldn't reach it on this network. Trying through Tor…")
            connectOnion(onion, ui)
        }
        link.output.write(PAIR)
        link.output.flush()
        val result = try {
            Pairing.scan(link, code, CONFIG, identity, membership, ConfirmCheck { c, p -> ui.confirm(c, p.name) }, ShowCheck { c, p -> ui.show(c, p.name) })
        } catch (e: PairingException) {
            throw SyncFailure(e.message ?: "Pairing failed.")
        }
        ui.progress("Connected to ${result.peer.name}. Syncing…")
        return try { runSync(result, initiator = true) } finally { releaseTor() }
    }

    // ---- Sync from anywhere (Tor) ---------------------------------------------------------

    private var tor: TorProcess? = null
    private var transport: TorTransport? = null
    @Volatile private var currentService: OnionService? = null
    private var listener: TorListener? = null

    @Synchronized
    private fun ensureTor(ui: PairingUi?): TorTransport {
        transport?.let { if (tor?.isAlive == true) return it }
        val binary = torBinary() ?: throw SyncFailure("Tor isn't included in this build of the app.")
        torText = "Starting Tor…"; onChanged(); ui?.progress(torText)
        val p = try {
            TorProcess.start(binary, vault.path("tor"))
        } catch (e: Exception) {
            torText = "Tor couldn't start: ${e.message}"; onChanged()
            throw SyncFailure(if (e.message?.contains("denied", ignoreCase = true) == true) "Windows wouldn't let Tor run. Security software or a company policy is blocking it." else "Tor couldn't start: ${e.message}")
        }
        torText = "Connecting to the Tor network…"; onChanged(); ui?.progress(torText)
        try {
            p.awaitBootstrap()
        } catch (e: Exception) {
            p.close()
            torText = "Couldn't connect to the Tor network."; onChanged()
            throw SyncFailure("Couldn't connect to the Tor network. Some networks (often work or school Wi-Fi) block Tor; try mobile data.")
        }
        tor = p
        torText = "Connected to the Tor network."; onChanged()
        return TorTransport(p).also { transport = it }
    }

    private fun connectOnion(onion: String, ui: PairingUi): Link {
        val t = ensureTor(ui)
        var last: Exception? = null
        for (attempt in 1..3) {
            ui.progress(if (attempt == 1) "Reaching the computer through Tor (up to a minute)…" else "Still trying (attempt $attempt of 3)…")
            try {
                return t.connect(onion)
            } catch (e: Exception) {
                last = e
                Thread.sleep(3000)
            }
        }
        throw SyncFailure("Couldn't reach the computer through Tor. Check that Work Dashboard is open on it with Sync from anywhere turned on. (${last?.message})")
    }

    /** A phone stops Tor after each use; a computer with Sync from anywhere keeps it. */
    @Synchronized
    private fun releaseTor() {
        if (isComputer && state.anywhere) return
        tor?.close(); tor = null; transport = null
        torText = "Off."; onChanged()
    }

    /** Phone: syncs with a member computer through its onion address, with no code. Blocking. */
    fun syncWith(memberId: String, ui: PairingUi): String {
        val log = membership ?: throw SyncFailure("This device isn't in a sync group yet.")
        val onion = onions[memberId] ?: throw SyncFailure("That computer hasn't turned on Sync from anywhere.")
        try {
            val link = connectOnion(onion, ui)
            link.output.write(MEMBER)
            link.output.flush()
            val (ch, peer) = try {
                MemberSession.open(link, APP_ID, identity, log, initiator = true)
            } catch (e: PairingException) {
                throw SyncFailure("The computer didn't accept this device. It may have been removed from the group.")
            }
            ui.progress("Connected. Syncing…")
            return ch.use {
                val stats = engine!!.syncOver(it, peer, true)
                synced(peer)
                describe(peer, stats)
            }
        } finally {
            releaseTor()
        }
    }

    /** Computer: turns Sync from anywhere on or off. Blocking (starting Tor takes a while). */
    fun setAnywhere(on: Boolean) {
        saveState { it.copy(anywhere = on) }
        if (on) startHosting() else stopHosting()
    }

    /** Called at app start: resumes hosting if it was on. */
    fun resume() {
        if (isComputer && state.anywhere && membership != null) runCatching { startHosting() }
    }

    @Synchronized
    private fun startHosting() {
        if (!isComputer || listener != null) return
        val t = ensureTor(null)
        val (l, service) = t.listen(state.onionKey)
        if (state.onionKey == null) saveState { it.copy(onionKey = service.privateKey) }
        listener = l
        currentService = service
        engine?.let { e -> runCatching { e.recordFields(SyncTypes.DEVICES, myId, mapOf("onion" to JsonPrimitive(service.address), "name" to JsonPrimitive(identity.name))) } }
        torText = "Connected. Phones in your group can sync from anywhere while this app is open."; onChanged()
        Thread({ serve(l) }, "onion-accept").apply { isDaemon = true }.start()
    }

    @Synchronized
    private fun stopHosting() {
        listener?.close(); listener = null
        currentService?.let { s -> transport?.unpublish(s) }
        currentService = null
        engine?.let { e -> runCatching { e.recordFields(SyncTypes.DEVICES, myId, mapOf("onion" to JsonNull)) } }
        tor?.close(); tor = null; transport = null
        torText = "Off."; onChanged()
    }

    private fun serve(l: TorListener) {
        while (true) {
            val link = try { l.accept(0) } catch (e: Exception) { return } ?: continue
            Thread({ handle(link) }, "onion-session").apply { isDaemon = true }.start()
        }
    }

    private fun handle(link: Link) {
        try {
            when (link.input.read()) {
                PAIR -> pendingPair?.offer(link) ?: link.close()
                MEMBER -> {
                    val log = membership ?: return link.close()
                    val (ch, peer) = MemberSession.open(link, APP_ID, identity, log, initiator = false)
                    ch.use { engine?.syncOver(it, peer, false) }
                    synced(peer)
                }
                else -> link.close()
            }
        } catch (e: Exception) {
            runCatching { link.close() }
        }
    }

    fun close() {
        stopHostingQuietly()
        changes.close()
    }

    private fun stopHostingQuietly() = runCatching {
        listener?.close(); tor?.close()
    }

    init {
        membership?.let { startEngine(it) }
    }
}
