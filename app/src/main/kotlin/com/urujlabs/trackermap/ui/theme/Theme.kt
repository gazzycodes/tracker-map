package com.urujlabs.trackermap.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.model.Severity
import com.urujlabs.trackermap.ui.model.Tone

/** The three looks, picked in Settings. Dark is what the app has always looked like. */
enum class Look(val label: String, val blurb: String) {
    DARK("Dark", "Near black with cyan light"),
    LIGHT("Light", "Clean and bright for daylight"),
    GEEK("Geek", "Green terminal, all monospace"),
}

/** Every colour a look sets. The names are the ones the dark look gave them: in Geek "cyan" is phosphor green. */
data class Colors(
    /** The page, and a slightly lifted shade of it at the very top. */
    val void: Color, val top: Color,
    /** Solid panels: dialogs, the tab bar. */
    val deep: Color, val bar: Color,
    /** Cards and the plain buttons on them. */
    val glass: Color, val glassStrong: Color, val edge: Color,
    val cyan: Color, val amber: Color, val magenta: Color, val green: Color, val grey: Color,
    val text: Color, val muted: Color, val faint: Color,
    /** Text on a filled button. */
    val onAccent: Color,
    /** The globe's lit side. */
    val globe: Color,
    /** The receipt card, top and bottom. */
    val cardTop: Color, val cardBottom: Color,
    /** Chart bars that aren't trackers: a calmer step of the accent that stays apart from amber for colour-blind eyes too. */
    val chart: Color,
    val light: Boolean = false, val mono: Boolean = false,
)

val DarkColors = Colors(
    void = Color(0xFF05070B), top = Color(0xFF071018), deep = Color(0xFF0A1016), bar = Color(0xFF080F15),
    glass = Color(0x0FFFFFFF), glassStrong = Color(0x1AFFFFFF), edge = Color(0x1F9FE8FF),
    cyan = Color(0xFF2EE6F0), amber = Color(0xFFFFB02E), magenta = Color(0xFFFF3DA8), green = Color(0xFF3DF2A0), grey = Color(0xFF6F8188),
    text = Color(0xFFD8F6FF), muted = Color(0xFF7F9AA3), faint = Color(0xFF3A4D54),
    onAccent = Color(0xFF05070B), globe = Color(0xFF0C1A22), cardTop = Color(0xFF0B1E26), cardBottom = Color(0xFF1A1020), chart = Color(0xFF14A0AE),
)

val LightColors = Colors(
    void = Color(0xFFF3F6FA), top = Color(0xFFFFFFFF), deep = Color(0xFFFFFFFF), bar = Color(0xFFFFFFFF),
    glass = Color(0xFFFFFFFF), glassStrong = Color(0xFFFFFFFF), edge = Color(0xFFCBD5E3),
    cyan = Color(0xFF00708F), amber = Color(0xFF9A4A00), magenta = Color(0xFFC01668), green = Color(0xFF0F6B32), grey = Color(0xFF5F6B7C),
    text = Color(0xFF0E1422), muted = Color(0xFF515C70), faint = Color(0xFFA9B4C4),
    onAccent = Color(0xFFFFFFFF), globe = Color(0xFFFFFFFF), cardTop = Color(0xFFFFFFFF), cardBottom = Color(0xFFE6F1F6), chart = Color(0xFF0079A8),
    light = true,
)

val GeekColors = Colors(
    void = Color(0xFF000000), top = Color(0xFF020804), deep = Color(0xFF050D07), bar = Color(0xFF040A05),
    glass = Color(0xFF040A05), glassStrong = Color(0xFF09140B), edge = Color(0xFF1C4A26),
    cyan = Color(0xFF39FF6A), amber = Color(0xFFFFC94A), magenta = Color(0xFFFF6AD5), green = Color(0xFFB4FF5A), grey = Color(0xFF5E8F6A),
    text = Color(0xFFC6FFD2), muted = Color(0xFF6FBF82), faint = Color(0xFF2B5835),
    onAccent = Color(0xFF000000), globe = Color(0xFF06140A), cardTop = Color(0xFF041008), cardBottom = Color(0xFF000000), chart = Color(0xFF1E8C3E),
    mono = true,
)

