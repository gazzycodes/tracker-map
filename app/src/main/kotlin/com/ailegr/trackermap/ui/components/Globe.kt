package com.ailegr.trackermap.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.ailegr.trackermap.ui.model.Arc
import com.ailegr.trackermap.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A dotted globe that turns slowly, with a glowing arc from home to every country the phone is
 * talking to. Arc brightness follows how much traffic went there in the last minute.
 */
@Composable
fun Globe(
    landLat: FloatArray,
    landLon: FloatArray,
    arcs: List<Arc>,
    homeLat: Double,
    homeLon: Double,
    modifier: Modifier = Modifier,
    spin: Boolean = true,
) {
    val t = rememberInfiniteTransition(label = "globe")
    val turn by t.animateFloat(0f, 360f, infiniteRepeatable(tween(90_000, easing = LinearEasing)), label = "turn")
    val flow by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart), label = "flow")
    // Land dots in radians, computed once.
    val pts = remember(landLat, landLon) { DoubleArray(landLat.size * 2) { i -> Math.toRadians((if (i % 2 == 0) landLat[i / 2] else landLon[i / 2]).toDouble()) } }

    Canvas(modifier) {
        val r = size.minDimension / 2f * 0.92f
        val c = Offset(size.width / 2, size.height / 2)
        // Keep home in view: the globe swings ±35° around it instead of spinning all the way.
        val lon0 = Math.toRadians(homeLon + if (spin) 35 * sin(turn / 180.0 * PI) else 0.0)
        val lat0 = Math.toRadians(homeLat.coerceIn(-50.0, 50.0) * 0.6)
        val proj = Projection(c, r, lat0, lon0)

        // Atmosphere and disc.
        drawCircle(Brush.radialGradient(listOf(Palette.Cyan.copy(alpha = 0.10f), Color.Transparent), c, r * 1.25f), r * 1.25f, c)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF0C1A22), Palette.Void), Offset(c.x - r * 0.3f, c.y - r * 0.35f), r * 1.4f), r, c)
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
            drawPoints(list, PointMode.Points, Palette.Cyan.copy(alpha = 0.18f + 0.22f * b), strokeWidth = dot, cap = StrokeCap.Round)
        }

        // Arcs from home.
        val hLat = Math.toRadians(homeLat)
        val hLon = Math.toRadians(homeLon)
        for (a in arcs) drawArcTo(proj, hLat, hLon, Math.toRadians(a.lat), Math.toRadians(a.lon), Palette.tone(a.tone), a.weight, flow)

        proj.project(hLat, hLon)?.let { home ->
            drawCircle(Palette.Cyan.copy(alpha = 0.25f), dot * 5, home)
            drawCircle(Palette.Cyan, dot * 2, home)
        }
    }
}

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
        drawCircle(Color.White.copy(alpha = alpha), 2.2f, it)
    }
    p.project(lat2, lon2)?.let { drawCircle(color.copy(alpha = alpha), 3.5f, it) }
}

private fun vec(lat: Double, lon: Double) = doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
