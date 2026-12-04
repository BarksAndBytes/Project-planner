package io.github.barksandbytes.workdashboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.github.barksandbytes.workdashboard.ui.App
import io.github.barksandbytes.workdashboard.ui.AppState
import io.github.barksandbytes.workdashboard.ui.FileOps
import io.github.barksandbytes.workdashboard.ui.Platform
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

class MainActivity : ComponentActivity() {
    private var pendingSpeech: CancellableContinuation<String?>? = null
    private var pendingScan: CancellableContinuation<String?>? = null
    private var pendingPick: CancellableContinuation<Uri?>? = null

    // Android's own speech prompt (offline once the language pack is installed).
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = if (result.resultCode == Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() else null
        pendingSpeech?.resume(text); pendingSpeech = null
    }

    private val scanner = registerForActivityResult(ScanContract()) { r -> pendingScan?.resume(r.contents); pendingScan = null }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pendingPick?.resume(uri); pendingPick = null }

    private suspend fun listen(): String? = suspendCancellableCoroutine { cont ->
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "What happened?")
        if (intent.resolveActivity(packageManager) == null) { cont.resume(null); return@suspendCancellableCoroutine }
        pendingSpeech = cont
        speech.launch(intent)
    }

    private suspend fun scan(): String? = suspendCancellableCoroutine { cont ->
        pendingScan = cont
        scanner.launch(
            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the code on the computer").setBeepEnabled(false).setOrientationLocked(false),
        )
    }

    private val files = object : FileOps {
        override suspend fun save(name: String, bytes: ByteArray, mime: String): String {
            val uri = withContext(Dispatchers.IO) {
                val dir = File(cacheDir, "exports").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() } // only the newest export stays
                val f = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                f.writeBytes(bytes)
                FileProvider.getUriForFile(this@MainActivity, "$packageName.exports", f)
            }
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Save or send $name"))
            return "Choose where to save or send $name."
        }

        override suspend fun pick(): ByteArray? {
            val uri = suspendCancellableCoroutine<Uri?> { cont -> pendingPick = cont; picker.launch(arrayOf("*/*")) } ?: return null
            return withContext(Dispatchers.IO) { contentResolver.openInputStream(uri)?.use { it.readBytes() } }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val services = (application as WorkDashboardApp).services
        services.syncControl?.scanner = { scan() }
        @Suppress("DEPRECATION") // longVersionCode needs Android 9; this still runs on 8
        val build = packageManager.getPackageInfo(packageName, 0).versionCode - 10_000
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        val state = AppState(
            services.store,
            object : Platform {
                override val name = "Android"
                override val isPhone = true
                override val voice: (suspend () -> String?) = { listen() }
                override val sync = services.syncControl
                override val security = services.security
                override val files = this@MainActivity.files
                override val extraSettings: (@androidx.compose.runtime.Composable () -> Unit) = { io.github.barksandbytes.workdashboard.lock.LockScreenSettings(services.store) }
                override val updates = io.github.barksandbytes.workdashboard.glue.UpdateImpl(
                    currentBuild = build,
                    assetName = "WorkDashboard.apk",
                    dir = File(cacheDir, "updates"),
                ) { apk ->
                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.exports", apk)
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Confirm the update on the next screen. Your data stays."
                }
            },
            version,
        )
        (services.loadError ?: services.importMessage)?.let { state.message = it }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!state.back()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        io.github.barksandbytes.workdashboard.lock.LockWatcherService.sync(this)
        setContent { App(state) }
    }
}
