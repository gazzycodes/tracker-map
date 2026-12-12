package com.ailegr.trackermap.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.core.model.Severity
import com.ailegr.trackermap.ui.model.Tone

/** The palette from the spec: near-black, cyan for normal, amber for new or tracker, magenta for risky. */
object Palette {
    val Void = Color(0xFF05070B)
    val Deep = Color(0xFF0A1016)
    val Glass = Color(0x0FFFFFFF)
    val GlassStrong = Color(0x1AFFFFFF)
    val Edge = Color(0x1F9FE8FF)
    val Cyan = Color(0xFF2EE6F0)
    val Amber = Color(0xFFFFB02E)
    val Magenta = Color(0xFFFF3DA8)
    val Green = Color(0xFF3DF2A0)
    val Grey = Color(0xFF55656B)
    val Text = Color(0xFFD8F6FF)
    val Muted = Color(0xFF7F9AA3)
    val Faint = Color(0xFF3A4D54)

    fun tone(t: Tone) = when (t) {
        Tone.NORMAL -> Cyan
        Tone.NEW -> Amber
        Tone.RISKY -> Magenta
        Tone.BLOCKED -> Grey
    }

    fun severity(s: Severity) = when (s) {
        Severity.INFO -> Cyan
        Severity.NOTICE -> Amber
        Severity.WARNING -> Amber
        Severity.DANGER -> Magenta
    }

    fun grade(g: String) = when (g) {
        "A" -> Green
        "B" -> Cyan
        "C" -> Amber
        else -> Magenta
    }
}

object Type {
    /** Numbers tick in a monospaced face so they don't jitter while counting. */
    val Number = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, color = Palette.Text)
    val NumberSmall = Number.copy(fontSize = 16.sp)
    val Label = TextStyle(fontSize = 11.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium, color = Palette.Muted)
    val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Palette.Muted)
}

private val colors = darkColorScheme(
    primary = Palette.Cyan,
    onPrimary = Palette.Void,
    secondary = Palette.Amber,
    tertiary = Palette.Magenta,
    background = Palette.Void,
    onBackground = Palette.Text,
    surface = Palette.Deep,
    onSurface = Palette.Text,
    surfaceVariant = Color(0xFF111A21),
    onSurfaceVariant = Palette.Muted,
    outline = Palette.Edge,
    error = Palette.Magenta,
)

private val typography = Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun TrackerMapTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
