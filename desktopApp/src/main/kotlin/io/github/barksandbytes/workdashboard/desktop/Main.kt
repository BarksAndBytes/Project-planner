package io.github.barksandbytes.workdashboard.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.data.autoSave
import io.github.barksandbytes.workdashboard.ui.App
import io.github.barksandbytes.workdashboard.ui.AppState
import io.github.barksandbytes.workdashboard.ui.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.awt.Robot
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** %APPDATA%\Work Dashboard Preview on Windows, ~/.work-dashboard-preview elsewhere. */
private fun dataDir(): File {
    val appData = System.getenv("APPDATA")
    val dir = if (appData != null) File(appData, "Work Dashboard Preview") else File(System.getProperty("user.home"), ".work-dashboard-preview")
    dir.mkdirs()
    return dir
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

fun main() {
    val store = Store()
    val file = File(dataDir(), "work-dashboard.json")
    var loadError: String? = null
    try {
        if (file.exists()) store.load(file.readText())
    } catch (e: Exception) {
        loadError = "Couldn't load saved data: ${e.message}. Nothing will be saved until this is fixed."
    }
    CoroutineScope(SupervisorJob() + Dispatchers.IO).autoSave(store, blocked = { loadError != null }, onError = {}) { text ->
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
    val version = AppState::class.java.`package`?.implementationVersion ?: "preview"
    val state = AppState(
        store,
        object : Platform {
            override val name = "Windows"
            override val voice: (suspend () -> String?) = { windowsVoiceTyping() }
        },
        System.getProperty("jpackage.app-version") ?: version,
    )
    state.message = loadError
    application {
        Window(onCloseRequest = ::exitApplication, title = "Work Dashboard (preview)", state = rememberWindowState(width = 1100.dp, height = 780.dp)) {
            App(state)
        }
    }
}
