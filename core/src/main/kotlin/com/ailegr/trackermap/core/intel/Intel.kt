package com.ailegr.trackermap.core.intel

import com.ailegr.trackermap.core.net.IpAddr
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Everything we can say about where a connection goes, without sending anything off the phone. */
data class Destination(
    val host: String?,
    val ip: IpAddr?,
    /** Company behind the name: from the tracker list, else the network owner, else the domain. */
    val owner: String,
    val companyId: String?,
    val tracker: Tracker?,
    val countryCode: String?,
    val asn: Int,
    val networkOwner: String?,
    val stalkerware: StalkerwareHit?,
    val randomName: Boolean,
    /**
     * True when the address belongs to a global edge network (Google, Meta, Cloudflare, Akamai...).
     * Those networks announce the same addresses from many cities, so the registry country is
     * meaningless; the server that answers is almost always one close to the phone.
     */
    val edge: Boolean = false,
) {
    val isTracker get() = tracker?.isTracking == true
    val category get() = tracker?.category
    val label get() = host ?: ip?.toString() ?: "unknown"
}

class Intel(
    val trackers: TrackerDb,
    val ipIntel: IpIntel,
    val countries: Countries,
    val land: LandDots,
    val stalkerware: StalkerwareDb,
) {
    /** The phone's own country (SIM, network or locale), used for edge networks. Two-letter, upper case. */
    @Volatile var homeCountry: String? = null

    fun describe(host: String?, ip: IpAddr?): Destination {
        val tracker = trackers.match(host)
        val asn = ip?.let { ipIntel.asn(it) } ?: 0
        val edge = asn in IpIntel.EDGE_ASNS
        // For edge networks the registry says "US" or "Australia" for the whole block; the
        // answering server is nearby, so show the phone's own country (or nothing, if unknown).
        val cc = if (edge) homeCountry else ip?.let { ipIntel.country(it) }
        val netOwner = ipIntel.networkOwner(asn)
        val stalk = stalkerware.byHost(host) ?: ip?.let { stalkerware.byIp(it.toString()) }
        val owner = tracker?.company?.name
            ?: host?.let { KNOWN_FIRST_PARTY[Domains.registrable(it)] }
            ?: netOwner
            ?: host?.let { Domains.registrable(it) }
            ?: "Unknown"
        val random = host != null && tracker == null && !Domains.onSharedHosting(host) && Domains.randomness(host) >= 0.55
        return Destination(host, ip, owner, tracker?.company?.id, tracker, cc, asn, netOwner, stalk, random, edge)
    }

    companion object {
        val EMPTY = Intel(TrackerDb.EMPTY, IpIntel.EMPTY, Countries.EMPTY, LandDots.EMPTY, StalkerwareDb.EMPTY)

        /** Files the app copies from assets/intel into its private storage on first run. */
        val FILES = listOf(
            "trackers.tsv", "geo4.bin", "geo6.bin", "asn4.bin", "asn6.bin", "asn_names.tsv",
            "countries.tsv", "land.bin", "stalkerware.tsv",
        )

        private fun map(f: File): ByteBuffer? {
            if (!f.exists()) return null
            RandomAccessFile(f, "r").use { raf ->
                return raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()).order(ByteOrder.BIG_ENDIAN)
            }
        }

        /** Loads whatever is present in [dir]; a missing file only removes that kind of detail. */
        fun loadDir(dir: File): Intel {
            fun reader(name: String) = File(dir, name).takeIf { it.exists() }?.bufferedReader()
            val trackers = reader("trackers.tsv")?.use { TrackerDb.load(it) } ?: TrackerDb.EMPTY
            val ip = IpIntel(
                map(File(dir, "geo4.bin"))?.let { IpRangeTable.open(it, "TMG4") },
                map(File(dir, "geo6.bin"))?.let { IpRangeTable.open(it, "TMG6") },
                map(File(dir, "asn4.bin"))?.let { IpRangeTable.open(it, "TMA4") },
                map(File(dir, "asn6.bin"))?.let { IpRangeTable.open(it, "TMA6") },
                reader("asn_names.tsv")?.use { IpIntel.loadAsnNames(it) } ?: emptyMap(),
            )
            val countries = reader("countries.tsv")?.use { Countries.load(it) } ?: Countries.EMPTY
            val land = map(File(dir, "land.bin"))?.let { LandDots.load(it) } ?: LandDots.EMPTY
            val stalk = reader("stalkerware.tsv")?.use { StalkerwareDb.load(it) } ?: StalkerwareDb.EMPTY
            return Intel(trackers, ip, countries, land, stalk)
        }

        /** Services people recognise by name even though they are not trackers. */
        val KNOWN_FIRST_PARTY = mapOf(
            "google.com" to "Google", "googleapis.com" to "Google", "gstatic.com" to "Google",
            "googleusercontent.com" to "Google", "youtube.com" to "YouTube (Google)", "ytimg.com" to "YouTube (Google)",
            "googlevideo.com" to "YouTube (Google)", "gvt1.com" to "Google", "gvt2.com" to "Google",
            "whatsapp.net" to "WhatsApp (Meta)", "whatsapp.com" to "WhatsApp (Meta)", "fbcdn.net" to "Meta (Facebook)",
            "facebook.com" to "Meta (Facebook)", "instagram.com" to "Instagram (Meta)", "cdninstagram.com" to "Instagram (Meta)",
            "amazon.in" to "Amazon", "amazon.com" to "Amazon", "media-amazon.com" to "Amazon",
            "flipkart.com" to "Flipkart", "flixcart.com" to "Flipkart", "paytm.com" to "Paytm", "phonepe.com" to "PhonePe",
            "swiggy.com" to "Swiggy", "zomato.com" to "Zomato", "jio.com" to "Reliance Jio", "jiocinema.com" to "JioCinema",
            "hotstar.com" to "Disney+ Hotstar", "netflix.com" to "Netflix", "nflxvideo.net" to "Netflix",
            "spotify.com" to "Spotify", "scdn.co" to "Spotify", "telegram.org" to "Telegram",
            "snapchat.com" to "Snap", "sc-cdn.net" to "Snap", "x.com" to "X (Twitter)", "twitter.com" to "X (Twitter)",
            "twimg.com" to "X (Twitter)", "linkedin.com" to "LinkedIn", "microsoft.com" to "Microsoft",
            "live.com" to "Microsoft", "office.com" to "Microsoft", "motorola.com" to "Motorola", "lenovo.com" to "Lenovo",
            "samsung.com" to "Samsung", "xiaomi.com" to "Xiaomi", "miui.com" to "Xiaomi", "heytapmobi.com" to "Oppo",
            "truecaller.com" to "Truecaller", "sharechat.com" to "ShareChat", "dream11.com" to "Dream11",
            "uber.com" to "Uber", "olacabs.com" to "Ola", "zoom.us" to "Zoom", "discord.com" to "Discord",
            "reddit.com" to "Reddit", "github.com" to "GitHub", "openai.com" to "OpenAI", "anthropic.com" to "Anthropic",
        )
    }
}
