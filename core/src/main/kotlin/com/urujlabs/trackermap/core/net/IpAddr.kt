package com.urujlabs.trackermap.core.net

import java.net.InetAddress

/**
 * An IPv4 (4 bytes) or IPv6 (16 bytes) address with value semantics, so it can be used as a map key.
 * We avoid InetAddress in hot paths because constructing one can trigger reverse lookups on some JVMs.
 */
class IpAddr(val bytes: ByteArray) : Comparable<IpAddr> {
    init {
        require(bytes.size == 4 || bytes.size == 16) { "bad address length ${bytes.size}" }
    }

    val isV4: Boolean get() = bytes.size == 4
    val isV6: Boolean get() = bytes.size == 16

    private val hash = bytes.contentHashCode()

    override fun equals(other: Any?): Boolean = other is IpAddr && other.hash == hash && other.bytes.contentEquals(bytes)
    override fun hashCode(): Int = hash

    override fun compareTo(other: IpAddr): Int {
        if (bytes.size != other.bytes.size) return bytes.size - other.bytes.size
        for (i in bytes.indices) {
            val c = (bytes[i].toInt() and 0xff) - (other.bytes[i].toInt() and 0xff)
            if (c != 0) return c
        }
        return 0
    }

    fun toInet(): InetAddress = InetAddress.getByAddress(bytes)

    /** IPv4 as an unsigned 32-bit value in a Long. */
    fun v4AsLong(): Long {
        check(isV4)
        return ((bytes[0].toLong() and 0xff) shl 24) or ((bytes[1].toLong() and 0xff) shl 16) or
            ((bytes[2].toLong() and 0xff) shl 8) or (bytes[3].toLong() and 0xff)
    }

    /** Upper 64 bits of an IPv6 address (the routing prefix), as a signed Long. */
    fun v6High64(): Long {
        check(isV6)
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (bytes[i].toLong() and 0xff)
        return v
    }

    /** True for addresses that never leave the device or the local network. */
    val isPrivateOrLocal: Boolean
        get() {
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            return if (isV4) {
                b0 == 10 || b0 == 127 || (b0 == 172 && b1 in 16..31) || (b0 == 192 && b1 == 168) ||
                    (b0 == 169 && b1 == 254) || (b0 == 100 && b1 in 64..127) || b0 >= 224 || b0 == 0
            } else {
                (b0 and 0xfe) == 0xfc || (b0 == 0xfe && (b1 and 0xc0) == 0x80) || b0 == 0xff ||
                    bytes.all { it == 0.toByte() } || (bytes.take(15).all { it == 0.toByte() } && bytes[15] == 1.toByte())
            }
        }

    override fun toString(): String = if (isV4) {
        bytes.joinToString(".") { (it.toInt() and 0xff).toString() }
    } else {
        // Compressed RFC 5952 form.
        val groups = IntArray(8) { ((bytes[it * 2].toInt() and 0xff) shl 8) or (bytes[it * 2 + 1].toInt() and 0xff) }
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (groups[i] == 0) {
                var j = i
                while (j < 8 && groups[j] == 0) j++
                if (j - i > bestLen && j - i > 1) { bestStart = i; bestLen = j - i }
                i = j
            } else i++
        }
        val sb = StringBuilder()
        i = 0
        while (i < 8) {
            if (i == bestStart) {
                sb.append("::")
                i += bestLen
                continue
            }
            if (sb.isNotEmpty() && !sb.endsWith(":")) sb.append(':')
            sb.append(Integer.toHexString(groups[i]))
            i++
        }
        sb.toString()
    }

    companion object {
        fun of(inet: InetAddress) = IpAddr(inet.address)

        /** Parses dotted IPv4 or literal IPv6 without any DNS lookup. Returns null when it isn't a literal. */
        fun parse(text: String): IpAddr? {
            if (text.isEmpty()) return null
            if (text.contains(':')) {
                return try {
                    // getByName on a literal never resolves.
                    IpAddr(InetAddress.getByName(text).address)
                } catch (_: Exception) {
                    null
                }
            }
            val parts = text.split('.')
            if (parts.size != 4) return null
            val out = ByteArray(4)
            for (i in 0 until 4) {
                val n = parts[i].toIntOrNull() ?: return null
                if (n !in 0..255) return null
                out[i] = n.toByte()
            }
            return IpAddr(out)
        }

        fun fromV4Long(v: Long) = IpAddr(
            byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        )
    }
}
