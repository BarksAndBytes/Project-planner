package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.barksandbytes.workdashboard.data.KioskState
import io.github.barksandbytes.workdashboard.data.Lockout
import io.github.barksandbytes.workdashboard.data.PasscodeRecord
import kotlinx.coroutines.launch

/** Checks [entered] against [record] with the shared 5-tries lockout. Returns an error to show, or null when right. */
private suspend fun verify(state: AppState, record: PasscodeRecord, entered: String): String? {
    val lo = state.store.local.lockout
    val r = state.platform.security.checkPasscode(record, entered, lo.fails, lo.until)
    state.store.updateLocal { it.copy(lockout = Lockout(r.fails, r.until)) }
    return when {
        r.ok -> null
        r.waitMs > 0 -> "Too many wrong tries. Try again in ${(r.waitMs + 59_999) / 60_000} min."
        else -> "Wrong passcode."
    }
}

@Composable
private fun PasscodeField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
}

/** App lock: shown at start until the passcode is entered (spec 3.7). */
@Composable
fun LockScreen(state: AppState) {
    val record = state.store.local.appLock ?: run { state.locked = false; return }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 360.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Work Dashboard is locked", style = MaterialTheme.typography.titleLarge)
                PasscodeField(code, "Passcode") { code = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = {
                    scope.launch {
                        error = verify(state, record, code)
                        if (error == null) state.locked = false
                        code = ""
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Unlock") }
            }
        }
    }
}

@Composable
fun SecurityScreen(state: AppState, version: Long) {
    val store = state.store
    val local = remember(version) { store.local }
    val scope = rememberCoroutineScope()
    var newCode by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        msg?.let { Section { Text(it) } }
        if (local.kiosk?.enabled == true && !state.kioskUnlocked) {
            Section("Unlock this kiosk") {
                Muted("Changes are blocked until the kiosk passcode is entered. It locks again after 5 minutes.")
                PasscodeField(current, "Kiosk passcode") { current = it }
                Button(onClick = {
                    scope.launch {
                        val err = verify(state, local.kiosk.passcode ?: return@launch, current)
                        current = ""
                        if (err == null) { state.kioskUnlocked = true; state.back() } else msg = err
                    }
                }) { Text("Unlock") }
            }
            return@Column
        }
        Section("App lock") {
            Muted("Asks for a passcode when the app opens. Only a scrambled (hashed) copy is kept, on this device only. Your data is already encrypted on the device; this stops someone who picks up the unlocked phone or PC.")
            if (local.appLock == null) {
                PasscodeField(newCode, "New passcode (4+ characters)") { newCode = it }
                Button(onClick = {
                    scope.launch {
                        msg = runCatching {
                            val r = state.platform.security.hashPasscode(newCode)
                            store.updateLocal { it.copy(appLock = r) }
                            newCode = ""
                            "App lock is on."
                        }.getOrElse { it.message }
                    }
                }) { Text("Turn on app lock") }
            } else {
                PasscodeField(current, "Current passcode") { current = it }
                OutlinedButton(onClick = {
                    scope.launch {
                        val err = verify(state, local.appLock, current)
                        current = ""
                        msg = err ?: run { store.updateLocal { it.copy(appLock = null) }; "App lock is off." }
                    }
                }) { Text("Turn off app lock") }
            }
        }
        Section("Kiosk mode") {
            Muted("For a shared tablet or shop-floor PC: everything stays visible, but changes need the kiosk passcode. It relocks after 5 minutes. Sync keeps working.")
            if (local.kiosk?.enabled != true) {
                PasscodeField(newCode, "Kiosk passcode (4+ characters)") { newCode = it }
                Button(onClick = {
                    scope.launch {
                        msg = runCatching {
                            val r = state.platform.security.hashPasscode(newCode)
                            store.updateLocal { it.copy(kiosk = KioskState(true, r)) }
                            state.kioskUnlocked = false
                            newCode = ""
                            "Kiosk mode is on."
                        }.getOrElse { it.message }
                    }
                }) { Text("Turn on kiosk mode") }
            } else {
                Muted("Kiosk mode is on and unlocked.")
                OutlinedButton(onClick = { store.updateLocal { it.copy(kiosk = null) }; msg = "Kiosk mode is off." }) { Text("Turn off kiosk mode") }
            }
        }
    }
}

@Composable
fun BackupScreen(state: AppState) {
    val store = state.store
    val scope = rememberCoroutineScope()
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var restorePass by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        msg?.let { Section { Text(it) } }
        Section("Save an encrypted backup") {
            Muted("Everything in one file, locked with a passphrase you choose. Keep the file somewhere safe (a USB stick, your own cloud drive). Without the passphrase it can't be opened, by anyone, including you.")
            OutlinedTextField(pass, { pass = it }, label = { Text("Passphrase (8+ characters)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pass2, { pass2 = it }, label = { Text("Passphrase again") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy, onClick = {
                if (pass != pass2) { msg = "The two passphrases don't match."; return@Button }
                busy = true
                scope.launch {
                    msg = runCatching {
                        val bytes = state.platform.security.createBackup(store.serialize(), pass)
                        val where = state.platform.files.save("work-dashboard-${io.github.barksandbytes.workdashboard.model.todayIso()}.wdbackup", bytes, "application/octet-stream")
                        store.updateLocal { it.copy(lastBackup = kotlinx.datetime.Clock.System.now().toString()) }
                        pass = ""; pass2 = ""
                        where
                    }.getOrElse { it.message }
                    busy = false
                }
            }) { Text(if (busy) "Encrypting…" else "Save backup") }
        }
        Section("Restore from a backup") {
            Muted("Adds back anything in the backup that isn't on this device. Nothing here is overwritten. Backups from the earlier version of the app work too.")
            OutlinedTextField(restorePass, { restorePass = it }, label = { Text("The backup's passphrase") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    msg = runCatching {
                        val bytes = state.platform.files.pick() ?: return@runCatching "No file chosen."
                        val json = state.platform.security.openBackup(bytes, restorePass)
                        val added = store.mergeMissing(json)
                        restorePass = ""
                        "Restored: $added item(s) added."
                    }.getOrElse { it.message }
                    busy = false
                }
            }) { Text("Choose backup file…") }
        }
    }
}
