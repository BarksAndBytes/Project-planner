package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.data.ValidationError
import io.github.barksandbytes.workdashboard.model.validDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject

@Composable
fun SettingsScreen(state: AppState, version: Long) {
    val store = state.store
    val s = remember(version) { store.settings() }
    fun set(key: String, value: Any?) {
        val v = when (value) {
            null -> JsonNull
            is Boolean -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
        try { store.updateSettings(JsonObject(mapOf(key to v))) } catch (e: ValidationError) { state.message = e.message }
    }
    var owner by remember(s.ownerName) { mutableStateOf(s.ownerName) }
    var review by remember(s.lastReviewDate) { mutableStateOf(s.lastReviewDate ?: "") }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Section("Look") {
            Picker("Palette", PALETTES.map { (k, p) -> k to p.name }, s.palette, { set("palette", it) })
            Picker("Light or dark", listOf("auto" to "Follow the device", "light" to "Light", "dark" to "Dark"), s.mode, { set("mode", it) })
        }
        Section("You") {
            OutlinedTextField(owner, { owner = it; set("ownerName", it) }, label = { Text("Your name (for work summaries)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(review, {
                review = it
                if (it.isEmpty()) set("lastReviewDate", null) else if (validDate(it)) set("lastReviewDate", it)
            }, label = { Text("Date of your last review (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Section("Automatic log entries") {
            Toggle("Log a success when a project reaches a new stage", s.autoLogStage) { set("autoLogStage", it) }
            Toggle("Log a success when a task is completed", s.autoLogTasks) { set("autoLogTasks", it) }
            Toggle("Friday reminder to log the week's wins", s.weeklyNudge) { set("weeklyNudge", it) }
        }
        Section("About") {
            Text("Work Dashboard ${state.version} on ${state.platform.name}")
            Muted("Kotlin preview. Still to come in this version: sync with Leash, work summary export, backup, app lock and kiosk mode, search, updates.")
        }
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    RowLine {
        Text(label, Modifier.weight(1f))
        Switch(on, onChange)
    }
}
