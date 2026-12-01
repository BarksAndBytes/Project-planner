package io.github.barksandbytes.workdashboard

import android.app.Application
import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.data.autoSave
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Holds the store for the life of the process, so it survives screen rotation. */
class WorkDashboardApp : Application() {
    val store = Store()
    var loadError: String? = null
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val file = File(filesDir, "work-dashboard.json")
        try {
            if (file.exists()) store.load(file.readText())
        } catch (e: Exception) {
            // Never overwrite data that couldn't be read.
            loadError = "Couldn't load saved data: ${e.message}. Nothing will be saved until this is fixed."
        }
        scope.autoSave(store, blocked = { loadError != null }, onError = {}) { text ->
            val tmp = File(filesDir, "work-dashboard.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
