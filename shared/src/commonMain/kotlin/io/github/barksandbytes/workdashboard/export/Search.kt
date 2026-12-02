package io.github.barksandbytes.workdashboard.export

import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.model.LogEntry
import io.github.barksandbytes.workdashboard.model.Project
import io.github.barksandbytes.workdashboard.model.Task

data class SearchResults(val projects: List<Project>, val tasks: List<Pair<Task, String>>, val log: List<Pair<LogEntry, String>>)

/** Finds projects (name, customer, part numbers, tags, description…), tasks and log entries. Needs 2+ characters. */
fun searchItems(store: Store, query: String): SearchResults {
    val q = query.trim().lowercase()
    if (q.length < 2) return SearchResults(emptyList(), emptyList(), emptyList())
    fun has(vararg s: String?) = s.any { it != null && it.lowercase().contains(q) }
    val projects = store.projects()
    val names = projects.associate { it.id to it.name }
    return SearchResults(
        projects.filter { p ->
            has(p.name, p.description, p.customer, p.orderNo, p.partOrFamily, p.system, p.vendor, p.location, p.metric) ||
                p.tags.any { has(it) } || p.partNumbers.any { has(it) }
        }.sortedBy { it.name.lowercase() },
        store.tasks().filter { has(it.title) }.map { it to (names[it.projectId] ?: "") },
        store.log().filter { has(it.text, it.lesson, it.from) }.sortedByDescending { it.date }.map { it to (it.projectId?.let { id -> names[id] } ?: "General note") },
    )
}
