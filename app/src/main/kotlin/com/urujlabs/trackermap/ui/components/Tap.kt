package com.urujlabs.trackermap.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.ui.theme.Palette

/*
 * One way to look tappable, used on every screen:
 *  - a row or card that opens something ends in a drawn arrow;
 *  - anything that acts on the spot is a button, with a tinted fill and an outline;
 *  - choices are pills.
 * What has none of these can't be tapped. Everything tapped answers with a tint, a small press-in and a light tick.
 */

/** False while the phone asks for less movement: animations removed in Android's settings, or battery saver on. */
val LocalMotion = staticCompositionLocalOf { true }

/** False on a narrow phone or with big text: rows then stack what they would otherwise put side by side. */
val LocalRoomy = compositionLocalOf { true }

/** A letter size in dp, for a letter inside a badge that doesn't grow with the text setting. */
val Dp.fixedSp: androidx.compose.ui.unit.TextUnit @Composable get() = with(androidx.compose.ui.platform.LocalDensity.current) { this@fixedSp.toSp() }

/** The arrow at the end of everything that opens. Drawn, so it looks the same in every phone's font. */
@Composable
fun Chevron(color: Color = Palette.Cyan, size: Dp = 14.dp, left: Boolean = false, down: Boolean = false, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = 2.dp.toPx()
        val a = this.size.width * 0.34f; val b = this.size.width * 0.66f
        val t = this.size.height * 0.18f; val m = this.size.height / 2; val e = this.size.height * 0.82f
        val p = Path().apply {
            when {
                down -> { moveTo(t, a); lineTo(m, b); lineTo(e, a) }
                left -> { moveTo(b, t); lineTo(a, m); lineTo(b, e) }
                else -> { moveTo(a, t); lineTo(b, m); lineTo(a, e) }
            }
        }
        drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Tappable, with the app's one answer to a touch. [does] is what a screen reader says a tap will do. */
fun Modifier.tap(does: String?, enabled: Boolean = true, corner: Dp = 12.dp, press: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && press) 0.98f else 1f, tween(110), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(corner))
        .clickable(source, LocalIndication.current, enabled = enabled, onClickLabel = does, role = role) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

/** A row that opens something: its content, then the arrow. With no [onClick] it is plain content with no arrow. */
@Composable
fun OpenRow(does: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier, vertical: Dp = 10.dp, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.tap(does, onClick = onClick) else Modifier)
            .defaultMinSize(minHeight = 48.dp).padding(vertical = vertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        if (onClick != null) { Spacer(Modifier.width(8.dp)); Chevron() }
    }
}

/** A button small enough to sit at the end of a line, such as Change, See all or Block. */
@Composable
fun SmallButton(text: String, color: Color = Palette.Cyan, modifier: Modifier = Modifier, opens: Boolean = false, enabled: Boolean = true, does: String? = null, onClick: () -> Unit) {
    val c = if (enabled) color else Palette.Muted
    Row(
        modifier.tap(does, enabled, corner = 11.dp, onClick = onClick)
            .background(c.copy(alpha = if (enabled) 0.12f else 0.04f))
            .border(1.dp, c.copy(alpha = if (enabled) 0.55f else 0.2f), RoundedCornerShape(11.dp))
            .defaultMinSize(minHeight = 38.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = if (enabled) words(color) else c.copy(alpha = 0.6f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        if (opens) { Spacer(Modifier.width(5.dp)); Chevron(c, 11.dp) }
    }
}

/** The way back, the same round button on every page that has one. */
@Composable
fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp).tap("Go back", corner = 22.dp, onClick = onBack)
            .background(Palette.Cyan.copy(alpha = 0.12f)).border(1.dp, Palette.Cyan.copy(alpha = 0.45f), CircleShape)
            .semantics { contentDescription = "Back" },
        contentAlignment = Alignment.Center,
    ) { Chevron(size = 20.dp, left = true) }
}

