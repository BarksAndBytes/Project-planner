package io.github.barksandbytes.workdashboard

import android.app.Application
import android.os.Build
import io.github.barksandbytes.workdashboard.glue.AppServices
import kotlinx.coroutines.Dispatchers
import java.io.File

/** Holds the data and sync service for the life of the process, so they survive screen rotation. */
class WorkDashboardApp : Application() {
    /**
     * Folders under this app's private storage where the earlier (Tauri) app kept data.enc. Only
     * found once this app has the earlier app's ID (the preview's own ID can't see them).
     */
    private fun earlierAppDirs(): List<File> {
        val root = File(applicationInfo.dataDir)
        val ours = File(filesDir, "data").absolutePath
        return root.walkTopDown().maxDepth(3)
            .filter { it.name == "data.enc" && File(it.parentFile, "key.wrapped").isFile && !it.absolutePath.startsWith(ours) }
            .mapNotNull { it.parentFile }.toList()
    }

    lateinit var services: AppServices
        private set

    override fun onCreate() {
        super.onCreate()
        services = AppServices(
            dataDir = File(filesDir, "data"),
            wrapper = KeystoreWrapper,
            deviceName = Build.MODEL ?: "Phone",
            isPhone = true,
            torBinary = { File(applicationInfo.nativeLibraryDir, "libtor.so").takeIf { it.isFile } },
            main = Dispatchers.Main,
            legacyFile = File(filesDir, "work-dashboard.json"),
            earlierAppDirs = earlierAppDirs(),
        )
    }
}
