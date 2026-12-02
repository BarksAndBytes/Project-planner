package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(state: AppState) {
    val version by state.store.version.collectAsState()
    val settings = remember(version) { state.store.settings() }
    WorkDashboardTheme(settings.palette, settings.mode) {
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(state.message) {
            state.message?.let { snackbar.showSnackbar(it); state.message = null }
        }
        if (state.locked) {
            LockScreen(state)
            return@WorkDashboardTheme
        }
        LaunchedEffect(Unit) {
            val u = state.platform.updates
            if (u != null && state.store.local.autoUpdate) runCatching { u.check() }.getOrNull()?.let { state.updateAvailable = it }
        }
        LaunchedEffect(state.kioskUnlocked) {
            if (state.kioskUnlocked) {
                kotlinx.coroutines.delay(5 * 60 * 1000L)
                state.kioskUnlocked = false
            }
        }
        val route = state.route
        val top = route is Route.Dashboard || route is Route.Projects || route is Route.Settings
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(titleFor(state, route)) },
                    actions = {
                        if (state.store.local.kiosk?.enabled == true) {
                            if (state.kioskUnlocked) androidx.compose.material3.TextButton(onClick = { state.kioskUnlocked = false }) { Text("Lock") }
                            else androidx.compose.material3.TextButton(onClick = { state.go(Route.Security) }) { Text("Unlock") }
                        }
                    },
                    navigationIcon = {
                        if (!top) IconButton(onClick = { state.back() }) { Text("←", style = MaterialTheme.typography.titleLarge) }
                    },
                )
            },
            bottomBar = {
                NavigationBar {
                    val nav = when (route) {
                        Route.Dashboard, Route.Notes -> Route.Dashboard
                        Route.Settings, Route.Sync, Route.Backup, Route.Security -> Route.Settings
                        else -> Route.Projects
                    }
                    NavigationBarItem(selected = nav == Route.Dashboard, onClick = { state.go(Route.Dashboard) }, icon = { Text("▦") }, label = { Text("Dashboard") })
                    NavigationBarItem(selected = nav == Route.Projects, onClick = { state.go(Route.Projects) }, icon = { Text("☰") }, label = { Text("Projects") })
                    NavigationBarItem(selected = nav == Route.Settings, onClick = { state.go(Route.Settings) }, icon = { Text("⚙") }, label = { Text("Settings") })
                }
            },
            floatingActionButton = {
                // Quick log is for the work screens, not Settings or the project form.
                val settingsArea = route == Route.Settings || route == Route.Sync || route == Route.Backup || route == Route.Security
                if (route !is Route.NewProject && route !is Route.EditProject && !settingsArea && !state.locked) {
                    ExtendedFloatingActionButton(onClick = {
                        state.entry = EntryTarget(projectId = (route as? Route.Project)?.id)
                    }) { Text("Quick log") }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                    when (route) {
                        Route.Dashboard -> DashboardScreen(state, version)
                        Route.Projects -> ProjectsScreen(state, version)
                        Route.NewProject -> ProjectFormScreen(state, null)
                        is Route.EditProject -> ProjectFormScreen(state, route.id)
                        is Route.Project -> ProjectScreen(state, route, version)
                        Route.Notes -> NotesScreen(state, version)
                        Route.Settings -> SettingsScreen(state, version)
                        Route.Sync -> SyncScreen(state)
                        is Route.Export -> ExportScreen(state, route.projectId, version)
                        Route.Search -> SearchScreen(state, version)
                        Route.Backup -> BackupScreen(state)
                        Route.Security -> SecurityScreen(state, version)
                    }
                }
            }
        }
        state.entry?.let { EntrySheet(state, it) }
    }
}

private fun titleFor(state: AppState, r: Route): String = when (r) {
    Route.Dashboard -> "Work Dashboard"
    Route.Projects -> "Projects"
    Route.NewProject -> "New project"
    is Route.EditProject -> "Edit project"
    is Route.Project -> state.store.project(r.id)?.name ?: "Project"
    Route.Notes -> "General notes"
    Route.Settings -> "Settings"
    Route.Sync -> "Sync"
    is Route.Export -> "Work summary"
    Route.Search -> "Search"
    Route.Backup -> "Backup"
    Route.Security -> "App lock and kiosk"
}
