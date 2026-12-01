package io.github.barksandbytes.workdashboard.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Palettes (spec 4.1), the same values as the earlier app's approved preview.

data class Tokens(
    val bg: Long, val surf: Long, val sunk: Long, val line: Long, val ink: Long, val muted: Long,
    val acc: Long, val accInk: Long, val ok: Long, val fail: Long, val block: Long, val note: Long, val dec: Long, val tagInk: Long,
)

data class Palette(val name: String, val light: Tokens, val dark: Tokens)

val PALETTES = mapOf(
    "A" to Palette(
        "Shop Steel",
        Tokens(0xFFEEF1F4, 0xFFFFFFFF, 0xFFE3E8ED, 0xFFCBD3DB, 0xFF16202A, 0xFF5B6875, 0xFF0E5E7E, 0xFFFFFFFF, 0xFF1E7A46, 0xFFB3261E, 0xFF9A5B00, 0xFF55636F, 0xFF5B4BB7, 0xFFFFFFFF),
        Tokens(0xFF0F161D, 0xFF18222C, 0xFF0B1117, 0xFF2C3A47, 0xFFE6ECF1, 0xFF93A2B0, 0xFF5FB3D3, 0xFF0B1117, 0xFF6FCF97, 0xFFF2867E, 0xFFF0B35A, 0xFFA9B6C2, 0xFFB3A7F5, 0xFF0B1117),
    ),
    "B" to Palette(
        "Datasheet Cobalt",
        Tokens(0xFFF4F6FC, 0xFFFFFFFF, 0xFFE6EBFA, 0xFFD3D9EA, 0xFF0B0F1A, 0xFF535B70, 0xFF1240E0, 0xFFFFFFFF, 0xFF18794E, 0xFFC4321C, 0xFF9C5A00, 0xFF566074, 0xFF7A3DB8, 0xFFFFFFFF),
        Tokens(0xFF0A0D18, 0xFF141A2C, 0xFF070A12, 0xFF26304A, 0xFFE8ECF8, 0xFF97A0B8, 0xFF7D9BFF, 0xFF0A0D18, 0xFF5FD39A, 0xFFFF8A75, 0xFFF2B861, 0xFFA8B1C6, 0xFFC9A2F5, 0xFF0A0D18),
    ),
    "C" to Palette(
        "Survey Magenta",
        Tokens(0xFFF6F5EE, 0xFFFFFFFF, 0xFFECEADF, 0xFFDAD7C8, 0xFF13242E, 0xFF5A6870, 0xFFB8105F, 0xFFFFFFFF, 0xFF21764A, 0xFFB83A12, 0xFF8C6400, 0xFF566670, 0xFF2D5FA8, 0xFFFFFFFF),
        Tokens(0xFF0D1C24, 0xFF152A35, 0xFF091319, 0xFF28414E, 0xFFE9EFEF, 0xFF97A9B1, 0xFFFF5CA8, 0xFF0D1C24, 0xFF6FD39C, 0xFFFF9466, 0xFFEBC15C, 0xFFA8BAC1, 0xFF8DB6F5, 0xFF0D1C24),
    ),
)

val LocalTokens = staticCompositionLocalOf { PALETTES.getValue("A").light }

/** Colour for a log entry type, so status colours keep their meaning in every palette. */
fun Tokens.forType(type: String): Color = Color(
    when (type) {
        "success" -> ok
        "failure" -> fail
        "blocker" -> block
        "decision" -> dec
        "recognition" -> acc
        else -> note
    },
)

@Composable
fun WorkDashboardTheme(palette: String, mode: String, content: @Composable () -> Unit) {
    val p = PALETTES[palette] ?: PALETTES.getValue("A")
    val dark = when (mode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val t = if (dark) p.dark else p.light
    val c = { v: Long -> Color(v) }
    val scheme = if (dark) {
        darkColorScheme(primary = c(t.acc), onPrimary = c(t.accInk), background = c(t.bg), onBackground = c(t.ink), surface = c(t.surf), onSurface = c(t.ink),
            surfaceVariant = c(t.sunk), onSurfaceVariant = c(t.muted), outline = c(t.line), error = c(t.fail))
    } else {
        lightColorScheme(primary = c(t.acc), onPrimary = c(t.accInk), background = c(t.bg), onBackground = c(t.ink), surface = c(t.surf), onSurface = c(t.ink),
            surfaceVariant = c(t.sunk), onSurfaceVariant = c(t.muted), outline = c(t.line), error = c(t.fail))
    }
    CompositionLocalProvider(LocalTokens provides t) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
