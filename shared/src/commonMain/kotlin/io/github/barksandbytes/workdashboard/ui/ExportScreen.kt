package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.export.Line
import io.github.barksandbytes.workdashboard.export.SummaryOptions
import io.github.barksandbytes.workdashboard.export.buildSummary
import io.github.barksandbytes.workdashboard.export.claudePrompt
import io.github.barksandbytes.workdashboard.export.entriesToCsv
import io.github.barksandbytes.workdashboard.export.fmtDate
import io.github.barksandbytes.workdashboard.export.periodRange
import io.github.barksandbytes.workdashboard.export.summaryToDocx
import io.github.barksandbytes.workdashboard.export.summaryToText
import io.github.barksandbytes.workdashboard.model.PROJECT_TYPES
import io.github.barksandbytes.workdashboard.model.validDate
import kotlinx.coroutines.launch

/** Work summary (spec 8): preview, wording you can undo, and Word / text / CSV / Copy for Claude. */
@Composable
fun ExportScreen(state: AppState, projectId: String?, version: Long) {
    val store = state.store
    val settings = remember(version) { store.settings() }
    var range by remember { mutableStateOf(settings.exportDefaultRange) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf(if (projectId != null) "project:$projectId" else "all") }
    var challenges by remember { mutableStateOf(settings.exportIncludeFailures) }
    var tasks by remember { mutableStateOf(settings.exportIncludeTasks) }
    var recognition by remember { mutableStateOf(settings.exportIncludeRecognition) }
    var keep by remember { mutableStateOf(setOf<String>()) }
    var msg by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val co = rememberCoroutineScope()

    val period = if (range == "custom" && validDate(from) && validDate(to)) periodRange("custom", from = from, to = to)
    else periodRange(if (range == "custom") "month" else range, lastReviewDate = settings.lastReviewDate)
    val projectIds = scope.removePrefix("project:").takeIf { scope.startsWith("project:") }?.let { listOf(it) }
    val type = scope.removePrefix("type:").takeIf { scope.startsWith("type:") }
    val summary = remember(version, period, scope, challenges, tasks, recognition, keep) {
        buildSummary(store, SummaryOptions(period, projectIds, type, challenges, tasks, recognition, keep, settings.ownerName))
    }
    val projects = remember(version) { store.projects().filter { !it.archived }.sortedBy { it.name.lowercase() } }
    val fileBase = "work-summary-${period.from}-to-${period.to}"

    Column(Modifier.verticalScroll(rememberScrollState())) {
        msg?.let { Section { Text(it) } }
        Section {
            RowLine {
                Picker("Period", listOf("month" to "This month", "quarter" to "This quarter", "year" to "This year", "review" to "Since my last review", "custom" to "Dates…"), range, { range = it }, Modifier.weight(1f))
                Picker("Covering", listOf("all" to "All projects") + PROJECT_TYPES.map { (k, t) -> "type:$k" to t.label } + projects.map { "project:${it.id}" to it.name }, scope, { scope = it; keep = emptySet() }, Modifier.weight(1f))
            }
            if (range == "custom") RowLine {
                OutlinedTextField(from, { from = it }, label = { Text("From (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(to, { to = it }, label = { Text("To") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            RowLine { Checkbox(challenges, { challenges = it }); Text("Include challenges (failure points)") }
            RowLine { Checkbox(tasks, { tasks = it }); Text("Include completed tasks") }
            RowLine { Checkbox(recognition, { recognition = it }); Text("Include recognition") }
        }
        Section {
            RowLine {
                Button(onClick = {
                    co.launch { msg = runCatching { state.platform.files.save("$fileBase.docx", summaryToDocx(summary, kotlinx.datetime.Clock.System.now().toString().substring(0, 19) + "Z"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document") }.getOrElse { it.message } }
                }) { Text("Word (.docx)") }
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(summaryToText(summary))); msg = "Copied as text." }) { Text("Copy text") }
            }
            RowLine {
                OutlinedButton(onClick = {
                    co.launch { msg = runCatching { state.platform.files.save("$fileBase.csv", entriesToCsv(store, period, projectIds).encodeToByteArray(), "text/csv") }.getOrElse { it.message } }
                }) { Text("Log entries (CSV)") }
                if (settings.claudeAddon) OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(claudePrompt(store, period, projectIds, type, challenges)))
                    msg = "Copied for Claude: paste it into a Claude chat."
                }) { Text("Copy for Claude") }
            }
        }
        if (summary.empty) Section { Empty("Nothing logged in ${period.label}. Try a longer period.") }
        else SummaryPreview(summary, keep) { id -> keep = if (id in keep) keep - id else keep + id }
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun SummaryPreview(s: io.github.barksandbytes.workdashboard.export.Summary, keep: Set<String>, toggle: (String) -> Unit) {
    val reworded = s.changes.map { it.id }.toSet()
    val item: @Composable (Line) -> Unit = { x -> PreviewLine(x, s.single == null, x.id in reworded, x.id in keep, toggle) }
    Section {
        Text(s.title, style = MaterialTheme.typography.titleLarge)
        Muted("Prepared ${fmtDate(s.prepared)}${s.single?.let { " · ${it.type}: ${it.name}" } ?: ""}")
        if (s.highlights.isNotEmpty()) { Text("Highlights", fontWeight = FontWeight.SemiBold); s.highlights.forEach { item(it) } }
        if (s.totals.isNotEmpty()) { Text("By the numbers", fontWeight = FontWeight.SemiBold); Text(s.totals.joinToString(" · ")) }
        if (s.results.isNotEmpty() || s.otherResults.isNotEmpty()) {
            Text("Results by impact", fontWeight = FontWeight.SemiBold)
            for (g in s.results) { Text(g.impact, fontStyle = FontStyle.Italic); g.items.forEach { item(it) } }
            if (s.otherResults.isNotEmpty()) { Text("Other results", fontStyle = FontStyle.Italic); s.otherResults.forEach { item(it) } }
        }
        if (s.delivered.isNotEmpty()) {
            Text(s.projectsHeading, fontWeight = FontWeight.SemiBold)
            for (d in s.delivered) Text("• ${d.type} · ${d.name} · ${d.stage}${if (d.metric.isNotEmpty()) " · ${d.metric}" else ""}")
        }
        if (s.capability.isNotEmpty()) { Text("Capability built", fontWeight = FontWeight.SemiBold); s.capability.forEach { item(it) } }
        if (s.recognition.isNotEmpty()) {
            Text("Recognition", fontWeight = FontWeight.SemiBold)
            for (r in s.recognition) Text("“${r.quote}”" + listOf(r.from, fmtDate(r.date)).filter { it.isNotEmpty() }.joinToString(", ", " (", ")"), fontStyle = FontStyle.Italic)
        }
        if (s.tasks.isNotEmpty()) { Text("Tasks completed", fontWeight = FontWeight.SemiBold); s.tasks.forEach { Text("• ${it.text}") } }
        if (s.challenges.isNotEmpty()) {
            Text("Challenges handled", fontWeight = FontWeight.SemiBold)
            for (c in s.challenges) Text("• Challenge: ${c.challenge}${if (c.lesson.isNotEmpty()) "  Lesson: ${c.lesson}" else ""}")
        }
        if (s.nextPriorities.isNotEmpty()) {
            Text("Next priorities", fontWeight = FontWeight.SemiBold)
            for (n in s.nextPriorities) Text("• ${n.text}${if (s.single == null) " (${n.project})" else ""}${n.due?.let { ", due ${fmtDate(it)}" } ?: ""}")
        }
    }
}

@Composable
private fun PreviewLine(x: Line, showProject: Boolean, reworded: Boolean, kept: Boolean, toggle: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text("• ${x.text}" + if (x.project.isNotEmpty() && showProject) "  (${x.project})" else "")
        if (reworded) TextButton(onClick = { toggle(x.id) }) { Text("Wording changed · undo") }
        else if (kept) TextButton(onClick = { toggle(x.id) }) { Text("Improve wording") }
    }
}

@Composable
fun SearchScreen(state: AppState, version: Long) {
    var q by remember { mutableStateOf("") }
    val r = remember(version, q) { io.github.barksandbytes.workdashboard.export.searchItems(state.store, q) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Section {
            OutlinedTextField(q, { q = it }, label = { Text("Search projects, tasks and log entries") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (q.trim().length in 1..1) Muted("Type at least 2 characters.")
        }
        if (r.projects.isNotEmpty()) Section("Projects") {
            for (p in r.projects) Text(p.name, Modifier.fillMaxWidth().clickable { state.go(Route.Project(p.id)) }.padding(vertical = 4.dp))
        }
        if (r.tasks.isNotEmpty()) Section("Tasks") {
            for ((t, project) in r.tasks) Column(Modifier.fillMaxWidth().clickable { state.go(Route.Project(t.projectId, "tasks")) }.padding(vertical = 4.dp)) {
                Text(t.title); Muted(project + if (t.done) " · done" else "")
            }
        }
        if (r.log.isNotEmpty()) Section("Log entries") {
            for ((e, project) in r.log.take(100)) Column(Modifier.fillMaxWidth().clickable { state.go(if (e.projectId == null) Route.Notes else Route.Project(e.projectId, "log")) }.padding(vertical = 4.dp)) {
                Text(e.text, maxLines = 3); Muted("$project · ${fmtDate(e.date)}")
            }
        }
        if (q.trim().length >= 2 && r.projects.isEmpty() && r.tasks.isEmpty() && r.log.isEmpty()) Section { Empty("Nothing found.") }
    }
}
