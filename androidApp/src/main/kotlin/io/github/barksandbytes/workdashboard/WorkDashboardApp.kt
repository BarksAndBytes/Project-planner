package io.github.barksandbytes.workdashboard

import android.app.Application
import android.os.Build
import io.github.barksandbytes.workdashboard.glue.AppServices
import kotlinx.coroutines.Dispatchers
import java.io.File

/** Holds the data and sync service for the life of the process, so they survive screen rotation. */
class WorkDashboardApp : Application() {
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
        )
    }
}
