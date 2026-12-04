package io.github.barksandbytes.workdashboard.lock

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import io.github.barksandbytes.workdashboard.data.LockScreenConfig

/**
 * Decides whether Quick log may appear on the lock screen right now: only while the chosen Wi-Fi
 * network is in range, or only within the chosen distance of a place. Everything is checked on
 * the phone; nothing is sent anywhere.
 */
object LockGate {
    /** Locations older than this aren't trusted for the place check. */
    private const val MAX_AGE_MS = 2 * 60 * 60 * 1000L

    @Volatile private var fresh: Location? = null

    fun hasLocation(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackgroundLocation(c: Context) = Build.VERSION.SDK_INT < 29 || c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    data class Verdict(val show: Boolean, val why: String)

    fun check(c: Context, cfg: LockScreenConfig): Verdict = when (cfg.mode) {
        "wifi" -> wifi(c, cfg.ssid)
        "place" -> place(c, cfg)
        else -> Verdict(false, "Off.")
    }

    fun clean(ssid: String?) = ssid?.trim()?.removePrefix("\"")?.removeSuffix("\"")?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // connectionInfo / SSID: the only way that works on Android 8 to 15
    fun currentSsid(c: Context): String? {
        if (!hasLocation(c)) return null
        val wm = c.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        return clean(wm.connectionInfo?.ssid)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun wifi(c: Context, ssid: String): Verdict {
        if (ssid.isBlank()) return Verdict(false, "No Wi-Fi network chosen.")
        if (!hasLocation(c)) return Verdict(false, "Needs location permission to see Wi-Fi networks.")
        val wm = c.applicationContext.getSystemService(WifiManager::class.java) ?: return Verdict(false, "No Wi-Fi.")
        if (currentSsid(c) == ssid) return Verdict(true, "Connected to $ssid.")
        val seen = runCatching { wm.scanResults }.getOrNull().orEmpty().any { clean(it.SSID) == ssid }
        return if (seen) Verdict(true, "$ssid is in range.") else Verdict(false, "$ssid isn't in range.")
    }

    /** Asks Wi-Fi for a fresh scan (Android limits how often; results arrive later). */
    @Suppress("DEPRECATION")
    fun refreshWifi(c: Context) {
        runCatching { c.applicationContext.getSystemService(WifiManager::class.java)?.startScan() }
    }

    @SuppressLint("MissingPermission")
    fun lastLocation(c: Context): Location? {
        if (!hasLocation(c)) return null
        val lm = c.getSystemService(LocationManager::class.java) ?: return null
        val known = lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() } + listOfNotNull(fresh)
        return known.maxByOrNull { it.time }
    }

    /** Asks for a new position in the background (low power: network first); used next time. */
    @SuppressLint("MissingPermission")
    fun refreshLocation(c: Context, done: (Location?) -> Unit = {}) {
        if (!hasLocation(c)) return done(null)
        val lm = c.getSystemService(LocationManager::class.java) ?: return done(null)
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return done(null)
        if (Build.VERSION.SDK_INT >= 30) {
            lm.getCurrentLocation(provider, null, c.mainExecutor) { loc -> if (loc != null) fresh = loc; done(loc) }
        } else {
            @Suppress("DEPRECATION")
            lm.requestSingleUpdate(provider, { loc -> fresh = loc; done(loc) }, c.mainLooper)
        }
    }

    private fun place(c: Context, cfg: LockScreenConfig): Verdict {
        val lat = cfg.lat
        val lon = cfg.lon
        if (lat == null || lon == null) return Verdict(false, "No place chosen.")
        if (!hasLocation(c)) return Verdict(false, "Needs location permission.")
        val loc = lastLocation(c) ?: return Verdict(false, "Location not known yet.")
        if (System.currentTimeMillis() - loc.time > MAX_AGE_MS) return Verdict(false, "Location is out of date.")
        val d = FloatArray(1)
        Location.distanceBetween(lat, lon, loc.latitude, loc.longitude, d)
        val meters = d[0] - loc.accuracy.coerceAtMost(200f) // give the benefit of the doubt for fuzzy fixes
        return if (meters <= cfg.radiusM) Verdict(true, "Within ${cfg.radiusM} m of the place.") else Verdict(false, "About ${d[0].toInt()} m from the place.")
    }
}
