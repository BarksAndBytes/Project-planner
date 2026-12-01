package io.github.barksandbytes.workdashboard.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.barksandbytes.workdashboard.data.Store

sealed interface Route {
    data object Dashboard : Route
    data object Projects : Route
    data object NewProject : Route
    data class Project(val id: String, val tab: String = "overview") : Route
    data class EditProject(val id: String) : Route
    data object Notes : Route
    data object Settings : Route
}

/** What the Quick log sheet is editing: a new entry (optionally for a project) or an existing one. */
data class EntryTarget(val projectId: String?, val entryId: String? = null, val type: String? = null)

/** Things only the platform can do (Android or Windows). */
interface Platform {
    val name: String
    /** Speech to text; null when the device has none. */
    val voice: (suspend () -> String?)?
}

class AppState(val store: Store, val platform: Platform, val version: String) {
    private val stack = mutableStateListOf<Route>(Route.Dashboard)
    val route: Route get() = stack.last()
    var entry by mutableStateOf<EntryTarget?>(null)
    var message by mutableStateOf<String?>(null)

    fun go(r: Route) {
        if (r == Route.Dashboard || r == Route.Projects || r == Route.Settings) {
            stack.clear()
            if (r != Route.Dashboard) stack.add(Route.Dashboard)
        }
        stack.add(r)
    }

    fun replace(r: Route) {
        stack.removeAt(stack.lastIndex)
        stack.add(r)
    }

    /** The phone's Back button: closes the open sheet first, then goes back a screen. */
    fun back(): Boolean {
        if (entry != null) { entry = null; return true }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); return true }
        return false
    }
}
