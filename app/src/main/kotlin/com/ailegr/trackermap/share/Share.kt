package com.ailegr.trackermap.share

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
import com.ailegr.trackermap.core.insight.Format
import com.ailegr.trackermap.core.insight.Receipt
import com.ailegr.trackermap.core.model.Flow
import com.ailegr.trackermap.vpn.PcapCapture
import java.io.File

/** Builds the shareable receipt card and the CSV / PCAP exports, and hands them to Android's share sheet. */
object Share {
    private const val W = 1080
    private const val H = 1350

    fun receiptBitmap(r: Receipt): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF05070B.toInt())
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), 0x332EE6F0, 0x22FF3DA8, Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(RectF(48f, 48f, W - 48f, H - 48f), 56f, 56f, glow)
        val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val sans = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fun p(size: Float, color: Int, tf: Typeface = sans) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = tf }
        val cyan = 0xFF2EE6F0.toInt(); val amber = 0xFFFFB02E.toInt(); val magenta = 0xFFFF3DA8.toInt()
        val dim = 0xFF6B8A93.toInt(); val white = 0xFFE8FBFF.toInt()

        var y = 170f
        c.drawText("MY PHONE'S DAY", 110f, y, p(34f, dim, mono)); y += 60
        c.drawText(r.dateLabel, 110f, y, p(46f, white)); y += 90
        wrap(r.headline, 46f, W - 220).forEach { c.drawText(it, 110f, y, p(52f, white)); y += 66 }
        y += 40
        val stats = listOf(
            Triple(r.connections.toString(), "connections", cyan),
            Triple(r.trackerConnections.toString(), "to trackers", amber),
            Triple(r.blocked.toString(), "blocked", magenta),
            Triple("${r.phoneScore}", "privacy score", cyan),
        )
        for ((i, s) in stats.withIndex()) {
            val x = 110f + (i % 2) * 440f
            val yy = y + (i / 2) * 190f
            c.drawText(s.first, x, yy + 90, p(96f, s.third, mono))
            c.drawText(s.second.uppercase(), x, yy + 140, p(28f, dim, mono))
        }
        y += 420
        c.drawText("MOST CONTACTED", 110f, y, p(30f, dim, mono)); y += 56
        for (co in r.topCompanies.take(4)) {
            c.drawText(co.name, 110f, y, p(40f, white)); c.drawText("${co.value}", W - 200f, y, p(40f, cyan, mono)); y += 58
        }
        r.topTrackerApp?.let { y += 20; c.drawText("Most tracked app: ${it.name}", 110f, y, p(36f, amber)); y += 52 }
        if (r.nightConnections > 0) { c.drawText("${r.nightConnections} connections while I slept", 110f, y, p(36f, magenta)); y += 52 }
        c.drawText("Tracker Map", 110f, H - 110f, p(34f, cyan, mono))
        return bmp
    }

    private fun wrap(text: String, size: Float, width: Int): List<String> {
        val paint = Paint().apply { textSize = size }
        val lines = ArrayList<String>(); var line = ""
        for (w in text.split(' ')) {
            val t = if (line.isEmpty()) w else "$line $w"
            if (paint.measureText(t) > width && line.isNotEmpty()) { lines += line; line = w } else line = t
        }
        if (line.isNotEmpty()) lines += line
        return lines
    }

    fun shareReceipt(context: Context, r: Receipt) {
        val f = File(PcapCapture.dir(context), "receipt.png")
        f.outputStream().use { receiptBitmap(r).compress(Bitmap.CompressFormat.PNG, 100, it) }
        send(context, f, "image/png", r.asText())
    }

    /** Writes the CSV (can be large: run it off the main thread). */
    fun writeCsv(context: Context, flows: List<Flow>, appLabel: (String?) -> String): File {
        val f = File(PcapCapture.dir(context), "trackermap-connections.csv")
        f.bufferedWriter().use { w ->
            w.write("time_ms,app,package,destination,ip,port,owner,country,tracker,category,bytes_up,bytes_down,screen_on,network,blocked\n")
            for (x in flows) {
                fun q(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
                w.write("${x.startMs},${q(appLabel(x.packageName))},${q(x.packageName)},${q(x.host)},${x.ip},${x.port},${q(x.owner)},${x.countryCode ?: ""}," +
                    "${x.isTracker},${x.category ?: ""},${x.bytesUp},${x.bytesDown},${x.screenOn},${x.net},${x.blocked}\n")
            }
        }
        return f
    }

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
        context.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
