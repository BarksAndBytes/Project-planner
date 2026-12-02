package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.model.PRIORITIES
import io.github.barksandbytes.workdashboard.model.PROJECT_TYPES
import io.github.barksandbytes.workdashboard.model.STATUSES

@Composable
fun ProjectsScreen(state: AppState, version: Long) {
    var query by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("") }
    var archived by rememberSaveable { mutableStateOf(false) }
    val all = remember(version) { state.store.projects() }
    val q = query.lowercase()
    val shown = all.filter {
        it.archived == archived && (status.isEmpty() || it.status == status) && (type.isEmpty() || it.type == type) &&
            (q.isEmpty() || it.name.lowercase().contains(q) || it.tags.any { t -> t.lowercase().contains(q) } || it.customer.lowercase().contains(q))
    }.sortedWith(compareBy({ PRIORITIES.indexOf(it.priority) }, { it.name.lowercase() }))
    LazyColumn {
        item {
            Section {
                OutlinedTextField(query, { query = it }, label = { Text("Search name, tag or customer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                RowLine {
                    Picker("Status", listOf("" to "All statuses") + STATUSES.map { it to it }, status, { status = it }, Modifier.weight(1f))
                    Picker("Type", listOf("" to "All types") + PROJECT_TYPES.map { (k, v) -> k to v.label }, type, { type = it }, Modifier.weight(1f))
                }
                RowLine {
                    Checkbox(archived, { archived = it }); Text("Show archived", Modifier.weight(1f))
                    Button(onClick = { state.go(Route.NewProject) }) { Text("New project") }
                }
                RowLine {
                    androidx.compose.material3.OutlinedButton(onClick = { state.go(Route.Export()) }) { Text("Work summary") }
                    androidx.compose.material3.OutlinedButton(onClick = { state.go(Route.Search) }) { Text("Search all") }
                }
                val general = remember(version) { state.store.log().count { it.projectId == null } }
                if (general > 0) Text("General notes ($general)", Modifier.clickable { state.go(Route.Notes) }.padding(vertical = 4.dp))
            }
        }
        if (shown.isEmpty()) item { Section { Empty(if (all.isEmpty()) "No projects yet. Tap New project to add one." else "No projects match.") } }
        items(shown, key = { it.id }) { p ->
            Section(modifier = Modifier.clickable { state.go(Route.Project(p.id)) }) {
                Column {
                    Text(p.name, fontWeight = FontWeight.SemiBold)
                    Muted(listOfNotNull(p.typeInfo.label, p.stageName, p.status, if (p.priority != "Normal") "${p.priority} priority" else null, p.dueDate?.let { "due ${formatDate(it)}" }).joinToString(" · "))
                    if (p.tags.isNotEmpty()) Muted(p.tags.joinToString("  ") { "#$it" })
                }
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}
