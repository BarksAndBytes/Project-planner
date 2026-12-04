package io.github.barksandbytes.workdashboard.lock

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.WorkDashboardApp
import io.github.barksandbytes.workdashboard.data.Coll
import io.github.barksandbytes.workdashboard.data.ValidationError
import io.github.barksandbytes.workdashboard.model.LOG_TYPES
import io.github.barksandbytes.workdashboard.model.LOG_TYPE_LABELS
import io.github.barksandbytes.workdashboard.model.detectType
import io.github.barksandbytes.workdashboard.model.todayIso
import io.github.barksandbytes.workdashboard.ui.Muted
import io.github.barksandbytes.workdashboard.ui.Picker
import io.github.barksandbytes.workdashboard.ui.RowLine
import io.github.barksandbytes.workdashboard.ui.WorkDashboardTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.coroutines.resume

/**
 * Quick log over the lock screen. Add-only: it shows nothing you've logged (only project names,
 * if allowed in Settings), so someone holding the locked phone can't read your data. Closes on
 * unlock, Back, or Close.
 */
class LockQuickLogActivity : ComponentActivity() {
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish() // USER_PRESENT
    }

    /** What a voice attempt gave: the words, or why there are none. */
    private sealed interface Heard {
        data class Words(val text: String) : Heard
        data class Problem(val text: String) : Heard
    }

    private fun problemFor(error: Int) = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The speech service isn't allowed to use the microphone while the phone is locked. Use the keyboard's microphone instead."
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that. Tap Speak and try again."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "The speech service needs a connection right now. Use the keyboard's microphone instead."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech service is busy. Try again in a moment."
        SpeechRecognizer.ERROR_AUDIO -> "Couldn't record audio."
        else -> "Voice didn't work here (error $error). Use the keyboard's microphone instead."
    }

    /** Speech in this process (the speech prompt activity can't open over the lock screen). */
    private suspend fun listen(onDevice: Boolean = false): Heard = suspendCancellableCoroutine { cont ->
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            cont.resume(Heard.Problem("Allow the microphone first: unlock, then Settings → Quick log on the lock screen → Allow the microphone."))
            return@suspendCancellableCoroutine
        }
        val r = when {
            onDevice && Build.VERSION.SDK_INT >= 31 -> SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            SpeechRecognizer.isRecognitionAvailable(this) -> SpeechRecognizer.createSpeechRecognizer(this)
            Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this) -> SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            else -> null
        }
        if (r == null) {
            cont.resume(Heard.Problem("This phone has no speech service the app can use. Use the keyboard's microphone instead."))
            return@suspendCancellableCoroutine
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                r.destroy()
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (cont.isActive) cont.resume(if (text.isNullOrBlank()) Heard.Problem(problemFor(SpeechRecognizer.ERROR_NO_MATCH)) else Heard.Words(text))
            }
            override fun onError(error: Int) { r.destroy(); if (cont.isActive) cont.resume(Heard.Problem(problemFor(error))) }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName),
        )
        cont.invokeOnCancellation { r.destroy() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(false)
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(unlockReceiver, filter)

        val store = (application as WorkDashboardApp).services.store
        setContent {
            val settings = remember { store.settings() }
            WorkDashboardTheme(settings.palette, settings.mode) {
                val cfg = store.local.lockScreen
                val projects = remember { if (cfg.showProjects) store.projects().filter { !it.archived && it.status != "Done" }.sortedBy { it.name.lowercase() } else emptyList() }
                var projectId by remember { mutableStateOf("") }
                var type by remember { mutableStateOf("success") }
                var text by remember { mutableStateOf("") }
                var msg by remember { mutableStateOf<String?>(null) }
                val scope = rememberCoroutineScope()
                // A widget-style card floating over the lock screen; the window itself is transparent.
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp), contentAlignment = Alignment.Center) {
                    Card(
                        Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)),
                    ) {
                        Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Quick log", style = MaterialTheme.typography.headlineSmall)
                            RowLine {
                                if (cfg.showProjects) Picker("Project", listOf("" to "No project (general note)") + projects.map { it.id to it.name }, projectId, { projectId = it }, Modifier.weight(1f))
                                Picker("Type", LOG_TYPES.map { it to LOG_TYPE_LABELS.getValue(it) }, type, { type = it }, Modifier.weight(1f))
                            }
                            OutlinedTextField(text, { text = it.take(2000) }, label = { Text("What happened?") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                            RowLine {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        msg = "Listening…"
                                        var heard = listen()
                                        // Some speech services refuse while locked; the on-device one may not.
                                        if (heard is Heard.Problem && Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this@LockQuickLogActivity)) {
                                            val again = listen(onDevice = true)
                                            if (again is Heard.Words) heard = again
                                        }
                                        val spoken = when (val h = heard) {
                                            is Heard.Words -> h.text
                                            is Heard.Problem -> { msg = h.text; return@launch }
                                        }
                                        msg = null
                                        val d = detectType(spoken)
                                        d.type?.let { type = it }
                                        text = if (text.isBlank()) d.text else "${text.trim()} ${d.text}"
                                    }
                                }) { Text("🎤 Speak") }
                                Spacer(Modifier.weight(1f))
                                Button(onClick = {
                                    val d = detectType(text)
                                    val finalType = d.type ?: type
                                    msg = try {
                                        if (store.local.kiosk?.enabled == true) throw ValidationError(listOf("Kiosk mode is on: unlock the phone to log."))
                                        store.create(Coll.LOG, buildJsonObject {
                                            put("projectId", if (projectId.isEmpty()) JsonNull else JsonPrimitive(projectId))
                                            put("type", JsonPrimitive(finalType)); put("text", JsonPrimitive(d.text)); put("date", JsonPrimitive(todayIso()))
                                            put("source", JsonPrimitive("typed"))
                                        })
                                        text = ""
                                        scope.launch { delay(1200); finish() }
                                        "Saved ✓"
                                    } catch (e: ValidationError) { e.message }
                                }) { Text("Save") }
                            }
                            msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                            OutlinedButton(
                                onClick = { keyguard.requestDismissKeyguard(this@LockQuickLogActivity, null) },
                                modifier = Modifier.fillMaxWidth().height(64.dp),
                            ) { Text("🔓  Unlock", style = MaterialTheme.typography.titleLarge) }
                            Muted("Only adds entries. Nothing you've logged is shown here. Back shows the normal lock screen.")
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (power.isInteractive && !keyguard.isKeyguardLocked) finish()
    }

    override fun onDestroy() {
        unregisterReceiver(unlockReceiver)
        super.onDestroy()
    }
}
