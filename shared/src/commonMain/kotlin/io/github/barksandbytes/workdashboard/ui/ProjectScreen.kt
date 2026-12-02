package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.data.Coll
import io.github.barksandbytes.workdashboard.data.ValidationError
import io.github.barksandbytes.workdashboard.model.FieldKind
import io.github.barksandbytes.workdashboard.model.LOG_TYPES
import io.github.barksandbytes.workdashboard.model.LOG_TYPE_LABELS
import io.github.barksandbytes.workdashboard.model.Project
import io.github.barksandbytes.workdashboard.model.describeChange
import io.github.barksandbytes.workdashboard.model.fmt
import io.github.barksandbytes.workdashboard.model.todayIso
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectScreen(state: AppState, route: Route.Project, version: Long) {
    val p = remember(version) { state.store.project(route.id) }
    if (p == null) {
        Section { Empty("That project no longer exists.") }
        return
    }
    val tabs = listOf("overview" to "Overview", "tasks" to "Tasks", "log" to "Log")
    Column {
        PrimaryTabRow(selectedTabIndex = tabs.indexOfFirst { it.first == route.tab }.coerceAtLeast(0)) {
            for ((k, label) in tabs) Tab(selected = route.tab == k, onClick = { state.replace(route.copy(tab = k)) }, text = { Text(label) })
        }
        when (route.tab) {
            "tasks" -> TasksPanel(state, p, version)
            "log" -> LogPanel(state, p.id, version)
            else -> OverviewPanel(state, p, version)
        }
    }
}

