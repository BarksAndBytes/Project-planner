package io.github.barksandbytes.workdashboard.lock

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.barksandbytes.workdashboard.data.LockScreenConfig
import io.github.barksandbytes.workdashboard.data.Store
import io.github.barksandbytes.workdashboard.ui.Muted
import io.github.barksandbytes.workdashboard.ui.Picker
import io.github.barksandbytes.workdashboard.ui.RowLine
import io.github.barksandbytes.workdashboard.ui.Section
import kotlinx.coroutines.delay

/** Settings → Quick log on the lock screen (Android only). */
@Composable
fun LockScreenSettings(store: Store) {
    val ctx = LocalContext.current
    var cfg by remember { mutableStateOf(store.local.lockScreen) }
    var tick by remember { mutableIntStateOf(0) } // re-reads permissions after returning from system screens
    fun save(c: LockScreenConfig) {
        cfg = c
        store.updateLocal { it.copy(lockScreen = c) }
        LockWatcherService.sync(ctx)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val askOne = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val openSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(cfg, tick) {
        while (true) {
            status = LockGate.check(ctx, cfg).why
            delay(5000)
        }
    }

    Section("Quick log on the lock screen") {
        Muted("Shows a Quick log screen over the lock screen, only where you choose: when a Wi-Fi network is in range (e.g. the shop's) or near a place. It only adds entries; nothing you've logged is shown while the phone is locked.")
        Picker(
            "Show it",
            listOf("off" to "Never", "wifi" to "When a Wi-Fi network is in range", "place" to "When I'm near a place"),
            cfg.mode, { save(cfg.copy(mode = it)) },
        )
        when (cfg.mode) {
            "wifi" -> {
                var ssid by remember(cfg.ssid) { mutableStateOf(cfg.ssid) }
                OutlinedTextField(ssid, { ssid = it.take(32); save(cfg.copy(ssid = ssid.trim())) }, label = { Text("Wi-Fi network name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    val now = LockGate.currentSsid(ctx)
                    if (now != null) save(cfg.copy(ssid = now)) else status = "Connect to the network first (and allow location below)."
                }) { Text("Use the network I'm on now") }
            }
            "place" -> {
                RowLine {
                    OutlinedButton(onClick = {
                        status = "Finding where you are…"
                        LockGate.refreshLocation(ctx) { loc ->
                            if (loc != null) save(cfg.copy(lat = loc.latitude, lon = loc.longitude)) else status = "Couldn't get your location. Turn on location and allow it below."
                        }
                    }) { Text(if (cfg.lat == null) "Set to where I am now" else "Move it to where I am now") }
                }
                Picker("Within", listOf(100, 200, 500, 1000).map { it to "$it m" }, cfg.radiusM, { save(cfg.copy(radiusM = it)) })
                if (cfg.lat != null) Muted("Place saved on this phone only.")
            }
        }
        if (cfg.mode != "off") {
            RowLine {
                Text("Show project names on the lock screen", Modifier.weight(1f))
                Switch(cfg.showProjects, { save(cfg.copy(showProjects = it)) })
            }
            Text("Right now: $status", fontWeight = FontWeight.SemiBold)

            Text("Permissions", fontWeight = FontWeight.SemiBold)
            val t = tick // read so this block refreshes after each permission screen
            if (t >= 0 && !LockGate.hasLocation(ctx)) {
                Button(onClick = { askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) { Text("Allow location") }
                Muted("Android only shows Wi-Fi names and your position to apps with location access.")
            } else if (!LockGate.hasBackgroundLocation(ctx)) {
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= 29) askOne.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }) { Text("Allow location all the time") }
                Muted("Needed to check while the screen is off. Choose \"Allow all the time\".")
            }
            if (!Settings.canDrawOverlays(ctx)) {
                Button(onClick = { openSettings.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }) { Text("Allow display over other apps") }
            }
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                OutlinedButton(onClick = { askOne.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow the status notification") }
            }
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                OutlinedButton(onClick = { askOne.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow the microphone (voice on the lock screen)") }
            }
            OutlinedButton(onClick = { openSettings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) { Text("Open app settings") }
            Muted("On Xiaomi (HyperOS), in app settings: Other permissions → Show on Lock screen and Display pop-up windows while running in the background; Autostart on; Battery saver → No restrictions.")
        }
    }
}
