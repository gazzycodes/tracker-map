package com.urujlabs.trackermap.lan

import com.urujlabs.trackermap.Graph
import com.urujlabs.trackermap.core.insight.Format
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * The desktop dashboard: a tiny web page served on the home Wi-Fi so a laptop can watch the live
 * feed on a big screen. Off by default. Every request must carry the random key shown in the app,
 * and only private (home network) addresses are answered.
 */
class LanServer(private val graph: Graph, private val port: Int = PORT) {
    private var server: ServerSocket? = null
    @Volatile private var running = false
    val key: String = graph.settings.now.desktopPin.ifBlank { newKey().also { k -> graph.settings.update { it.copy(desktopPin = k) } } }

    fun start() {
        val ss = ServerSocket(port, 8, InetAddress.getByName("0.0.0.0"))
        server = ss
        running = true
        thread(name = "lan-server", isDaemon = true) {
            while (running) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(s) }; runCatching { s.close() } }
            }
        }
    }

    fun stop() { running = false; runCatching { server?.close() } }

    private fun handle(s: Socket) {
        s.soTimeout = 5_000
        val remote = s.inetAddress
        if (!(remote.isSiteLocalAddress || remote.isLinkLocalAddress || remote.isLoopbackAddress)) return
        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
        val line = reader.readLine() ?: return
        while (true) { val h = reader.readLine() ?: break; if (h.isEmpty()) break }
        val path = line.split(' ').getOrNull(1) ?: "/"
        val q = path.substringAfter('?', "")
        val given = q.split('&').firstOrNull { it.startsWith("key=") }?.substringAfter('=')
        val out = s.getOutputStream()
        if (given != key) { respond(out, 403, "text/plain", "Open the address shown in the Tracker Map app."); return }
        when (path.substringBefore('?')) {
            "/" -> respond(out, 200, "text/html; charset=utf-8", PAGE)
            "/api/live" -> respond(out, 200, "application/json", liveJson())
            else -> respond(out, 404, "text/plain", "Not found")
        }
    }

    private fun liveJson(): String {
        val snap = graph.live.snapshot.value
        val t = snap.today
        fun q(x: String) = "\"" + x.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val feed = snap.feed.take(60).joinToString(",", "[", "]") { e ->
            "{\"at\":${e.atMs},\"app\":${q(e.appLabel)},\"dest\":${q(e.destination)},\"owner\":${q(e.owner)},\"flag\":${q(e.flag)}," +
                "\"country\":${q(e.countryName)},\"tone\":${q(e.tone.name)},\"tracker\":${e.isTracker},\"blocked\":${e.blocked}}"
        }
        return "{\"status\":${q(snap.status.name)},\"connections\":${t.connections},\"trackers\":${t.trackers},\"blocked\":${t.blocked}," +
            "\"companies\":${t.companies.size},\"countries\":${t.countries.size},\"bytes\":${q(Format.bytes(t.bytes))}," +
            "\"up\":${snap.upRate},\"down\":${snap.downRate},\"feed\":$feed}"
    }

    private fun respond(out: java.io.OutputStream, code: Int, type: String, body: String) {
        val b = body.toByteArray()
        val status = when (code) { 200 -> "OK"; 403 -> "Forbidden"; else -> "Not Found" }
        out.write("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(b); out.flush()
    }

    /** The address to type on the laptop, or null when the phone has no home-network address. */
    fun address(): String? = addressFor(key, port)

    companion object {
        const val PORT = 8787

        /** The address to type on the laptop, or null when the phone has no home-network address. */
        fun addressFor(key: String, port: Int = PORT): String? {
        val ip = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun") }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress } ?: return null
        return "http://${ip.hostAddress}:$port/?key=$key"
        }

        private fun newKey(): String {
            val chars = "abcdefghjkmnpqrstuvwxyz23456789"
            val r = SecureRandom()
            return (1..10).map { chars[r.nextInt(chars.length)] }.joinToString("")
        }

        private val PAGE = """<!doctype html><html><head><meta charset="utf-8"><title>Tracker Map</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
body{margin:0;background:#05070b;color:#d8f6ff;font:15px/1.4 system-ui,sans-serif}
header{display:flex;gap:28px;padding:24px 32px;border-bottom:1px solid #12303a}
.n{font:600 34px ui-monospace,monospace;color:#2ee6f0}.l{font-size:12px;color:#6b8a93;text-transform:uppercase;letter-spacing:.1em}
ul{list-style:none;margin:0;padding:12px 32px}li{padding:8px 0;border-bottom:1px solid #0d1d24;display:flex;gap:12px}
.t{color:#6b8a93;font:12px ui-monospace,monospace;width:70px}.NEW{color:#ffb02e}.RISKY{color:#ff3da8}.BLOCKED{color:#55656b;text-decoration:line-through}
</style></head><body><header id="h"></header><ul id="f"></ul>
<script>
const key=new URLSearchParams(location.search).get('key');
function stat(n,l){return '<div><div class="n">'+n+'</div><div class="l">'+l+'</div></div>'}
function esc(s){return s.replace(/[&<>]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;'}[c]))}
async function tick(){try{const r=await fetch('/api/live?key='+key);const d=await r.json();
document.getElementById('h').innerHTML=stat(d.connections,'connections today')+stat(d.trackers,'to trackers')+stat(d.blocked,'blocked')+stat(d.companies,'companies')+stat(d.countries,'countries')+stat(d.bytes,'data');
document.getElementById('f').innerHTML=d.feed.map(e=>'<li class="'+e.tone+'"><span class="t">'+new Date(e.at).toLocaleTimeString()+'</span><span>'+e.flag+' <b>'+esc(e.app)+'</b> → '+esc(e.dest)+' <span class="t" style="width:auto">'+esc(e.owner)+'</span></span></li>').join('');
}catch(e){}setTimeout(tick,1500)}tick();
</script></body></html>"""
    }
}
