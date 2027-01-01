package com.urujlabs.trackermap.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.urujlabs.trackermap.ui.model.Arc
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.Type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A dotted globe with a glowing arc from home to every country the phone is talking to; arc brightness follows how
 * much went there in the last minute. Drag it sideways to turn it.
 *
 * It moves only when that says something, so an open screen doesn't keep the phone drawing:
 *  - a dot runs along an arc once when an app has just connected there;
 *  - the globe turns slowly for [TURN_MS] after it appears, then rests.
 * Nothing moves while monitoring is off ([live] false), when the phone asks for less motion ([LocalMotion]), once it is
 * scrolled out of view, or while the app isn't on screen (withFrameMillis waits for a frame that never comes).
 */
@Composable
fun Globe(
    landLat: FloatArray,
    landLon: FloatArray,
    arcs: List<Arc>,
    homeLat: Double,
    homeLon: Double,
    modifier: Modifier = Modifier,
    live: Boolean = true,
    /** Says that it can be turned, until it has been. */
    hint: Boolean = false,
) {
    var turned by rememberSaveable { mutableStateOf(false) }
    val moves = LocalMotion.current && live
    var phase by remember { mutableFloatStateOf(0f) }
    var dragged by rememberSaveable { mutableFloatStateOf(0f) }
    // Where along its arc the running dot is, and which countries it is running to.
    var flow by remember { mutableFloatStateOf(-1f) }
    var running by remember { mutableStateOf(emptySet<String>()) }
    // Land dots in radians, computed once.
    val pts = remember(landLat, landLon) { DoubleArray(landLat.size * 2) { i -> Math.toRadians((if (i % 2 == 0) landLat[i / 2] else landLon[i / 2]).toDouble()) } }

    if (moves) LaunchedEffect(Unit) {
        // 15 steps a second: at this speed each step is under a pixel, so more frames would look the same and cost more.
        val started = withFrameMillis { it }
        var last = started
        while (true) {
            delay(66)
            val now = withFrameMillis { it }
            val left = TURN_MS - (now - started)
            if (left <= 0) break
            // Slows to a stop over the last three seconds instead of halting.
            phase += (now - last).coerceAtMost(200) / 90_000f * 360f * (left / 3_000f).coerceAtMost(1f)
            last = now
        }
    }
    val weights = remember { HashMap<String, Float>() }
    val fresh = remember { MutableSharedFlow<Set<String>>(replay = 0, extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    LaunchedEffect(arcs) {
        val risen = arcs.filter { it.weight > (weights[it.countryCode] ?: 0f) }.map { it.countryCode }.toSet()
        weights.clear(); arcs.associateTo(weights) { it.countryCode to it.weight }
        if (risen.isNotEmpty()) fresh.emit(risen)
    }
    if (moves) LaunchedEffect(Unit) {
        try {
            fresh.collect { to ->
                running = to
                val started = withFrameMillis { it }
                while (true) {
                    val f = (withFrameMillis { it } - started) / RUN_MS.toFloat()
                    if (f >= 1f) break
                    flow = f
                    delay(25)
                }
                flow = -1f
                delay(REST_MS) // on a busy phone, a breath between runs
            }
        } finally { flow = -1f }
    }

    fun lon0() = Math.toRadians(homeLon + 35 * sin(phase / 180.0 * PI) - dragged)
    val lat0 = Math.toRadians(homeLat.coerceIn(-50.0, 50.0) * 0.6)

    Box(
        modifier
            .pointerInput(Unit) { detectHorizontalDragGestures { change, dx -> change.consume(); turned = true; dragged = (dragged + dx / size.width * 150f) % 360f } }
            .semantics { contentDescription = if (arcs.isEmpty()) "Globe" else "Globe with lines to ${arcs.size} places your apps just reached" },
    ) {
        // The land and the lines are separate drawings, each kept until it changes: a dot running along a line doesn't
        // make the thousands of land dots draw again.
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val r = size.minDimension / 2f * 0.92f
            val c = Offset(size.width / 2, size.height / 2)
            val proj = Projection(c, r, lat0, lon0())

            // Atmosphere and disc.
            drawCircle(Brush.radialGradient(listOf(Palette.Cyan.copy(alpha = 0.10f), Color.Transparent), c, r * 1.25f), r * 1.25f, c)
            drawCircle(Brush.radialGradient(listOf(Palette.Globe, if (Palette.isLight) Palette.CardBottom else Palette.Void), Offset(c.x - r * 0.3f, c.y - r * 0.35f), r * 1.4f), r, c)
            drawCircle(Palette.Cyan.copy(alpha = 0.25f), r, c, style = Stroke(1f))

            // Land, in three brightness bands so it reads as a sphere.
            val bands = Array(3) { ArrayList<Offset>(pts.size / 6) }
            var i = 0
            while (i < pts.size) {
                val o = proj.project(pts[i], pts[i + 1])
                if (o != null) bands[if (proj.depth > 0.66) 2 else if (proj.depth > 0.33) 1 else 0].add(o)
                i += 2
            }
            val dot = (r / 150f).coerceIn(1.2f, 3f)
            bands.forEachIndexed { b, list ->
                drawPoints(list, PointMode.Points, Palette.Cyan.copy(alpha = (if (Palette.isLight) 0.28f else 0.18f) + 0.22f * b), strokeWidth = dot, cap = StrokeCap.Round)
            }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val r = size.minDimension / 2f * 0.92f
            val c = Offset(size.width / 2, size.height / 2)
            val proj = Projection(c, r, lat0, lon0())
            val dot = (r / 150f).coerceIn(1.2f, 3f)
            val hLat = Math.toRadians(homeLat)
            val hLon = Math.toRadians(homeLon)
            for (a in arcs) drawArcTo(proj, hLat, hLon, Math.toRadians(a.lat), Math.toRadians(a.lon), Palette.tone(a.tone), a.weight, if (a.countryCode in running) flow else -1f)

            proj.project(hLat, hLon)?.let { home ->
                drawCircle(Palette.Cyan.copy(alpha = 0.25f), dot * 5, home)
                drawCircle(Palette.Cyan, dot * 2, home)
            }
        }
        if (hint && !turned) Row(Modifier.align(Alignment.BottomCenter), verticalAlignment = Alignment.CenterVertically) {
            Chevron(Palette.Muted, 10.dp, left = true)
            Text(" Drag to turn ", style = Type.Label.copy(letterSpacing = 0.sp))
            Chevron(Palette.Muted, 10.dp)
        }
    }
}

/** How long the globe turns after it appears, how long a dot takes along its arc, and the rest between runs. */
private const val TURN_MS = 20_000L
private const val RUN_MS = 1_300L
private const val REST_MS = 2_700L

private class Projection(val c: Offset, val r: Float, lat0: Double, val lon0: Double) {
    private val sinLat0 = sin(lat0)
    private val cosLat0 = cos(lat0)
    /** Cosine of the angle from the centre of the view of the last projected point (0 at the edge, 1 facing us). */
    var depth = 0.0

    fun project(lat: Double, lon: Double, alt: Double = 1.0): Offset? {
        val cl = cos(lat)
        val d = lon - lon0
        val cosc = sinLat0 * sin(lat) + cosLat0 * cl * cos(d)
        depth = cosc
        if (cosc < -0.05 && alt <= 1.0) return null
        val x = cl * sin(d) * alt
        val y = (cosLat0 * sin(lat) - sinLat0 * cl * cos(d)) * alt
        // Points lifted above the surface stay visible just past the limb, never far outside it.
        if (cosc < 0 && (sqrt(x * x + y * y) < 1.0 || cosc < -0.3)) return null
        return Offset(c.x + (x * r).toFloat(), c.y - (y * r).toFloat())
    }
}

private fun DrawScope.drawArcTo(p: Projection, lat1: Double, lon1: Double, lat2: Double, lon2: Double, color: Color, weight: Float, flow: Float) {
    // Great-circle interpolation between the two points, lifted in the middle.
    val a = vec(lat1, lon1)
    val b = vec(lat2, lon2)
    val dot = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0)
    val omega = acos(dot)
    if (omega < 0.02) return
    val steps = 40
    val path = Path()
    var started = false
    var head: Offset? = null
    val lift = 0.03 + 0.10 * (omega / PI)
    for (s in 0..steps) {
        val f = s.toDouble() / steps
        val k1 = sin((1 - f) * omega) / sin(omega)
        val k2 = sin(f * omega) / sin(omega)
        val x = k1 * a[0] + k2 * b[0]
        val y = k1 * a[1] + k2 * b[1]
        val z = k1 * a[2] + k2 * b[2]
        val lat = kotlin.math.asin(z.coerceIn(-1.0, 1.0))
        val lon = kotlin.math.atan2(y, x)
        val o = p.project(lat, lon, 1.0 + lift * sin(PI * f))
        if (o == null) { started = false; continue }
        if (!started) { path.moveTo(o.x, o.y); started = true } else path.lineTo(o.x, o.y)
        if (kotlin.math.abs(f - flow) < 0.5 / steps) head = o
    }
    val alpha = (0.25f + 0.75f * weight).coerceIn(0f, 1f)
    drawPath(path, color.copy(alpha = alpha * 0.35f), style = Stroke(width = 6f, cap = StrokeCap.Round))
    drawPath(path, color.copy(alpha = alpha), style = Stroke(width = 1.6f, cap = StrokeCap.Round))
    head?.let {
        drawCircle(color.copy(alpha = alpha * 0.4f), 7f, it)
        drawCircle((if (Palette.isLight) color else Color.White).copy(alpha = alpha), 2.6f, it)
    }
    p.project(lat2, lon2)?.let { drawCircle(color.copy(alpha = alpha), 3.5f, it) }
}

private fun vec(lat: Double, lon: Double) = doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
