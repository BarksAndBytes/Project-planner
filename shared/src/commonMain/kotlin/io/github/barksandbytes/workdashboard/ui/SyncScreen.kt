package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/** Draws a QR code black on white, whatever the theme, so any camera can read it. */
@Composable
fun QrCode(qr: QrImage, modifier: Modifier = Modifier) {
    Canvas(modifier.size(260.dp).background(Color.White)) {
        val cell = size.minDimension / qr.size
        for (y in 0 until qr.size) for (x in 0 until qr.size) {
            if (qr.bits[y * qr.size + x]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

private class Session {
    var running by mutableStateOf(false)
    var title by mutableStateOf("")
    var qr by mutableStateOf<QrImage?>(null)
    var progress by mutableStateOf("")
    var check by mutableStateOf<Pair<String, String>?>(null)
    var ask by mutableStateOf<Triple<String, String, CompletableDeferred<Boolean>>?>(null)
    var cancelled = false

    val prompts = object : SyncPrompts {
        override suspend fun confirm(check: String, peer: String): Boolean {
            val d = CompletableDeferred<Boolean>()
            ask = Triple(check, peer, d)
            return d.await().also { ask = null }
        }
        override fun show(check: String, peer: String) { this@Session.check = check to peer }
        override fun progress(text: String) { this@Session.progress = text }
    }
}

@Composable
fun SyncScreen(state: AppState) {
    val sync = state.platform.sync
    if (sync == null) {
        Section { Empty("Sync isn't available in this build.") }
        return
    }
    val view by sync.view.collectAsState()
    val scope = rememberCoroutineScope()
    val session = remember { Session() }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var removing by remember { mutableStateOf<SyncMember?>(null) }

    fun run(title: String, block: suspend () -> String) {
        if (session.running) return
        session.running = true; session.title = title; session.qr = null; session.progress = ""; session.check = null; session.cancelled = false
        result = null
        scope.launch {
            result = runCatching { block() }.fold({ true to it }, { false to (it.message ?: "Sync failed.") })
            session.running = false
        }
    }
    fun code(mode: CodeMode, title: String) = run(title) { sync.showCode(mode, session.prompts, { session.cancelled }) { session.qr = it } }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        result?.let { (ok, text) -> Section { Text(text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) } }
        if (session.running) {
            Section(session.title) {
                session.qr?.let { QrCode(it) }
                if (session.qr != null) Muted(if (sync.canScan) "" else "On the phone: Settings → Sync → Scan code.")
                if (session.progress.isNotEmpty()) Text(session.progress)
                session.check?.let { (c, peer) -> Muted("Check words (compare with $peer):"); Text(c, style = MaterialTheme.typography.titleLarge) }
                OutlinedButton(onClick = { session.cancelled = true }) { Text("Cancel") }
            }
        }
        if (!view.inGroup) {
            Section("Sync group") {
                Text("This device isn't in a sync group yet. Your devices sync directly with each other: no account, no server. Over Wi-Fi, or from anywhere through Tor.")
                Muted("1. On your computer: Start a sync group.  2. On the computer: Add a device (it shows a QR code).  3. On the phone: Scan code, and check the 4 words match.")
                RowLine {
                    if (sync.canScan) Button(onClick = { run("Scan code") { sync.scan(session.prompts) } }) { Text("Scan code") }
                    else {
                        Button(onClick = { scope.launch { runCatching { sync.createGroup() }.onFailure { result = false to (it.message ?: "") } } }) { Text("Start a sync group") }
                        OutlinedButton(onClick = { code(CodeMode.JOIN, "Join a sync group") }) { Text("Join an existing group") }
                    }
                }
            }
        } else {
            Section("Sync") {
                RowLine {
                    if (sync.canScan) Button(onClick = { run("Scan code") { sync.scan(session.prompts) } }) { Text("Scan code") }
                    else {
                        Button(onClick = { code(CodeMode.SYNC, "Sync now") }) { Text("Sync now") }
                        OutlinedButton(onClick = { code(CodeMode.INVITE, "Add a device") }) { Text("Add a device") }
                    }
                }
                Muted(if (sync.canScan) "Scan the code a computer shows under Sync now or Add a device." else "Shows a code for the phone to scan.")
            }
            val reachable = view.members.filter { !it.isMe && it.reachable }
            if (sync.canScan && reachable.isNotEmpty()) {
                Section("Sync from anywhere") {
                    for (m in reachable) OutlinedButton(onClick = { run("Sync with ${m.name}") { sync.syncWith(m.id, session.prompts) } }) { Text("Sync with ${m.name}") }
                    Muted("No code needed: works on any network through Tor, while Work Dashboard is open on that computer.")
                }
            }
            if (sync.canHostAnywhere) {
                Section("Sync from anywhere") {
                    RowLine {
                        Text("Let my phone sync with this computer from any network", Modifier.weight(1f))
                        Switch(view.anywhere, { on -> scope.launch { runCatching { sync.setAnywhere(on) }.onFailure { result = false to (it.message ?: "") } } })
                    }
                    Text(view.tor, style = MaterialTheme.typography.bodySmall)
                    Muted("Uses the Tor network, so your phone can sync on mobile data or any Wi-Fi. Your data stays encrypted end to end; Tor relays only pass along scrambled bytes. Only devices in this group are let in. Work Dashboard has to be open on this computer, and some work networks block Tor.")
                }
            }
            Section("Devices in this group") {
                for (m in view.members) {
                    RowLine {
                        Column(Modifier.weight(1f)) {
                            Text(m.name + if (m.isMe) "  (this device)" else "", fontWeight = FontWeight.SemiBold)
                            if (!m.isMe) Muted("Last synced with this device: ${m.lastSync?.let { formatDate(it.take(10)) } ?: "never"}${if (m.reachable) " · reachable from anywhere" else ""}")
                        }
                        if (!m.isMe) TextButton(onClick = { removing = m }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            Section("This device") {
                var name by remember(view.myName) { mutableStateOf(view.myName) }
                RowLine {
                    OutlinedTextField(name, { name = it.take(64) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { scope.launch { sync.rename(name) } }) { Text("Save") }
                }
            }
        }
    }
    session.ask?.let { (check, peer, d) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Does $peer show these words?") },
            text = { Text(check, style = MaterialTheme.typography.titleLarge) },
            confirmButton = { Button(onClick = { d.complete(true) }) { Text("Yes, they match") } },
            dismissButton = { TextButton(onClick = { d.complete(false) }) { Text("No, they differ") } },
        )
    }
    removing?.let { m ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${m.name}?") },
            text = { Text("It will no longer be able to sync. Its own copy of the data stays on it, so wipe it or use app lock if it's lost.") },
            confirmButton = { TextButton(onClick = { scope.launch { sync.remove(m.id) }; removing = null }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}
