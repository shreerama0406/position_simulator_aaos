package com.possim.sim.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.possim.sim.data.Units
import java.util.Locale
import kotlin.math.abs

object C {
    val Bg = Color(0xFF0E1116)
    val Panel = Color(0xFF171B22)
    val Field = Color(0xFF11151B)
    val Raised = Color(0xFF2A313D)
    val Chip = Color(0xFF222833)
    val Line = Color(0xFF2A313D)
    val Text = Color(0xFFF2F5F8)
    val Text2 = Color(0xFFC9D1DB)
    val Muted = Color(0xFF9AA4B2)
    val Accent = Color(0xFF4FB3FF)
    val OnAccent = Color(0xFF08131F)
    val AccentDim = Color(0xFF2F4A63)
    val AccentBg = Color(0xFF12324A)
    val AccentText = Color(0xFF8CCBFF)
    val Good = Color(0xFF5BD68A)
    val GoodBg = Color(0xFF173A26)
    val GoodText = Color(0xFF8EE3AE)
    val Warn = Color(0xFFFFA94D)
    val WarnBg = Color(0xFF3A2A14)
    val WarnText = Color(0xFFFFC98A)
    val WarnLine = Color(0xFF7A5426)
    val Danger = Color(0xFFFF8A80)
}

private val scheme = darkColorScheme(
    primary = C.Accent, onPrimary = C.OnAccent, primaryContainer = C.AccentBg, onPrimaryContainer = C.AccentText,
    secondary = C.Good, onSecondary = C.OnAccent,
    background = C.Bg, onBackground = C.Text, surface = C.Panel, onSurface = C.Text,
    surfaceVariant = C.Field, onSurfaceVariant = C.Text2, outline = Color(0xFF3A4452), outlineVariant = C.Line,
    error = C.Danger, surfaceContainer = C.Panel, surfaceContainerHigh = C.Raised, surfaceContainerHighest = C.Raised,
    surfaceContainerLow = C.Field, surfaceContainerLowest = C.Bg,
)

private val type = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 18.sp),
    bodyMedium = TextStyle(fontSize = 16.sp),
    bodySmall = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 14.sp),
    labelSmall = TextStyle(fontSize = 13.sp),
)

@Composable
fun PosSimTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = type) {
    // Default text/icon colour for content drawn outside a Surface.
    CompositionLocalProvider(LocalContentColor provides C.Text, content = content)
}

/** Unit-aware formatting shared by UI, notification and overlay. */
object Fmt {
    fun speed(mps: Double, u: Units): String = if (u == Units.METRIC) "${(mps * 3.6).toInt()} km/h" else "${(mps * 2.23694).toInt()} mph"
    fun speedValue(mps: Double, u: Units): Double = if (u == Units.METRIC) mps * 3.6 else mps * 2.23694
    fun speedUnit(u: Units) = if (u == Units.METRIC) "km/h" else "mph"
    fun toKmh(v: Double, u: Units) = if (u == Units.METRIC) v else v * 1.609344
    fun fromKmh(kmh: Double, u: Units) = if (u == Units.METRIC) kmh else kmh / 1.609344
    fun dist(m: Double, u: Units): String = if (u == Units.METRIC) {
        if (abs(m) < 1000) "${m.toInt()} m" else String.format(Locale.US, "%.1f km", m / 1000)
    } else {
        val mi = m / 1609.344
        if (mi < 0.1) "${(m * 3.28084).toInt()} ft" else String.format(Locale.US, "%.1f mi", mi)
    }
    fun seconds(s: Double): String = if (s < 1) String.format(Locale.US, "%.2f s", s) else String.format(Locale.US, "%.1f s", s)
    fun mult(m: Double): String = if (m == Math.floor(m)) m.toInt().toString() else String.format(Locale.US, "%.1f", m)
    fun bearing(b: Double) = String.format(Locale.US, "%03d°", Math.round(b).toInt() % 360)
    fun num(v: Double, d: Int = 1) = String.format(Locale.US, "%.${d}f", v)
    fun duration(s: Double): String {
        val t = s.toLong().coerceAtLeast(0)
        return if (t >= 3600) String.format(Locale.US, "%d h %02d min", t / 3600, (t / 60) % 60) else String.format(Locale.US, "%d min", (t + 30) / 60)
    }
}