/** Buttons side by side that move to the next line when they don't fit: long words, big text or a narrow phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Buttons(modifier: Modifier = Modifier, gap: Dp = 8.dp, content: @Composable () -> Unit) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) { content() }
}

/** Shown under a list cut to its first rows: "Show all 23 apps", and back again. Nothing when it all fits. */
@Composable
fun ShowAll(total: Int, first: Int, what: String, all: Boolean, onChange: (Boolean) -> Unit) {
    if (total <= first) return
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        SmallButton(if (all) "Show fewer" else "Show all $total $what", modifier = Modifier.fillMaxWidth()) { onChange(!all) }
    }
}

/** One line of text that gets smaller until it fits, so a big number is never cut. */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, smallest: Float = 11f) {
    // As tall as the full size would be, so numbers side by side stay on one line when one of them shrinks.
    val tall = with(androidx.compose.ui.platform.LocalDensity.current) { (style.fontSize * 1.25f).toDp() }
    BoxWithConstraints(modifier.defaultMinSize(minHeight = tall), contentAlignment = Alignment.CenterStart) {
        val measurer = rememberTextMeasurer()
        val room = constraints.maxWidth
        // The smallest size is what the eye gets, so big text can still shrink that far before anything is cut.
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val fits = remember(text, style, room) { fittingSize(text, style, room, smallest / scale, measurer) }
        Text(text, style = style.copy(fontSize = fits.sp), maxLines = 1, softWrap = false)
    }
}

/** 0 to 1 once, when [key] first appears or changes: for a chart or dial drawing itself in. Then nothing runs. */
@Composable
fun drawIn(key: Any?, ms: Int = 450): Float {
    val a = remember { Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(key) { a.snapTo(0f); a.animateTo(1f, tween(ms)) }
    return a.value
}

/** A few choices that share one row, all in sight at once: Today, Week, Month… */
@Composable
fun <T> Segments(options: List<T>, picked: T, name: (T) -> String, modifier: Modifier = Modifier, does: String? = null, onPick: (T) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val gap = 3.dp; val side = 3.dp
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // One size for all of them: the largest at which the longest name fits its place.
        val measurer = rememberTextMeasurer()
        val base = TextStyle(fontFamily = androidx.compose.material3.LocalTextStyle.current.fontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        val names = options.map(name)
        val room = with(androidx.compose.ui.platform.LocalDensity.current) { ((maxWidth - side * 2 - gap * (options.size - 1)) / options.size - side * 2).roundToPx() }
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        fun fit(all: List<String>) = all.minOf { fittingSize(it, base, room, 8f / scale, measurer) }
        val oneLine = remember(names, room, base, scale) { fit(names) }
        // When one line would make the names small, or smaller than the person asked for, they take two.
        val wrap = oneLine < 11f && names.any { ' ' in it }
        val size = if (wrap) remember(names, room, base, scale) { fit(names.flatMap { it.split(' ') }) } else oneLine
        Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).clip(shape).background(Palette.Glass).border(1.dp, Palette.Muted.copy(alpha = 0.35f), shape).padding(side), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (o in options) {
                val on = o == picked
                val fill by androidx.compose.animation.animateColorAsState(if (on) Palette.Cyan.copy(alpha = 0.20f) else Color.Transparent, tween(160), label = "segment")
                Box(
                    Modifier.weight(1f).fillMaxHeight().tap(does, corner = 11.dp, role = Role.Tab) { onPick(o) }.semantics { selected = on }
                        .background(fill).then(if (on) Modifier.border(1.dp, Palette.Cyan.copy(alpha = 0.7f), RoundedCornerShape(11.dp)) else Modifier)
                        .defaultMinSize(minHeight = 40.dp).padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name(o), style = base.copy(fontSize = size.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) Palette.Cyan else Palette.Text.copy(alpha = 0.85f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = (size * 1.2f).sp), maxLines = if (wrap) 3 else 1, softWrap = wrap)
                }
            }
        }
    }
}

private fun fittingSize(text: String, style: TextStyle, room: Int, smallest: Float, measurer: androidx.compose.ui.text.TextMeasurer): Float {
    var size = style.fontSize.value
    while (size > smallest && measurer.measure(text, style.copy(fontSize = size.sp), maxLines = 1, softWrap = false, constraints = Constraints()).size.width > room) size -= 0.5f
    return size
}
