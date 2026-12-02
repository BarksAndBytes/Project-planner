package io.github.barksandbytes.workdashboard.glue

import io.github.barksandbytes.leash.pairing.PairMode
import io.github.barksandbytes.workdashboard.data.ChangeListener
import io.github.barksandbytes.workdashboard.data.Coll
import io.github.barksandbytes.workdashboard.data.PasscodeRecord
import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.data.autoSave
import io.github.barksandbytes.workdashboard.sync.Backup
import io.github.barksandbytes.workdashboard.sync.KeyWrapper
import io.github.barksandbytes.workdashboard.sync.LegacyData
import io.github.barksandbytes.workdashboard.sync.LocalData
import io.github.barksandbytes.workdashboard.sync.PairingUi
import io.github.barksandbytes.workdashboard.sync.Passcodes
import io.github.barksandbytes.workdashboard.sync.SyncService
import io.github.barksandbytes.workdashboard.sync.SyncStatus
import io.github.barksandbytes.workdashboard.sync.Vault
import io.github.barksandbytes.workdashboard.sync.qrModules
import io.github.barksandbytes.workdashboard.ui.CodeMode
import io.github.barksandbytes.workdashboard.ui.PassCheck
import io.github.barksandbytes.workdashboard.ui.QrImage
import io.github.barksandbytes.workdashboard.ui.SecurityOps
import io.github.barksandbytes.workdashboard.ui.SyncControl
import io.github.barksandbytes.workdashboard.ui.SyncMember
import io.github.barksandbytes.workdashboard.ui.SyncPrompts
import io.github.barksandbytes.workdashboard.ui.SyncView
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.Executors

// The parts both apps share that need the JVM: encrypted storage, Leash sync, passcodes and backups.
// Compiled into each app (src dir ../appCommon/kotlin), against that app's own build of :shared.

/**
 * Opens the encrypted data and the sync service. If the data can't be read, [loadError] says why
 * and nothing is ever saved over it.
 */
