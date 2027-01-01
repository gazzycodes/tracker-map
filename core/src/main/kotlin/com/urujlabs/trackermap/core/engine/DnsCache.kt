package com.urujlabs.trackermap.core.engine

import com.urujlabs.trackermap.core.net.IpAddr

/**
 * Remembers which host name each IP address was looked up as, so a later TCP connection to that IP can be named
 * before (or without) a TLS handshake. Apps keep IPs far longer than the DNS TTL, so entries live at least [minTtlMs].
 * Thread-safe: written on the engine thread, read from the UI for raw IP rows.
 */
class DnsCache(private val maxEntries: Int = 16_384, private val minTtlMs: Long = 6 * 3600_000L) {
    private data class Entry(val name: String, val expiresAt: Long)

    private val map = object : LinkedHashMap<IpAddr, Entry>(1024, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<IpAddr, Entry>?) = size > maxEntries
    }

    @Synchronized
    fun put(ip: IpAddr, name: String, ttlSeconds: Long, nowMs: Long) {
        val ttl = maxOf(ttlSeconds * 1000, minTtlMs)
        map[ip] = Entry(name, nowMs + ttl)
    }

    @Synchronized
    fun lookup(ip: IpAddr, nowMs: Long): String? {
        val e = map[ip] ?: return null
        if (e.expiresAt < nowMs) {
            map.remove(ip)
            return null
        }
        return e.name
    }

    @Synchronized
    fun size() = map.size
}
