package com.urujlabs.trackermap.core.proto

/** Result of looking at the first bytes an app sends on a new TCP connection. */
sealed interface SniffResult {
    /** Not enough bytes yet; feed more. */
    data object NeedMore : SniffResult
    /** The stream isn't something we can read a name from. */
    data object Unknown : SniffResult
    /** A host name was found. [encryptedHello] is true when the app uses Encrypted Client Hello, so [host] is only the public front name. */
    data class Host(val host: String, val protocol: String, val encryptedHello: Boolean = false) : SniffResult
}

/** Reads the server name from a TLS ClientHello (SNI) or an HTTP/1 request (Host header). */
object Sniffer {
    const val MAX_BYTES = 16 * 1024

    fun sniff(buf: ByteArray, len: Int): SniffResult {
        if (len <= 0) return SniffResult.NeedMore
        val first = buf[0].toInt() and 0xff
        return when {
            first == 0x16 -> tls(buf, len)
            first in 'A'.code..'Z'.code -> http(buf, len)
            else -> SniffResult.Unknown
        }
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    private fun tls(buf: ByteArray, len: Int): SniffResult {
        // Reassemble handshake bytes across TLS records.
        val hs = java.io.ByteArrayOutputStream()
        var p = 0
        var needed = -1
        while (p + 5 <= len) {
            if (u8(buf, p) != 0x16 || u8(buf, p + 1) != 3) return SniffResult.Unknown
            val recLen = u16(buf, p + 3)
            if (recLen == 0 || recLen > 18432) return SniffResult.Unknown
            val avail = minOf(recLen, len - p - 5)
            hs.write(buf, p + 5, avail)
            if (avail < recLen) break
            p += 5 + recLen
            val h = hs.toByteArray()
            if (needed < 0 && h.size >= 4) {
                if (u8(h, 0) != 1) return SniffResult.Unknown // not ClientHello
                needed = 4 + ((u8(h, 1) shl 16) or (u8(h, 2) shl 8) or u8(h, 3))
            }
            if (needed in 1..h.size) break
        }
        val h = hs.toByteArray()
        if (h.size < 4) return if (len >= MAX_BYTES) SniffResult.Unknown else SniffResult.NeedMore
        if (u8(h, 0) != 1) return SniffResult.Unknown
        val bodyLen = (u8(h, 1) shl 16) or (u8(h, 2) shl 8) or u8(h, 3)
        if (h.size < 4 + bodyLen) return if (len >= MAX_BYTES) SniffResult.Unknown else SniffResult.NeedMore
        return try {
            parseClientHello(h, 4, 4 + bodyLen)
        } catch (_: IndexOutOfBoundsException) {
            SniffResult.Unknown
        }
    }

    private fun parseClientHello(h: ByteArray, start: Int, end: Int): SniffResult {
        var p = start + 2 + 32 // version + random
        p += 1 + u8(h, p) // session id
        p += 2 + u16(h, p) // cipher suites
        p += 1 + u8(h, p) // compression methods
        if (p + 2 > end) return SniffResult.Unknown
        val extEnd = minOf(end, p + 2 + u16(h, p))
        p += 2
        var sni: String? = null
        var ech = false
        var alpnH2 = false
        while (p + 4 <= extEnd) {
            val type = u16(h, p)
            val l = u16(h, p + 2)
            val d = p + 4
            if (d + l > extEnd) break
            when (type) {
                0x0000 -> { // server_name
                    var q = d + 2
                    val listEnd = d + 2 + u16(h, d)
                    while (q + 3 <= listEnd) {
                        val nameType = u8(h, q)
                        val nl = u16(h, q + 1)
                        if (nameType == 0 && q + 3 + nl <= listEnd) {
                            sni = String(h, q + 3, nl, Charsets.US_ASCII).lowercase().trimEnd('.')
                            break
                        }
                        q += 3 + nl
                    }
                }
                0x0010 -> { // ALPN
                    alpnH2 = String(h, d, l, Charsets.ISO_8859_1).contains("h2")
                }
                0xfe0d -> ech = true
            }
            p = d + l
        }
        val host = sni ?: return SniffResult.Unknown
        if (!looksLikeHostname(host)) return SniffResult.Unknown
        return SniffResult.Host(host, if (alpnH2) "TLS/h2" else "TLS", ech)
    }

    private fun http(buf: ByteArray, len: Int): SniffResult {
        val text = String(buf, 0, minOf(len, 4096), Charsets.ISO_8859_1)
        val firstSpace = text.indexOf(' ')
        if (firstSpace !in 3..7) return SniffResult.Unknown
        val method = text.substring(0, firstSpace)
        if (method !in setOf("GET", "POST", "PUT", "HEAD", "DELETE", "OPTIONS", "PATCH", "CONNECT")) return SniffResult.Unknown
        val headersEnd = text.indexOf("\r\n\r\n")
        for (line in text.split("\r\n")) {
            if (line.startsWith("host:", ignoreCase = true)) {
                val host = line.substring(5).trim().substringBefore(':').lowercase()
                return if (looksLikeHostname(host)) SniffResult.Host(host, "HTTP") else SniffResult.Unknown
            }
        }
        return if (headersEnd >= 0 || len >= 4096) SniffResult.Unknown else SniffResult.NeedMore
    }

    fun looksLikeHostname(s: String): Boolean =
        s.length in 1..253 && s.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' } && s.contains('.')
}
