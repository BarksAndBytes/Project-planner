package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.data.ReminderKind
import io.github.barksandbytes.workdashboard.data.dashboardReminders
import io.github.barksandbytes.workdashboard.data.dashboardStats
import io.github.barksandbytes.workdashboard.model.todayIso

@Composable
fun DashboardScreen(state: AppState, version: Long) {
    val s = remember(version) { dashboardStats(state.store) }
    val reminders = remember(version) { dashboardReminders(state.store) }
    val today = todayIso()
    val t = LocalTokens.current
    LazyColumn {
        state.updateAvailable?.let { u ->
            item {
                Section {
                    Text("A new version is available ($u).")
                    Button(onClick = { state.go(Route.Settings) }) { Text("See updates") }
                }
            }
        }
        items(reminders.size) { i ->
            val r = reminders[i]
            Section {
                Text(r.text)
                Button(onClick = {
                    if (r.kind == ReminderKind.NUDGE) state.entry = EntryTarget(null, type = "success") else state.go(Route.Settings)
                }) { Text(r.action) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Kpi(s.active, "Active", false, Modifier.weight(1f))
                Kpi(s.onHold, "On hold", false, Modifier.weight(1f))
                Kpi(s.dueThisWeek, "Due this week", false, Modifier.weight(1f))
                Kpi(s.overdue, "Overdue", true, Modifier.weight(1f))
            }
        }
        if (s.projectUpdates.isNotEmpty()) item {
            Section("Latest update by project") {
                for (u in s.projectUpdates.take(12)) {
                    Column(Modifier.fillMaxWidth().clickable { state.go(if (u.projectId == null) Route.Notes else Route.Project(u.projectId, "log")) }.padding(vertical = 4.dp)) {
                        RowLine {
                            Text(u.project, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (u.status != "Active") Muted(u.status)
                            u.entry?.let { Muted(formatDate(it.date)) }
                        }
                        val e = u.entry
                        if (e != null) RowLine { TypeTag(e.type); Text(e.text, maxLines = 2) } else Muted("No updates yet")
                    }
                }
            }
        }
        item {
            Section("Due soon") {
                if (s.dueSoon.isEmpty()) Empty("Nothing due in the next two weeks.")
                for (d in s.dueSoon) {
                    RowLine(Modifier.clickable { state.go(Route.Project(d.projectId, if (d.isTask) "tasks" else "overview")) }) {
                        Text(d.title, modifier = Modifier.weight(1f))
                        if (d.isTask) Muted(d.project)
                        Text(formatDate(d.dueDate), color = if (d.dueDate < today) Color(t.fail) else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Section("Recent wins") {
                if (s.recentWins.isEmpty()) Empty("Log a success and it shows up here.")
                for (w in s.recentWins) EntryLine(state, w.entry.text, w.project, w.entry.projectId)
            }
        }
        item {
            Section("Open blockers") {
                if (s.openBlockers.isEmpty()) Empty("No open blockers.")
                for (b in s.openBlockers) EntryLine(state, b.entry.text, b.project, b.entry.projectId)
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun EntryLine(state: AppState, text: String, project: String, projectId: String?) {
    Column(Modifier.fillMaxWidth().clickable { state.go(if (projectId == null) Route.Notes else Route.Project(projectId, "log")) }.padding(vertical = 2.dp)) {
        Text(text, maxLines = 2)
        Muted(project)
    }
}

@Composable
private fun Kpi(n: Int, label: String, warn: Boolean, modifier: Modifier) {
    val t = LocalTokens.current
    Card(modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(n.toString(), style = MaterialTheme.typography.headlineMedium, color = if (warn && n > 0) Color(t.fail) else MaterialTheme.colorScheme.onSurface)
            Muted(label)
        }
    }
}
