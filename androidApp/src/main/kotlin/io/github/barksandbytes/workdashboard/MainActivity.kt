package io.github.barksandbytes.workdashboard

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import io.github.barksandbytes.workdashboard.ui.App
import io.github.barksandbytes.workdashboard.ui.AppState
import io.github.barksandbytes.workdashboard.ui.Platform
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class MainActivity : ComponentActivity() {
    private var pendingSpeech: CancellableContinuation<String?>? = null

    // Android's own speech prompt (offline once the language pack is installed).
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else null
        pendingSpeech?.resume(text)
        pendingSpeech = null
    }

    private suspend fun listen(): String? = suspendCancellableCoroutine { cont ->
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "What happened?")
        if (intent.resolveActivity(packageManager) == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        pendingSpeech = cont
        speech.launch(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as WorkDashboardApp
        val state = AppState(
            app.store,
            object : Platform {
                override val name = "Android"
                override val voice: (suspend () -> String?) = { listen() }
            },
            BuildConfigInfo.version(this),
        )
        app.loadError?.let { state.message = it }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!state.back()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        setContent { App(state) }
    }
}

private object BuildConfigInfo {
    fun version(a: Activity): String = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull() ?: "?"
}