fun colorsFor(look: Look) = when (look) { Look.DARK -> DarkColors; Look.LIGHT -> LightColors; Look.GEEK -> GeekColors }

/**
 * The app's colours. They read from Compose state, so picking another look in Settings repaints every screen and every
 * drawing (globe, dial, charts) at once.
 */
object Palette {
    private var current by mutableStateOf(DarkColors)
    var look by mutableStateOf(Look.DARK)
        private set

    fun use(l: Look) { if (l != look) { look = l; current = colorsFor(l) } }

    val Void get() = current.void
    val Top get() = current.top
    val Deep get() = current.deep
    val Bar get() = current.bar
    val Glass get() = current.glass
    val GlassStrong get() = current.glassStrong
    val Edge get() = current.edge
    val Cyan get() = current.cyan
    val Amber get() = current.amber
    val Magenta get() = current.magenta
    val Green get() = current.green
    val Grey get() = current.grey
    val Text get() = current.text
    val Muted get() = current.muted
    val Faint get() = current.faint
    val OnAccent get() = current.onAccent
    val Globe get() = current.globe
    val CardTop get() = current.cardTop
    val CardBottom get() = current.cardBottom
    val Chart get() = current.chart
    val isLight get() = current.light
    val isMono get() = current.mono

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

/** Text styles outside Material's set. Worked out on use, so their colours and typeface follow the look. */
object Type {
    private val words get() = if (Palette.isMono) FontFamily.Monospace else FontFamily.Default
    /** Numbers tick in a monospaced face so they don't jitter while counting. */
    val Number get() = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, color = Palette.Text)
    val NumberSmall get() = Number.copy(fontSize = 16.sp)
    val Label get() = TextStyle(fontFamily = words, fontSize = 11.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium, color = Palette.Muted)
    val Mono get() = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Palette.Muted)
}

private fun scheme(): androidx.compose.material3.ColorScheme {
    val solid = if (Palette.isLight) Color(0xFFE6ECF3) else if (Palette.isMono) Palette.GlassStrong else Color(0xFF111A21)
    return if (Palette.isLight) lightColorScheme(
        primary = Palette.Cyan, onPrimary = Palette.OnAccent, secondary = Palette.Amber, tertiary = Palette.Magenta,
        background = Palette.Void, onBackground = Palette.Text, surface = Palette.Deep, onSurface = Palette.Text,
        surfaceVariant = solid, onSurfaceVariant = Palette.Muted, outline = Palette.Muted, error = Palette.Magenta,
    ) else darkColorScheme(
        primary = Palette.Cyan, onPrimary = Palette.OnAccent, secondary = Palette.Amber, tertiary = Palette.Magenta,
        background = Palette.Void, onBackground = Palette.Text, surface = Palette.Deep, onSurface = Palette.Text,
        surfaceVariant = solid, onSurfaceVariant = Palette.Muted, outline = Palette.Edge, error = Palette.Magenta,
    )
}

private fun typography(mono: Boolean): Typography = Typography().let { t ->
    fun TextStyle.face() = if (mono) copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.sp) else this
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp).face(),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp).face(),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold).face(),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold).face(),
        // The style plain Text() starts from.
        bodyLarge = t.bodyLarge.face(), bodyMedium = t.bodyMedium.face(), bodySmall = t.bodySmall.face(),
        labelLarge = t.labelLarge.face(), labelMedium = t.labelMedium.face(), labelSmall = t.labelSmall.face(),
    )
}

@Composable
fun TrackerMapTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme(), typography = typography(Palette.isMono), content = content)
}
