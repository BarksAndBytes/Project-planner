package io.github.barksandbytes.workdashboard.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.barksandbytes.workdashboard.data.PasscodeRecord
import io.github.barksandbytes.workdashboard.data.Store

sealed interface Route {
    data object Dashboard : Route
    data object Projects : Route
    data object NewProject : Route
    data class Project(val id: String, val tab: String = "overview") : Route
    data class EditProject(val id: String) : Route
    data object Notes : Route
    data object Settings : Route
    data object Sync : Route
    data class Export(val projectId: String? = null) : Route
    data object Search : Route
    data object Backup : Route
    data object Security : Route
}

/** What the Quick log sheet is editing: a new entry (optionally for a project) or an existing one. */
data class EntryTarget(val projectId: String?, val entryId: String? = null, val type: String? = null)

/** Things only the platform can do (Android or Windows). */
interface Platform {
    val name: String
    val isPhone: Boolean
    /** Speech to text; null when the device has none (Windows types into the box instead). */
    val voice: (suspend () -> String?)?
    val sync: SyncControl?
    val security: SecurityOps
    val files: FileOps
    /** Null when this build can't update itself. */
    val updates: UpdateOps?
    /** Platform-only settings shown in Settings (Android: Quick log on the lock screen). */
    val extraSettings: (@androidx.compose.runtime.Composable () -> Unit)? get() = null
}

interface UpdateOps {
    /** A description of a newer build ("build 42"), or null when this one is current. Throws on network errors. */
    suspend fun check(): String?
    /** Downloads, checks and starts installing the newer build. Returns a message for the user. */
    suspend fun install(): String
}

data class PassCheck(val ok: Boolean, val fails: Int, val until: Long, val waitMs: Long)

/** Passcode hashing and backup encryption (PBKDF2, AES-GCM), done by the platform. */
interface SecurityOps {
    suspend fun hashPasscode(passcode: String): PasscodeRecord
    suspend fun checkPasscode(record: PasscodeRecord, passcode: String, fails: Int, until: Long): PassCheck
    suspend fun createBackup(json: String, passphrase: String): ByteArray
    /** Returns the backup's data; throws with a message for the user. */
    suspend fun openBackup(bytes: ByteArray, passphrase: String): String
}

interface FileOps {
    /** Saves (Windows: to Downloads) or shares (Android: share sheet) a file. Returns a message for the user. */
    suspend fun save(name: String, bytes: ByteArray, mime: String): String
    /** Lets the user choose a file; null if they cancel. */
    suspend fun pick(): ByteArray?
}

enum class CodeMode { SYNC, INVITE, JOIN }

data class SyncMember(val id: String, val name: String, val isMe: Boolean, val reachable: Boolean, val lastSync: String?)

data class SyncView(val inGroup: Boolean, val myName: String, val members: List<SyncMember>, val anywhere: Boolean, val tor: String)

class QrImage(val size: Int, val bits: BooleanArray)

/** What a pairing or sync shows while it runs. */
interface SyncPrompts {
    suspend fun confirm(check: String, peer: String): Boolean
    fun show(check: String, peer: String)
    fun progress(text: String)
}

/** Pairing and sync (Leash), provided by the platform. Every action returns a message or throws one. */
interface SyncControl {
    val view: kotlinx.coroutines.flow.StateFlow<SyncView>
    /** Phones scan codes; computers show them. */
    val canScan: Boolean
    val canHostAnywhere: Boolean
    suspend fun createGroup()
    suspend fun showCode(mode: CodeMode, prompts: SyncPrompts, cancel: () -> Boolean, onQr: (QrImage) -> Unit): String
    suspend fun scan(prompts: SyncPrompts): String
    suspend fun syncWith(memberId: String, prompts: SyncPrompts): String
    suspend fun remove(memberId: String)
    suspend fun rename(name: String)
    suspend fun setAnywhere(on: Boolean)
}

class AppState(val store: Store, val platform: Platform, val version: String) {
    private val stack = mutableStateListOf<Route>(Route.Dashboard)
    val route: Route get() = stack.last()
    var entry by mutableStateOf<EntryTarget?>(null)
    var message by mutableStateOf<String?>(null)
    /** App lock: true until the passcode is entered (set at start when a lock exists). */
    var locked by mutableStateOf(store.local.appLock != null)
    /** Kiosk mode: unlocked for edits until idle. */
    var kioskUnlocked by mutableStateOf(false)
    /** A newer build found by the update check, if any. */
    var updateAvailable by mutableStateOf<String?>(null)

    init {
        store.guard = {
            if (store.local.kiosk?.enabled == true && !kioskUnlocked) "This kiosk is locked. Tap Unlock and enter its passcode to make changes." else null
        }
    }

    fun go(r: Route) {
        if (r == Route.Dashboard || r == Route.Projects || r == Route.Settings) {
            stack.clear()
            if (r != Route.Dashboard) stack.add(Route.Dashboard)
        }
        stack.add(r)
    }

    fun replace(r: Route) {
        stack.removeAt(stack.lastIndex)
        stack.add(r)
    }

    /** The phone's Back button: closes the open sheet first, then goes back a screen. */
    fun back(): Boolean {
        if (entry != null) { entry = null; return true }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); return true }
        return false
    }
}