@Composable
private fun OverviewPanel(state: AppState, p: Project, version: Long) {
    var confirmDelete by remember { mutableStateOf(false) }
    val store = state.store
    LazyColumn {
        item {
            Section {
                Muted(listOf(p.typeInfo.label, p.status, "${p.priority} priority").joinToString(" · ") + if (p.archived) " · Archived" else "")
                if (p.description.isNotEmpty()) Text(p.description)
                RowLine {
                    OutlinedButton(onClick = { state.go(Route.EditProject(p.id)) }) { Text("Edit") }
                    OutlinedButton(onClick = { state.go(Route.Export(p.id)) }) { Text("Summary") }
                    OutlinedButton(onClick = { store.update(Coll.PROJECTS, p.id, buildJsonObject { put("archived", !p.archived) }) }) { Text(if (p.archived) "Unarchive" else "Archive") }
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (p.stages.isNotEmpty()) item {
            Section("Stage") {
                p.stages.forEachIndexed { i, s ->
                    Text((if (i < p.stage) "✓ " else if (i == p.stage) "● " else "○ ") + s, fontWeight = if (i == p.stage) FontWeight.SemiBold else FontWeight.Normal)
                }
                RowLine {
                    OutlinedButton(onClick = { store.advanceStage(p.id, -1) }, enabled = p.stage > 0) { Text("Back a stage") }
                    Button(onClick = { store.advanceStage(p.id, 1) }, enabled = p.stage < p.stages.lastIndex) { Text("Next stage") }
                }
            }
        }
        val fields = p.typeInfo.fields
        if (fields.isNotEmpty()) item {
            Section("Details") {
                val values = remember(version) { store.rec(Coll.PROJECTS, p.id)?.fields }
                for (f in fields) {
                    val v = values?.get(f.key)
                    val text = when (f.kind) {
                        FieldKind.LIST -> (v as? kotlinx.serialization.json.JsonArray)?.joinToString(", ") { it.jsonPrimitive.content } ?: ""
                        FieldKind.NUMBER -> v?.jsonPrimitive?.content?.toDoubleOrNull()?.let(::fmt) ?: ""
                        FieldKind.DATE -> formatDate(v?.jsonPrimitive?.content?.takeIf { it != "null" })
                        else -> v?.jsonPrimitive?.content ?: ""
                    }
                    if (text.isNotEmpty()) RowLine { Muted(f.label); Text(text) }
                }
            }
        }
        if (p.type == "ci") item { MeasurementsCard(state, p, version) }
        item { Spacer(Modifier.height(80.dp)) }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${p.name}\"?") },
            text = { Text("Its tasks and log entries go too. This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; store.remove(Coll.PROJECTS, p.id); state.back() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MeasurementsCard(state: AppState, p: Project, version: Long) {
    val store = state.store
    val ms = remember(version) { store.measurements().filter { it.projectId == p.id }.sortedByDescending { it.date } }
    var value by remember { mutableStateOf("") }
    Section("Measurements") {
        val latest = ms.firstOrNull()
        val change = describeChange(p.metric, p.unit, p.baseline, p.target, latest?.value)
        if (change.isNotEmpty()) Text(change, fontWeight = FontWeight.SemiBold)
        for (m in ms.take(10)) RowLine { Text(fmt(m.value) + if (p.unit.isNotEmpty()) " ${p.unit}" else "", Modifier.weight(1f)); Muted(formatDate(m.date)) }
        RowLine {
            OutlinedTextField(value, { value = it }, label = { Text("New measurement") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = {
                try {
                    store.create(Coll.MEASUREMENTS, buildJsonObject { put("projectId", p.id); put("value", value); put("date", todayIso()) })
                    value = ""
                } catch (e: ValidationError) { state.message = e.message }
            }) { Text("Add") }
        }
    }
}

@Composable
private fun TasksPanel(state: AppState, p: Project, version: Long) {
    val store = state.store
    val tasks = remember(version) { store.tasks().filter { it.projectId == p.id }.sortedWith(compareBy({ it.done }, { it.dueDate ?: "9999" }, { it.createdAt })) }
    var title by remember { mutableStateOf("") }
    val t = LocalTokens.current
    LazyColumn {
        item {
            Section {
                RowLine {
                    OutlinedTextField(title, { title = it }, label = { Text("New task") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        try {
                            store.create(Coll.TASKS, buildJsonObject { put("projectId", p.id); put("title", title) })
                            title = ""
                        } catch (e: ValidationError) { state.message = e.message }
                    }) { Text("Add") }
                }
                if (tasks.isEmpty()) Empty("No tasks yet.")
            }
        }
        items(tasks, key = { it.id }) { task ->
            Section {
                RowLine {
                    Checkbox(task.done, { store.setTaskDone(task.id, it) })
                    Column(Modifier.weight(1f)) {
                        Text(task.title, color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        task.dueDate?.let { Text("Due ${formatDate(it)}", style = MaterialTheme.typography.bodySmall, color = if (!task.done && it < todayIso()) Color(t.fail) else MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    TextButton(onClick = { store.remove(Coll.TASKS, task.id) }) { Text("✕") }
                }
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

/** The log of one project, or (projectId = null) the general notes that belong to no project. */
@Composable
fun LogPanel(state: AppState, projectId: String?, version: Long) {
    var filter by remember { mutableStateOf("") }
    val entries = remember(version, filter) {
        state.store.log().filter { it.projectId == projectId && (filter.isEmpty() || it.type == filter) }
            .sortedWith(compareByDescending<io.github.barksandbytes.workdashboard.model.LogEntry> { it.date }.thenByDescending { it.createdAt })
    }
    LazyColumn {
        item {
            Section {
                RowLine {
                    Picker("Show", listOf("" to "All types") + LOG_TYPES.map { it to LOG_TYPE_LABELS.getValue(it) }, filter, { filter = it }, Modifier.weight(1f))
                    Button(onClick = { state.entry = EntryTarget(projectId) }) { Text("Add entry") }
                }
                if (projectId == null) Muted("Quick logs that aren't about one project. Edit a note to move it to a project.")
                if (entries.isEmpty()) Empty("No entries yet.")
            }
        }
        items(entries, key = { it.id }) { e ->
            Section {
                RowLine {
                    TypeTag(e.type)
                    Muted(formatDate(e.date), Modifier.weight(1f))
                    if (e.starred) Text("★")
                    if (e.type == "blocker" && e.resolved) Muted("Resolved")
                    TextButton(onClick = { state.entry = EntryTarget(projectId, e.id) }) { Text("Edit") }
                }
                Text(e.text)
                if (e.lesson.isNotEmpty()) Text("Lesson: ${e.lesson}", style = MaterialTheme.typography.bodySmall)
                if (e.from.isNotEmpty()) Muted("From ${e.from}")
                if (e.impact.isNotEmpty() || e.impactValue != null) {
                    Muted((e.impact + listOfNotNull(e.impactValue?.let { "${fmt(it)} ${e.impactUnit}".trim() })).joinToString(" · "))
                }
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
fun NotesScreen(state: AppState, version: Long) = LogPanel(state, null, version)
