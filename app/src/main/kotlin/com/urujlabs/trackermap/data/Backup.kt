package com.urujlabs.trackermap.data

import com.urujlabs.trackermap.core.insight.PlanKind
import com.urujlabs.trackermap.core.rules.Target
import com.urujlabs.trackermap.core.rules.When
import com.urujlabs.trackermap.core.insight.HistoryTotals
import com.urujlabs.trackermap.core.insight.Totals
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/**
 * Blocks, settings and daily totals in one small JSON file, to move them to a new phone or keep a copy before
 * a reinstall. Single connections are not included: they can be many and they are private. What each day added up to is,
 * with the names of the companies and countries reached, because totals older than the stored connections exist nowhere else.
 */
object Backup {
    const val FORMAT = "tracker-map-backup"

    /** A backup is a few hundred kilobytes after years of use; anything far bigger isn't one. */
    const val MAX_CHARS = 8_000_000

    /** What came in. [days] are the file's own daily totals, to check afterwards that they all arrived. */
    data class Result(
        val rules: Int, val budgets: Int, val quarantined: Int, val days: Map<LocalDate, Totals> = emptyMap(),
        /** When the file was saved; 0 if it doesn't say. */
        val savedAtMs: Long = 0,
        val hadSettings: Boolean = false,
    )

    fun export(db: Db, settings: Settings, atMs: Long): String {
        val o = JSONObject()
        o.put("format", FORMAT)
        o.put("version", 1)
        o.put("saved_at", atMs)
        // A random number this installation made up, so that it knows its own backups from another phone's or app's.
        o.put("install", settings.installId)
        o.put("rules", JSONArray().apply {
            for (r in db.rules()) {
                val t = r.target
                put(JSONObject().apply {
                    when (t) {
                        is Target.App -> { put("kind", "app"); put("value", t.packageName) }
                        is Target.Company -> { put("kind", "company"); put("value", t.companyId); put("name", t.name) }
                        is Target.Category -> { put("kind", "category"); put("value", t.category) }
                        is Target.Domain -> { put("kind", "domain"); put("value", t.domain) }
                        Target.AllTrackers -> put("kind", "all_trackers")
                    }
                    put("when", r.whenever.name)
                    r.forApp?.let { put("for_app", it) }
                    put("allow", r.allow)
                })
            }
        })
        o.put("budgets", JSONObject().apply { for ((pkg, b) in db.budgets()) put(pkg, b) })
        o.put("quarantine", JSONArray(db.quarantined().sorted()))
        val p = settings.now
        o.put("settings", JSONObject().apply {
            put("block_quic", p.blockQuic)
            put("block_trackers", p.blockTrackers)
            put("quarantine_new_apps", p.quarantineNewApps)
            put("plan_kind", p.planKind.name)
            put("plan_price", p.planRupees)
            put("plan_gb_day", p.planGbPerDay)
            put("plan_days", p.planDays)
            put("plan_gb_month", p.planGbPerMonth)
            put("plan_reset_day", p.planResetDay)
            put("currency", p.currency)
            put("unlimited_5g", p.unlimited5g)
            put("notify_new_trackers", p.notifyNewTrackers)
            put("notify_night", p.notifyNight)
            put("notify_safety", p.notifySafety)
            put("quiet_from", p.quietFromHour)
            put("quiet_to", p.quietToHour)
            put("night_auto", p.nightAuto)
            put("muted_apps", JSONArray(p.mutedApps.sorted()))
            put("look", p.look)
        })
        val zone = ZoneId.systemDefault()
        val (days, reached) = db.atOneMoment {
            db.allDays(zone) to SEEN.map { (key, kind) -> key to db.allSeen(kind, zone) }
        }
        o.put("totals", JSONObject().apply {
            put("days", JSONObject().apply {
                for ((d, t) in days.toSortedMap()) put(d.toString(), JSONArray(listOf(t.connections, t.trackers, t.blocked, t.bytes, t.mobileBytes)))
            })
            for ((key, values) in reached) put(key, JSONObject().apply { for ((v, d) in values.toSortedMap()) put(v, d.toString()) })
        })
        return o.toString(2)
    }

