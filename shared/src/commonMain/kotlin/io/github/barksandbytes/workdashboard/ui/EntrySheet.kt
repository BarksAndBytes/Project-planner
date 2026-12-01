package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.barksandbytes.workdashboard.data.Coll
import io.github.barksandbytes.workdashboard.data.ValidationError
import io.github.barksandbytes.workdashboard.model.IMPACTS
import io.github.barksandbytes.workdashboard.model.LOG_TYPES
import io.github.barksandbytes.workdashboard.model.LOG_TYPE_LABELS
import io.github.barksandbytes.workdashboard.model.Limits
import io.github.barksandbytes.workdashboard.model.detectType
import io.github.barksandbytes.workdashboard.model.fmt
import io.github.barksandbytes.workdashboard.model.todayIso
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Quick log: a new entry or an edit. The project is optional (a general note). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntrySheet(state: AppState, target: EntryTarget) {
    val store = state.store
    val existing = remember(target) { target.entryId?.let { store.logEntry(it) } }
    val projects = remember(target) { store.projects().filter { !it.archived || it.id == existing?.projectId }.sortedBy { it.name.lowercase() } }
    var projectId by remember(target) { mutableStateOf(existing?.projectId ?: target.projectId ?: "") }
    var type by remember(target) { mutableStateOf(existing?.type ?: target.type ?: "success") }
    var text by remember(target) { mutableStateOf(existing?.text ?: "") }
    var date by remember(target) { mutableStateOf(existing?.date ?: todayIso()) }
    var starred by remember(target) { mutableStateOf(existing?.starred ?: false) }
    var impact by remember(target) { mutableStateOf(existing?.impact?.toSet() ?: emptySet()) }
    var amount by remember(target) { mutableStateOf(existing?.impactValue?.let(::fmt) ?: "") }
    var unit by remember(target) { mutableStateOf(existing?.impactUnit ?: "") }
    var lesson by remember(target) { mutableStateOf(existing?.lesson ?: "") }
    var from by remember(target) { mutableStateOf(existing?.from ?: "") }
    var resolved by remember(target) { mutableStateOf(existing?.resolved ?: false) }
    var source by remember(target) { mutableStateOf(existing?.source ?: "typed") }
    var errors by remember(target) { mutableStateOf<List<String>>(emptyList()) }
    var voiceMsg by remember(target) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(target) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun applyKeyword() {
        val d = detectType(text)
        if (d.type != null && existing == null) { type = d.type; text = d.text }
    }

    Dialog(onDismissRequest = { state.entry = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Text(if (existing != null) "Edit entry" else "Quick log", style = MaterialTheme.typography.titleLarge)
                for (e in errors) Text(e, color = MaterialTheme.colorScheme.error)
                RowLine {
                    Picker("Project", listOf("" to "No project (general note)") + projects.map { it.id to it.name }, projectId, { projectId = it }, Modifier.weight(1f))
                    Picker("Type", LOG_TYPES.map { it to LOG_TYPE_LABELS.getValue(it) }, type, { type = it }, Modifier.weight(1f))
                }
                OutlinedTextField(
                    text, { if (it.length <= Limits.LOG_TEXT) text = it },
                    label = { Text("What happened?") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                )
                val voice = state.platform.voice
                RowLine {
                    if (voice != null) OutlinedButton(onClick = {
                        scope.launch {
                            val spoken = runCatching { voice() }.getOrElse { voiceMsg = "Voice input problem: ${it.message}"; null } ?: return@launch
                            source = "voice"
                            val d = detectType(spoken)
                            if (d.type != null) type = d.type
                            text = if (text.isBlank()) d.text else "${text.trim()} ${d.text}"
                        }
                    }) { Text("🎤 Speak") }
                    TextButton(onClick = { applyKeyword() }) { Text("Read keyword") }
                }
                Muted(voiceMsg ?: "Start with \"Win\", \"Problem\", \"Blocked\", \"Decision\" or \"Note\" to set the type.")
                RowLine {
                    OutlinedTextField(date, { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.weight(1f))
                    Checkbox(starred, { starred = it }); Text("Highlight for reviews")
                }
                when (type) {
                    "success" -> {
                        Muted("What did this improve?")
                        FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                            for (i in IMPACTS) FilterChip(selected = i in impact, onClick = { impact = if (i in impact) impact - i else impact + i }, label = { Text(i) })
                        }
                        RowLine {
                            OutlinedTextField(amount, { amount = it }, label = { Text("Amount (optional)") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(unit, { unit = it }, label = { Text("Unit (h/week, \$/yr…)") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                    "failure" -> OutlinedTextField(lesson, { lesson = it }, label = { Text("Lesson learned (optional)") }, modifier = Modifier.fillMaxWidth())
                    "recognition" -> OutlinedTextField(from, { from = it }, label = { Text("From (who said it)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    "blocker" -> RowLine { Checkbox(resolved, { resolved = it }); Text("Resolved") }
                }
                RowLine {
                    if (existing != null) TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { state.entry = null }) { Text("Cancel") }
                    Button(onClick = {
                        applyKeyword()
                        val input = buildJsonObject {
                            put("projectId", if (projectId.isEmpty()) JsonNull else JsonPrimitive(projectId))
                            put("type", JsonPrimitive(type)); put("text", JsonPrimitive(text)); put("date", JsonPrimitive(date))
                            put("starred", JsonPrimitive(starred)); put("source", JsonPrimitive(source))
                            put("impact", JsonArray(impact.map { JsonPrimitive(it) })); put("impactValue", JsonPrimitive(amount)); put("impactUnit", JsonPrimitive(unit))
                            put("lesson", JsonPrimitive(lesson)); put("from", JsonPrimitive(from)); put("resolved", JsonPrimitive(resolved))
                        }
                        try {
                            if (existing != null) store.update(Coll.LOG, existing.id, input) else store.create(Coll.LOG, input)
                            state.entry = null
                        } catch (e: ValidationError) { errors = e.errors }
                    }) { Text("Save") }
                }
                if (confirmDelete) RowLine {
                    Text("Delete this entry?", Modifier.weight(1f))
                    TextButton(onClick = { confirmDelete = false }) { Text("Keep") }
                    TextButton(onClick = { store.remove(Coll.LOG, existing!!.id); state.entry = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}
