package io.github.barksandbytes.workdashboard.data

import io.github.barksandbytes.workdashboard.model.LogEntry
import io.github.barksandbytes.workdashboard.model.todayIso
import kotlinx.datetime.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

// Dashboard figures (spec 3.4).

fun addDays(iso: String, n: Int): String = LocalDate.parse(iso).plus(DatePeriod(days = n)).toString()

data class DueItem(val isTask: Boolean, val id: String, val projectId: String, val title: String, val project: String, val dueDate: String)
data class ProjectUpdate(val projectId: String?, val project: String, val status: String, val entry: LogEntry?)
data class NamedEntry(val entry: LogEntry, val project: String)

data class DashboardStats(
    val projectUpdates: List<ProjectUpdate>,
    val active: Int,
    val onHold: Int,
    val dueThisWeek: Int,
    val overdue: Int,
    val dueSoon: List<DueItem>,
    val recentWins: List<NamedEntry>,
    val openBlockers: List<NamedEntry>,
)

fun dashboardStats(store: Store, today: String = todayIso()): DashboardStats {
    val live = store.projects().filter { !it.archived }
    val weekEnd = addDays(today, 7)
    val open = live.filter { it.status != "Done" }
    val names = store.projects().associate { it.id to it.name }
    fun projectName(id: String?) = if (id == null) "General" else names[id] ?: ""
    val openIds = open.map { it.id }.toSet()

    val dueItems = open.filter { it.dueDate != null }.map { DueItem(false, it.id, it.id, it.name, it.name, it.dueDate!!) } +
        store.tasks().filter { !it.done && it.dueDate != null && it.projectId in openIds }
            .map { DueItem(true, it.id, it.projectId, it.title, projectName(it.projectId), it.dueDate!!) }

    // Most recent log entry for each project that isn't archived (and for general notes), newest first.
    val entries = store.log()
    val latest = HashMap<String?, LogEntry>()
    for (e in entries) {
        val cur = latest[e.projectId]
        if (cur == null || e.date > cur.date || (e.date == cur.date && e.createdAt > cur.createdAt)) latest[e.projectId] = e
    }
    val updates = live.map { ProjectUpdate(it.id, it.name, it.status, latest[it.id]) } +
        listOfNotNull(latest[null]?.let { ProjectUpdate(null, "General notes", "Active", it) })
    val sortedUpdates = updates.sortedWith { a, b ->
        val ea = a.entry
        val eb = b.entry
        when {
            ea == null && eb == null -> a.project.compareTo(b.project)
            ea == null -> 1
            eb == null -> -1
            else -> compareValuesBy(eb, ea, { it.date }, { it.createdAt })
        }
    }
    val newestFirst = compareByDescending<LogEntry> { it.date }.thenByDescending { it.createdAt }
    return DashboardStats(
        projectUpdates = sortedUpdates,
        active = live.count { it.status == "Active" },
        onHold = live.count { it.status == "On hold" },
        dueThisWeek = open.count { val d = it.dueDate; d != null && d >= today && d <= weekEnd },
        overdue = open.count { val d = it.dueDate; d != null && d < today },
        dueSoon = dueItems.filter { it.dueDate <= addDays(today, 14) }.sortedBy { it.dueDate }.take(8),
        recentWins = entries.filter { it.type == "success" }.sortedWith(newestFirst).take(5).map { NamedEntry(it, projectName(it.projectId)) },
        openBlockers = entries.filter { it.type == "blocker" && !it.resolved }.sortedWith(newestFirst).map { NamedEntry(it, projectName(it.projectId)) },
    )
}

enum class ReminderKind { BACKUP, NUDGE }
data class Reminder(val kind: ReminderKind, val text: String, val action: String)

fun dashboardReminders(store: Store, today: String = todayIso(), now: Instant = Clock.System.now()): List<Reminder> {
    val out = ArrayList<Reminder>()
    val last = store.local.lastBackup?.let { runCatching { Instant.parse(it) }.getOrNull() }
    if (store.projects().isNotEmpty() && (last == null || now - last > kotlin.time.Duration.parse("7d"))) {
        out += Reminder(ReminderKind.BACKUP, if (last != null) "It's been over a week since your last backup." else "You haven't saved a backup yet.", "Save a backup")
    }
    val day = LocalDate.parse(today)
    if (store.settings().weeklyNudge && (day.dayOfWeek == DayOfWeek.FRIDAY || day.dayOfWeek == DayOfWeek.SATURDAY)) {
        val monday = day.minus(DatePeriod(days = day.dayOfWeek.ordinal)).toString()
        val wins = store.log().count { it.type == "success" && it.date >= monday && it.date <= today }
        out += Reminder(
            ReminderKind.NUDGE,
            if (wins > 0) "$wins win${if (wins == 1) "" else "s"} logged this week. Anything else go well?" else "Anything go well this week? Log it while it's fresh.",
            "Log a win",
        )
    }
    return out
}