    /**
     * Adds what the file holds to what's here: blocks are merged (no duplicates), settings in the
     * file replace the ones here. [self] is this app's own ID: an old app that puts new apps in quarantine has put this one
     * there too, which must not come along. Throws [IllegalArgumentException] for a file that isn't a backup.
     */
    fun import(text: String, db: Db, settings: Settings, atMs: Long, self: String = ""): Result {
        val o = runCatching { JSONObject(text) }.getOrNull()
        require(o != null) { "This file is damaged or wasn't saved completely. Export it again." }
        require(o.optString("format") == FORMAT) { "This file isn't a Tracker Map backup." }
        var rules = 0
        o.optJSONArray("rules")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val v = r.optString("value")
                val target = when (r.optString("kind")) {
                    "app" -> Target.App(v)
                    "company" -> Target.Company(v, r.optString("name", v))
                    "category" -> Target.Category(v)
                    "domain" -> Target.Domain(v)
                    "all_trackers" -> Target.AllTrackers
                    else -> null
                } ?: continue
                if (target !is Target.AllTrackers && v.isBlank()) continue
                if (target is Target.App && v == self) continue
                val w = runCatching { When.valueOf(r.optString("when")) }.getOrDefault(When.ALWAYS)
                val forApp = if (r.has("for_app") && !r.isNull("for_app")) r.optString("for_app").ifBlank { null } else null
                db.addRule(target, w, forApp, r.optBoolean("allow", false))
                rules++
            }
        }
        var budgets = 0
        o.optJSONObject("budgets")?.let { b ->
            for (pkg in b.keys()) {
                val bytes = b.optLong(pkg, 0L)
                if (bytes > 0 && pkg != self) { db.setBudget(pkg, bytes); budgets++ }
            }
        }
        var quarantined = 0
        o.optJSONArray("quarantine")?.let { q ->
            for (i in 0 until q.length()) q.optString(i).takeIf { it.isNotBlank() && it != self }?.let { db.setQuarantine(it, true, atMs); quarantined++ }
        }
        o.optJSONObject("settings")?.let { s ->
            settings.update { p ->
                p.copy(
                    blockQuic = s.optBoolean("block_quic", p.blockQuic),
                    blockTrackers = s.optBoolean("block_trackers", p.blockTrackers),
                    quarantineNewApps = s.optBoolean("quarantine_new_apps", p.quarantineNewApps),
                    planKind = PlanKind.entries.firstOrNull { it.name == s.optString("plan_kind") } ?: p.planKind,
                    planRupees = s.optDouble("plan_price", p.planRupees).takeIf { it >= 0 } ?: p.planRupees,
                    planGbPerDay = s.optDouble("plan_gb_day", p.planGbPerDay).takeIf { it > 0 } ?: p.planGbPerDay,
                    planDays = s.optInt("plan_days", p.planDays).takeIf { it > 0 } ?: p.planDays,
                    planGbPerMonth = s.optDouble("plan_gb_month", p.planGbPerMonth).takeIf { it > 0 } ?: p.planGbPerMonth,
                    planResetDay = s.optInt("plan_reset_day", p.planResetDay).coerceIn(1, 28),
                    currency = s.optString("currency", p.currency).trim().take(4).ifEmpty { p.currency },
                    unlimited5g = s.optBoolean("unlimited_5g", p.unlimited5g),
                    notifyNewTrackers = s.optBoolean("notify_new_trackers", p.notifyNewTrackers),
                    notifyNight = s.optBoolean("notify_night", p.notifyNight),
                    notifySafety = s.optBoolean("notify_safety", p.notifySafety),
                    quietFromHour = s.optInt("quiet_from", p.quietFromHour).coerceIn(0, 23),
                    quietToHour = s.optInt("quiet_to", p.quietToHour).coerceIn(0, 23),
                    nightAuto = s.optBoolean("night_auto", p.nightAuto),
                    mutedApps = s.optJSONArray("muted_apps")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }.toSet() + p.mutedApps } ?: p.mutedApps,
                    look = s.optString("look", p.look).takeIf { l -> com.urujlabs.trackermap.ui.theme.Look.entries.any { it.name == l } } ?: p.look,
                )
            }
        }
        val savedAt = o.optLong("saved_at", 0L)
        val own = savedAt > 0 && o.optString("install").let { it.isNotEmpty() && it == settings.installId }
        val days = o.optJSONObject("totals")?.let { importTotals(it, db, atMs, savedAt.takeIf { own }) } ?: emptyMap()
        return Result(rules, budgets, quarantined, days, savedAt, o.has("settings"))
    }

    /** Daily totals from a file, leaving out anything that can't be right. Returns the days it took. */
    private fun importTotals(o: JSONObject, db: Db, atMs: Long, ownUntilMs: Long?): Map<LocalDate, Totals> {
        val zone = ZoneId.systemDefault()
        // A day ahead, because the file may come from a phone in an earlier time zone.
        val latest = HistoryTotals.day(atMs, zone).plusDays(1)
        fun day(text: String) = runCatching { LocalDate.parse(text) }.getOrNull()?.takeIf { it >= HistoryTotals.EARLIEST && it <= latest }
        val days = HashMap<LocalDate, Totals>()
        o.optJSONObject("days")?.let { ds ->
            for (k in ds.keys()) {
                val d = day(k) ?: continue
                val a = ds.optJSONArray(k) ?: continue
                val n = LongArray(5) { a.optLong(it, -1) }
                if (n.any { it < 0 } || n[1] > n[0] || n[2] > n[0] || n[4] > n[3]) continue
                days[d] = Totals(n[0], n[1], n[2], n[3], n[4])
            }
        }
        val seen = SEEN.associate { (key, kind) ->
            kind to (o.optJSONObject(key)?.let { vs -> vs.keys().asSequence().mapNotNull { v -> day(vs.optString(v))?.let { v to it } }.toMap() } ?: emptyMap())
        }
        if (days.isNotEmpty() || seen.values.any { it.isNotEmpty() }) db.mergeTotals(days, seen, zone, ownUntilMs)
        return days
    }

    private val SEEN = listOf("companies" to Db.SEEN_COMPANY, "countries" to Db.SEEN_COUNTRY)
}
