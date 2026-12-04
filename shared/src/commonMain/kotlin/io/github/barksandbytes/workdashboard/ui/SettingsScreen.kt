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
import kotlinx.coroutines.launch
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
        Section {
            RowLine {
                androidx.compose.material3.Button(onClick = { state.go(Route.Sync) }) { Text("Sync") }
                androidx.compose.material3.OutlinedButton(onClick = { state.go(Route.Backup) }) { Text("Backup") }
                androidx.compose.material3.OutlinedButton(onClick = { state.go(Route.Security) }) { Text("App lock") }
            }
        }
        state.platform.extraSettings?.invoke()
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
        Section("Work summary") {
            Toggle("Include challenges by default", s.exportIncludeFailures) { set("exportIncludeFailures", it) }
            Toggle("Include completed tasks by default", s.exportIncludeTasks) { set("exportIncludeTasks", it) }
            Toggle("Include recognition by default", s.exportIncludeRecognition) { set("exportIncludeRecognition", it) }
            Picker("Default period", listOf("month" to "This month", "quarter" to "This quarter", "year" to "This year", "review" to "Since my last review"), s.exportDefaultRange, { set("exportDefaultRange", it) })
            Toggle("Claude add-on: show Copy for Claude", s.claudeAddon) { set("claudeAddon", it) }
            Muted("Copy for Claude puts your entries and a ready-made prompt on the clipboard to paste into a Claude chat. Nothing is sent anywhere by the app.")
        }
        state.platform.updates?.let { updates ->
            Section("Updates") {
                var status by remember { mutableStateOf(state.updateAvailable?.let { "A new version is available ($it)." } ?: "") }
                var busy by remember { mutableStateOf(false) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Toggle("Check for updates when the app opens", store.local.autoUpdate) { on -> store.updateLocal { it.copy(autoUpdate = on) } }
                if (status.isNotEmpty()) Text(status)
                RowLine {
                    androidx.compose.material3.OutlinedButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            status = runCatching { updates.check() }.fold({ it?.also { v -> state.updateAvailable = v }?.let { v -> "A new version is available ($v)." } ?: "You have the newest version." }, { "Couldn't check: ${it.message}" })
                            busy = false
                        }
                    }) { Text("Check now") }
                    if (state.updateAvailable != null) androidx.compose.material3.Button(enabled = !busy, onClick = {
                        busy = true; status = "Downloading…"
                        scope.launch {
                            status = runCatching { updates.install() }.getOrElse { it.message ?: "Update failed." }
                            busy = false
                        }
                    }) { Text("Install update") }
                }
                Muted("Updates come from this app's GitHub releases, and a download is installed only if its checksum matches. On Android, the phone also checks it's signed with the same key and asks you to confirm.")
            }
        }
        Section("About") {
            Text("Work Dashboard ${state.version} on ${state.platform.name}")
            Muted("Built on Leash for pairing and sync.")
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
