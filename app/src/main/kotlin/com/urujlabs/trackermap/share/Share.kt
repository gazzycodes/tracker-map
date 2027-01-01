package com.urujlabs.trackermap.share

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.core.insight.Receipt
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.vpn.PcapCapture
import androidx.compose.ui.graphics.toArgb
import com.urujlabs.trackermap.ui.theme.Colors
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.colorsFor
import java.io.File

/** Builds the shareable receipt card and the CSV / PCAP exports, and hands them to Android's share sheet. */
object Share {
    private const val W = 1080
    /** 9:16, the shape of a phone screen and of stories, so the card fills the viewer with no bands. */
    private const val H = 1920
    private const val PAD = 110f

    fun receiptBitmap(r: Receipt, colors: Colors = colorsFor(Palette.look)): Bitmap {
        val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val sans = if (colors.mono) mono else Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fun p(size: Float, color: Int, tf: Typeface = sans, align: Paint.Align = Paint.Align.LEFT) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = tf; textAlign = align }
        // The card wears the look the app has.
        val cyan = colors.cyan.toArgb(); val amber = colors.amber.toArgb(); val magenta = colors.magenta.toArgb()
        val dim = colors.muted.toArgb(); val white = colors.text.toArgb()
        val inner = W - 2 * PAD
        val nf = java.text.NumberFormat.getIntegerInstance()

        // Lay everything out first as rows, then centre the block on the card, so short and long days both look right.
        val rows = ArrayList<(Canvas, Float) -> Float>()
        rows += { c, y -> c.drawText("MY PHONE'S DAY", PAD, y + 34, p(34f, dim, mono)); 60f }
        rows += { c, y -> c.drawText(fit(r.dateLabel, p(46f, white), inner), PAD, y + 46, p(46f, white)); 100f }
        val head = p(54f, white)
        val headLines = wrap(r.headline, head, inner)
        rows += { c, y -> headLines.forEachIndexed { i, l -> c.drawText(l, PAD, y + 54 + i * 70, head) }; headLines.size * 70f + 50 }
        val stats = listOf(
            Triple(nf.format(r.connections), "connections", cyan),
            Triple(nf.format(r.trackerConnections), "to trackers", amber),
            Triple(nf.format(r.blocked), "blocked", magenta),
            Triple("${r.phoneScore}", "privacy score", cyan),
        )
        val colW = inner / 2 - 44
        rows += { c, y ->
            for ((i, s) in stats.withIndex()) {
                val x = PAD + (i % 2) * (inner / 2)
                val yy = y + (i / 2) * 200f
                c.drawText(s.first, x, yy + 96, shrinkToFit(s.first, p(104f, s.third, mono), colW))
                c.drawText(s.second.uppercase(), x, yy + 146, p(30f, dim, mono))
            }
            420f
        }
        if (r.topCompanies.isNotEmpty()) {
            rows += { c, y -> c.drawText("MOST CONTACTED", PAD, y + 30, p(30f, dim, mono)); 64f }
            for (co in r.topCompanies.take(4)) rows += { c, y ->
                val num = nf.format(co.value)
                val numPaint = p(42f, cyan, mono, Paint.Align.RIGHT)
                val nameRoom = inner - numPaint.measureText(num) - 40
                c.drawText(fit(co.name, p(42f, white), nameRoom), PAD, y + 42, p(42f, white))
                c.drawText(num, W - PAD, y + 42, numPaint)
                62f
            }
        }
        r.topTrackerApp?.let { app -> rows += { c, y ->
            val t = p(38f, amber); c.drawText(fit("Most tracked app: ${app.name}", t, inner), PAD, y + 30 + 38, t); 84f
        } }
        if (r.nightConnections > 0) rows += { c, y ->
            val t = p(38f, magenta); c.drawText(fit("${nf.format(r.nightConnections)} connections while I slept", t, inner), PAD, y + 38, t); 60f
        }
        val footer = 140f
        // Measure on a throwaway canvas, then size the card: never shorter than 9:16, taller only if a day needs it.
        val probe = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        var total = 0f; for (row in rows) total += row(probe, -10_000f)
        val height = maxOf(H, (total + footer + 2 * PAD + 120).toInt())