class AppServices(
    dataDir: File,
    wrapper: KeyWrapper,
    deviceName: String,
    private val isPhone: Boolean,
    torBinary: () -> File?,
    private val main: CoroutineDispatcher,
    /** The plain file an earlier preview build saved; moved into the encrypted store, then deleted. */
    legacyFile: File? = null,
    /** Where the earlier (Tauri) app may have kept its encrypted data; copied in once, never changed. */
    earlierAppDirs: List<File> = emptyList(),
) {
    /** Set when data was brought over from the earlier app on this start. */
    var importMessage: String? = null
        private set
    val store = Store()
    var loadError: String? = null
        private set
    private val vault: Vault? = try {
        Vault(dataDir, wrapper)
    } catch (e: Exception) {
        loadError = e.message ?: "Couldn't open this device's data."
        null
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncThread = Executors.newSingleThreadExecutor { r -> Thread(r, "sync-records").apply { isDaemon = true } }
    val sync: SyncService?
    val syncControl: SyncControlImpl?

    init {
        if (vault != null) {
            try {
                val saved = vault.readText("data")
                if (saved != null) {
                    store.load(saved)
                } else if (legacyFile != null && legacyFile.exists()) {
                    store.load(legacyFile.readText())
                    vault.writeText("data", store.serialize())
                    legacyFile.delete()
                } else {
                    val earlier = earlierAppDirs.firstNotNullOfOrNull { dir -> runCatching { LegacyData.read(dir, wrapper) }.getOrNull() }
                    if (earlier != null) {
                        val dropped = store.load(earlier)
                        vault.writeText("data", store.serialize())
                        importMessage = "Brought over ${store.projects().size} project(s) and ${store.log().size} log entries from the earlier app." +
                            (if (dropped > 0) " $dropped damaged item(s) were skipped." else "") + " Its own copy is unchanged."
                    }
                }
            } catch (e: Exception) {
                loadError = "Couldn't load saved data: ${e.message}. Nothing will be saved until this is fixed."
            }
        }
        scope.autoSave(store, blocked = { loadError != null || vault == null }, onError = {}) { text -> vault?.writeText("data", text) }

        var control: SyncControlImpl? = null
        val v = vault
        sync = if (v != null && loadError == null) {
            runCatching {
                SyncService(v, Bridge(), deviceName, !isPhone, torBinary) { control?.refresh() }
            }.getOrNull()
        } else null
        control = sync?.let { SyncControlImpl(it, isPhone) }
        syncControl = control
        sync?.let { s ->
            store.listener = object : ChangeListener {
                override fun changed(coll: Coll, id: String, fields: JsonObject) = syncThread.execute { s.localChanged(coll.key, id, fields) }
                override fun deleted(coll: Coll, id: String) = syncThread.execute { s.localDeleted(coll.key, id) }
            }
            scope.launch { s.resume(); control?.refresh() }
        }
    }

    /** The store as Leash sees it. Remote changes are applied on the UI thread. */
    private inner class Bridge : LocalData {
        private val keys = listOf(Coll.PROJECTS, Coll.TASKS, Coll.LOG, Coll.MEASUREMENTS, Coll.SETTINGS)
        // Read directly (also called during start-up, on the UI thread); copies so a concurrent edit can't break it.
        override fun records() = keys.flatMap { c ->
            store.recs(c).toList().map { r -> Triple(c.key, r.id, JsonObject(r.fields + ("createdAt" to JsonPrimitive(r.createdAt)))) }
        }
        override fun apply(collection: String, id: String, values: JsonObject?) {
            val c = Coll.byKey(collection) ?: return
            runBlocking(main) { store.applyRemote(c, id, values) }
        }
    }

    val security = object : SecurityOps {
        override suspend fun hashPasscode(passcode: String) = withContext(Dispatchers.Default) {
            Passcodes.hash(passcode).let { PasscodeRecord(it.salt, it.hash, it.iterations) }
        }
        override suspend fun checkPasscode(record: PasscodeRecord, passcode: String, fails: Int, until: Long) = withContext(Dispatchers.Default) {
            val r = Passcodes.check(Passcodes.Record(record.salt, record.hash, record.iterations), passcode, fails, until)
            PassCheck(r.ok, r.fails, r.until, r.waitMs)
        }
        override suspend fun createBackup(json: String, passphrase: String) = withContext(Dispatchers.Default) { Backup.create(json, passphrase) }
        override suspend fun openBackup(bytes: ByteArray, passphrase: String) = withContext(Dispatchers.Default) { Backup.open(bytes, passphrase).json }
    }
}

/** Update check and install, with the platform's own installer step. */
class UpdateImpl(private val currentBuild: Int, private val assetName: String, private val dir: File, private val installFile: (File) -> String) : io.github.barksandbytes.workdashboard.ui.UpdateOps {
    private val updates = io.github.barksandbytes.workdashboard.sync.Updates()
    private var found: io.github.barksandbytes.workdashboard.sync.Updates.Available? = null

    override suspend fun check(): String? = withContext(Dispatchers.IO) {
        updates.check(currentBuild, assetName).also { found = it }?.let { "build ${it.build}" }
    }

    override suspend fun install(): String {
        val a = found ?: withContext(Dispatchers.IO) { updates.check(currentBuild, assetName) } ?: return "You have the newest version."
        val file = withContext(Dispatchers.IO) { updates.download(a, dir) }
        return installFile(file)
    }
}

class SyncControlImpl(private val service: SyncService, isPhone: Boolean) : SyncControl {
    /** Set by the phone app: opens the camera and returns the scanned text. */
    var scanner: (suspend () -> String?)? = null

    private val _view = MutableStateFlow(service.status().toView())
    override val view: StateFlow<SyncView> = _view
    override val canScan = isPhone
    override val canHostAnywhere = !isPhone

    fun refresh() { _view.value = service.status().toView() }

    private fun SyncStatus.toView() = SyncView(
        inGroup, myName,
        members.map { SyncMember(it.id, it.name, it.isMe, it.onion != null, it.lastSync) },
        anywhere, tor,
    )

    private fun ui(p: SyncPrompts) = object : PairingUi {
        override fun confirm(check: String, peerName: String) = runBlocking { p.confirm(check, peerName) }
        override fun show(check: String, peerName: String) = p.show(check, peerName)
        override fun progress(text: String) = p.progress(text)
    }

    private suspend fun <T> io(block: () -> T): T = try {
        withContext(Dispatchers.IO) { block() }
    } finally {
        refresh()
    }

    override suspend fun createGroup() = io { service.createGroup() }

    override suspend fun showCode(mode: CodeMode, prompts: SyncPrompts, cancel: () -> Boolean, onQr: (QrImage) -> Unit): String = io {
        val m = when (mode) { CodeMode.SYNC -> PairMode.SYNC; CodeMode.INVITE -> PairMode.INVITE; CodeMode.JOIN -> PairMode.JOIN }
        service.showCode(m, ui(prompts), cancel) { text -> val (size, bits) = qrModules(text); onQr(QrImage(size, bits)) }
    }

    override suspend fun scan(prompts: SyncPrompts): String {
        val text = scanner?.invoke() ?: throw IllegalStateException("No code scanned.")
        return io { service.scan(text, ui(prompts)) }
    }

    override suspend fun syncWith(memberId: String, prompts: SyncPrompts): String = io { service.syncWith(memberId, ui(prompts)) }
    override suspend fun remove(memberId: String) = io { service.removeMember(memberId) }
    override suspend fun rename(name: String) = io { service.rename(name) }
    override suspend fun setAnywhere(on: Boolean) = io { service.setAnywhere(on) }
}
