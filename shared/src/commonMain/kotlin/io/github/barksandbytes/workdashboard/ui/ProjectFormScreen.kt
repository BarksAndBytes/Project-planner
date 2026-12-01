package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.data.Coll
import io.github.barksandbytes.workdashboard.data.ValidationError
import io.github.barksandbytes.workdashboard.model.FieldKind
import io.github.barksandbytes.workdashboard.model.PRIORITIES
import io.github.barksandbytes.workdashboard.model.PROJECT_TYPES
import io.github.barksandbytes.workdashboard.model.STATUSES
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** New project (id = null) or edit. Fields are edited as text and validated on Save. */
@Composable
fun ProjectFormScreen(state: AppState, id: String?) {
    val store = state.store
    val existing = remember(id) { id?.let { store.rec(Coll.PROJECTS, it) }?.fields }
    val values = remember(id) {
        mutableStateMapOf<String, String>().apply {
            existing?.forEach { (k, v) ->
                this[k] = when (v) {
                    is JsonArray -> v.joinToString(", ") { it.jsonPrimitive.content }
                    is JsonNull -> ""
                    is JsonPrimitive -> v.contentOrNull ?: ""
                    else -> ""
                }
            }
        }
    }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    fun v(k: String, default: String = "") = values[k] ?: default
    val type = v("type", "fto")
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Section {
            for (e in errors) Text(e, color = MaterialTheme.colorScheme.error)
            OutlinedTextField(v("name"), { values["name"] = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Picker("Type", PROJECT_TYPES.map { (k, t) -> k to t.label }, type, { values["type"] = it; values["stage"] = "0" })
            RowLine {
                Picker("Status", STATUSES.map { it to it }, v("status", "Active"), { values["status"] = it }, Modifier.weight(1f))
                Picker("Priority", PRIORITIES.map { it to it }, v("priority", "Normal"), { values["priority"] = it }, Modifier.weight(1f))
            }
            RowLine {
                OutlinedTextField(v("startDate"), { values["startDate"] = it }, label = { Text("Start (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(v("dueDate"), { values["dueDate"] = it }, label = { Text("Due (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            OutlinedTextField(v("tags"), { values["tags"] = it }, label = { Text("Tags (comma separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(v("description"), { values["description"] = it }, label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        }
        val fields = PROJECT_TYPES.getValue(type).fields
        if (fields.isNotEmpty()) Section(PROJECT_TYPES.getValue(type).label) {
            for (f in fields) {
                if (f.kind == FieldKind.OPTIONS) {
                    Picker(f.label, f.options.map { it to it }, v(f.key, f.options.first()), { values[f.key] = it })
                } else {
                    val hint = when (f.kind) { FieldKind.DATE -> " (YYYY-MM-DD)"; FieldKind.LIST -> " (comma separated)"; else -> "" }
                    OutlinedTextField(v(f.key), { values[f.key] = it }, label = { Text(f.label + hint) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        Section {
            RowLine {
                OutlinedButton(onClick = { state.back() }) { Text("Cancel") }
                Button(onClick = {
                    val input = buildJsonObject {
                        for ((k, value) in values) {
                            val listField = k == "tags" || PROJECT_TYPES.getValue(type).fields.any { it.key == k && it.kind == FieldKind.LIST }
                            when {
                                listField -> put(k, JsonArray(value.split(',').map { JsonPrimitive(it.trim()) }))
                                k == "stage" -> put(k, JsonPrimitive(value.toIntOrNull() ?: 0))
                                k == "archived" -> put(k, JsonPrimitive(value == "true"))
                                k == "sortOrder" -> put(k, JsonPrimitive(value.toDoubleOrNull() ?: 0.0))
                                else -> put(k, JsonPrimitive(value))
                            }
                        }
                        if ("type" !in values) put("type", JsonPrimitive(type))
                    }
                    try {
                        if (id == null) {
                            val r = store.create(Coll.PROJECTS, input)
                            state.replace(Route.Project(r.id))
                        } else {
                            store.update(Coll.PROJECTS, id, input)
                            state.back()
                        }
                    } catch (e: ValidationError) {
                        errors = e.errors
                    }
                }) { Text("Save") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