        val bmp = Bitmap.createBitmap(W, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // The card fills the whole picture, edge to edge, so chat apps show no dark frame around it.
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, height.toFloat(), colors.cardTop.toArgb(), colors.cardBottom.toArgb(), Shader.TileMode.CLAMP) })
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), height.toFloat(), colors.cyan.copy(alpha = if (colors.light) 0.08f else 0.2f).toArgb(), colors.magenta.copy(alpha = if (colors.light) 0.05f else 0.13f).toArgb(), Shader.TileMode.CLAMP) })
        var y = maxOf(PAD + 40, (height - footer - total) / 2)
        for (row in rows) y += row(c, y)
        // The name sits on its own line at the bottom, always below the content.
        c.drawText("Tracker Map", PAD, height - PAD, p(36f, cyan, mono))
        c.drawText("See what your apps talk to", W - PAD, height - PAD, p(28f, dim, sans, Paint.Align.RIGHT))
        return bmp
    }

    /** Splits text into lines that fit [width], measured with the same paint it's drawn with. */
    private fun wrap(text: String, paint: Paint, width: Float): List<String> {
        val lines = ArrayList<String>(); var line = ""
        for (w in text.split(' ')) {
            val t = if (line.isEmpty()) w else "$line $w"
            if (paint.measureText(t) > width && line.isNotEmpty()) { lines += line; line = w } else line = t
        }
        if (line.isNotEmpty()) lines += line
        return lines.map { fit(it, paint, width) }
    }

    /** Shortens one line with an ellipsis if it's wider than [width] (a very long name, say). */
    private fun fit(text: String, paint: Paint, width: Float): String {
        if (paint.measureText(text) <= width) return text
        var t = text
        while (t.isNotEmpty() && paint.measureText("$t…") > width) t = t.dropLast(1)
        return "${t.trimEnd()}…"
    }

    /** Makes a big number smaller until it fits its column. */
    private fun shrinkToFit(text: String, paint: Paint, width: Float): Paint {
        while (paint.measureText(text) > width && paint.textSize > 40f) paint.textSize -= 4f
        return paint
    }

    fun shareReceipt(context: Context, r: Receipt) {
        val f = File(PcapCapture.dir(context), "receipt.png")
        f.outputStream().use { receiptBitmap(r).compress(Bitmap.CompressFormat.PNG, 100, it) }
        send(context, f, "image/png", r.asText())
    }

    /** Writes the CSV (can be large: run it off the main thread). [each] hands over the connections one by one. Returns the file and how many. */
    fun writeCsv(context: Context, appLabel: (String?) -> String, each: ((Flow) -> Unit) -> Unit): Pair<File, Int> {
        val f = File(PcapCapture.dir(context), "trackermap-connections.csv")
        var n = 0
        f.bufferedWriter().use { w ->
            w.write(com.urujlabs.trackermap.core.util.HistoryCsv.HEADER + "\n")
            fun q(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"").replace('\n', ' ').replace('\r', ' ') + "\""
            each { x ->
                w.write("${x.startMs},${q(appLabel(x.packageName))},${q(x.packageName)},${q(x.host)},${x.ip},${x.port},${q(x.owner)},${x.countryCode ?: ""}," +
                    "${x.isTracker},${x.category ?: ""},${x.bytesUp},${x.bytesDown},${x.screenOn},${x.net},${x.blocked}\n")
                n++
            }
        }
        return f to n
    }

    fun writeCsv(context: Context, flows: List<Flow>, appLabel: (String?) -> String): File = writeCsv(context, appLabel) { flows.forEach(it) }.first

    /** Opens the share sheet for a CSV made by [writeCsv]. */
    fun shareCsv(context: Context, f: File, rows: Int) = send(context, f, "text/csv", "Tracker Map connections (${Format.plural(rows, "row")})")

    fun sharePcaps(context: Context): Boolean {
        val f = PcapCapture.dir(context).listFiles { x -> x.name.endsWith(".pcap") }?.maxByOrNull { it.lastModified() } ?: return false
        send(context, f, "application/vnd.tcpdump.pcap", f.name)
        return true
    }

    private fun send(context: Context, f: File, mime: String, text: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // This app takes files too, but sending its own file to itself makes no sense.
        val chooser = Intent.createChooser(i, "Share").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, "com.urujlabs.trackermap.BringFiles")))
        context.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
