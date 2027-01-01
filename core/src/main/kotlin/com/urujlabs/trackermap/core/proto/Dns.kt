package com.urujlabs.trackermap.core.proto

import com.urujlabs.trackermap.core.net.IpAddr

/**
 * Minimal DNS message reader/writer: enough to learn which names an app looks up, which IPs they resolve to,
 * and to answer a blocked name ourselves. Handles name compression and rejects anything malformed.
 */
object Dns {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28
    const val TYPE_HTTPS = 65

    data class Question(val name: String, val type: Int, val klass: Int)
    data class Answer(val name: String, val type: Int, val ttl: Long, val address: IpAddr?, val cname: String?)
    data class Message(
        val id: Int,
        val isResponse: Boolean,
        val rcode: Int,
        val questions: List<Question>,
        val answers: List<Answer>,
    ) {
        /** IP addresses in the answer section, whatever CNAME chain led to them. */
        val addresses: List<IpAddr> get() = answers.mapNotNull { it.address }
        val queryName: String? get() = questions.firstOrNull()?.name
    }

    fun parse(buf: ByteArray, off: Int = 0, len: Int = buf.size - off): Message? = try {
        Reader(buf, off, len).message()
    } catch (_: IndexOutOfBoundsException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    private class Reader(val b: ByteArray, val base: Int, val len: Int) {
        var pos = base
        fun u8(at: Int): Int { check(at < base + len); return b[at].toInt() and 0xff }
        fun u16(at: Int) = (u8(at) shl 8) or u8(at + 1)
        fun u32(at: Int) = (u16(at).toLong() shl 16) or u16(at + 2).toLong()

        fun name(): String {
            val (n, next) = nameAt(pos, 0)
            pos = next
            return n
        }

        /** Returns the dotted name at [at] and the offset just past it (not following pointers). */
        fun nameAt(at: Int, depth: Int): Pair<String, Int> {
            check(depth < 16) { "pointer loop" }
            val labels = ArrayList<String>(6)
            var p = at
            var end = -1
            var total = 0
            while (true) {
                val l = u8(p)
                when {
                    l == 0 -> { p++; break }
                    l and 0xc0 == 0xc0 -> {
                        val ptr = ((l and 0x3f) shl 8) or u8(p + 1)
                        if (end < 0) end = p + 2
                        val (rest, _) = nameAt(base + ptr, depth + 1)
                        if (rest.isNotEmpty()) labels.add(rest)
                        p = -1
                        break
                    }
                    l and 0xc0 != 0 -> error("bad label")
                    else -> {
                        check(p + 1 + l <= base + len)
                        total += l + 1
                        check(total <= 255) { "name too long" }
                        labels.add(String(b, p + 1, l, Charsets.ISO_8859_1).lowercase())
                        p += 1 + l
                    }
                }
            }
            return labels.joinToString(".") to (if (end >= 0) end else p)
        }

        fun message(): Message {
            check(len >= 12)
            val id = u16(base)
            val flags = u16(base + 2)
            val qd = u16(base + 4)
            val an = u16(base + 6)
            pos = base + 12
            check(qd <= 4 && an <= 256)
            val questions = ArrayList<Question>(qd)
            repeat(qd) {
                val n = name()
                questions.add(Question(n, u16(pos), u16(pos + 2)))
                pos += 4
            }
            val answers = ArrayList<Answer>(an)
            repeat(an) {
                val n = name()
                val type = u16(pos)
                val ttl = u32(pos + 4)
                val rdLen = u16(pos + 8)
                val rd = pos + 10
                check(rd + rdLen <= base + len)
                var addr: IpAddr? = null
                var cname: String? = null
                when {
                    type == TYPE_A && rdLen == 4 -> addr = IpAddr(b.copyOfRange(rd, rd + 4))
                    type == TYPE_AAAA && rdLen == 16 -> addr = IpAddr(b.copyOfRange(rd, rd + 16))
                    type == TYPE_CNAME -> cname = nameAt(rd, 0).first
                }
                answers.add(Answer(n, type, ttl, addr, cname))
                pos = rd + rdLen
            }
            return Message(id, flags and 0x8000 != 0, flags and 0x0f, questions, answers)
        }
    }

    /** Builds a standard query. Used by tests and by the upstream health check. */
    fun buildQuery(id: Int, name: String, type: Int): ByteArray {
        val qname = encodeName(name)
        val out = ByteArray(12 + qname.size + 4)
        out[0] = (id ushr 8).toByte(); out[1] = id.toByte()
        out[2] = 0x01 // RD
        out[5] = 1
        System.arraycopy(qname, 0, out, 12, qname.size)
        val p = 12 + qname.size
        out[p] = (type ushr 8).toByte(); out[p + 1] = type.toByte()
        out[p + 3] = 1
        return out
    }

    /**
     * Answers [query] ourselves for a blocked name: A -> 0.0.0.0, AAAA -> ::, anything else -> empty NOERROR.
     * Returning an unroutable address (rather than NXDOMAIN) makes apps fail fast without retry storms.
     */
    fun buildBlockedResponse(query: ByteArray, off: Int, len: Int): ByteArray? {
        val msg = parse(query, off, len) ?: return null
        val q = msg.questions.firstOrNull() ?: return null
        // Copy header + question section verbatim.
        val qEnd = run {
            val r = Reader(query, off, len)
            r.pos = off + 12
            r.name()
            r.pos + 4
        }
        val header = query.copyOfRange(off, qEnd)
        header[2] = (0x80 or (query[off + 2].toInt() and 0x01)).toByte() // QR + copy RD
        header[3] = 0x80.toByte() // RA, NOERROR
        header[4] = 0; header[5] = 1
        header[8] = 0; header[9] = 0; header[10] = 0; header[11] = 0
        val rdata = when (q.type) {
            TYPE_A -> ByteArray(4)
            TYPE_AAAA -> ByteArray(16)
            else -> null
        }
        if (rdata == null) {
            header[6] = 0; header[7] = 0
            return header
        }
        header[6] = 0; header[7] = 1
        val ans = ByteArray(12 + rdata.size)
        ans[0] = 0xc0.toByte(); ans[1] = 12 // pointer to question name
        ans[2] = (q.type ushr 8).toByte(); ans[3] = q.type.toByte()
        ans[5] = 1
        // TTL 0: Android keeps one DNS cache for every app on the VPN, so a cached 0.0.0.0 for a blocked app
        // would also break that name for allowed apps, and for the same app after it is unblocked.
        ans[9] = 0
        ans[11] = rdata.size.toByte()
        return header + ans
    }

    fun encodeName(name: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (label in name.trimEnd('.').split('.')) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.ISO_8859_1)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        return out.toByteArray()
    }
}
