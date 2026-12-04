package io.github.barksandbytes.workdashboard.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.platform.win32.Crypt32Util
import io.github.barksandbytes.leash.tor.BundledTor
import io.github.barksandbytes.workdashboard.glue.AppServices
import io.github.barksandbytes.workdashboard.sync.KeyWrapper
import io.github.barksandbytes.workdashboard.ui.App
import io.github.barksandbytes.workdashboard.ui.AppState
import io.github.barksandbytes.workdashboard.ui.FileOps
import io.github.barksandbytes.workdashboard.ui.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Robot
import java.awt.event.KeyEvent
import java.io.File

private val isWindows = System.getProperty("os.name").lowercase().startsWith("windows")

/** %APPDATA%\Work Dashboard on Windows, ~/.work-dashboard elsewhere. */
private fun dataDir(): File {
    val appData = System.getenv("APPDATA")
    val dir = if (appData != null) File(appData, "Work Dashboard") else File(System.getProperty("user.home"), ".work-dashboard")
    // The Kotlin preview kept its data (and its place in the sync group) here: carry it over once.
    val preview = appData?.let { File(it, "Work Dashboard Preview") }
    if (preview != null && File(preview, "data").isDirectory && !File(dir, "data").exists()) {
        runCatching { File(preview, "data").copyRecursively(File(dir, "data")) }
    }
    dir.mkdirs()
    return dir
}

/** Windows Data Protection (DPAPI): the data key can only be unwrapped by this Windows user on this PC. */
private object Dpapi : KeyWrapper {
    override fun wrap(key: ByteArray): ByteArray = Crypt32Util.cryptProtectData(key)
    override fun unwrap(blob: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(blob)
}

/** For development on Linux/macOS only: the key file is readable by this user. */
private object DevOnly : KeyWrapper {
    override fun wrap(key: ByteArray) = key
    override fun unwrap(blob: ByteArray) = blob
}

/** Windows voice typing (Win+H) types into the focused box; nothing comes back directly. */
private suspend fun windowsVoiceTyping(): String? {
    runCatching {
        val r = Robot()
        r.keyPress(KeyEvent.VK_WINDOWS); r.keyPress(KeyEvent.VK_H)
        r.keyRelease(KeyEvent.VK_H); r.keyRelease(KeyEvent.VK_WINDOWS)
    }
    return null
}

private val files = object : FileOps {
    override suspend fun save(name: String, bytes: ByteArray, mime: String): String = withContext(Dispatchers.IO) {
        val downloads = File(System.getProperty("user.home"), "Downloads").apply { mkdirs() }
        val clean = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        var f = File(downloads, clean)
        var n = 2
        while (f.exists()) f = File(downloads, clean.substringBeforeLast('.') + " ($n)." + clean.substringAfterLast('.')).also { n++ }
        f.writeBytes(bytes)
        runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(downloads) }
        "Saved to Downloads: ${f.name}"
    }

    override suspend fun pick(): ByteArray? = withContext(Dispatchers.Swing) {
        val d = FileDialog(null as Frame?, "Choose a backup file", FileDialog.LOAD)
        d.isVisible = true
        val file = d.file ?: return@withContext null
        File(d.directory, file).readBytes()
    }
}

fun main() {
    val dir = dataDir()
    val services = AppServices(
        dataDir = File(dir, "data"),
        wrapper = if (isWindows) Dpapi else DevOnly,
        deviceName = System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull() ?: "Computer",
        isPhone = false,
        torBinary = { BundledTor.extract(File(dir, "tor-bin")) },
        main = Dispatchers.Swing,
        legacyFile = File(dir, "work-dashboard.json"),
        // The current (Tauri) app's data folder: %APPDATA%\<its identifier>.
        earlierAppDirs = listOfNotNull(System.getenv("APPDATA")?.let { File(it, "io.github.barksandbytes.workdashboard") }),
    )
    val state = AppState(
        services.store,
        object : Platform {
            override val name = "Windows"
            override val isPhone = false
            override val voice: (suspend () -> String?)? = if (isWindows) ({ windowsVoiceTyping() }) else null
            override val sync = services.syncControl
            override val security = services.security
            override val files = io.github.barksandbytes.workdashboard.desktop.files
            override val updates = System.getProperty("jpackage.app-version")?.substringAfterLast('.')?.toIntOrNull()?.takeIf { isWindows }?.let { build ->
                io.github.barksandbytes.workdashboard.glue.UpdateImpl(build, "WorkDashboard-x64.msi", File(dir, "updates")) { msi ->
                    ProcessBuilder("msiexec", "/i", msi.absolutePath, "/passive", "/norestart").start()
                    services.sync?.close()
                    kotlin.system.exitProcess(0)
                }
            }
        },
        System.getProperty("jpackage.app-version") ?: "preview",
    )
    state.message = services.loadError ?: services.importMessage
    application {
        Window(onCloseRequest = { services.sync?.close(); exitApplication() }, title = "Work Dashboard", state = rememberWindowState(width = 1100.dp, height = 780.dp)) {
            App(state)
        }
    }
}
