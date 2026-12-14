package com.ailegr.trackermap.data

import com.ailegr.trackermap.core.insight.PlanKind
import com.ailegr.trackermap.core.rules.Target
import com.ailegr.trackermap.core.rules.When
import org.json.JSONArray
import org.json.JSONObject

/**
 * Blocks and settings in one small JSON file, to move them to a new phone or keep a copy before
 * a reinstall. History is not included: it can be large and it is private.
 */
object Backup {
    const val FORMAT = "tracker-map-backup"

    data class Result(val rules: Int, val budgets: Int, val quarantined: Int)

    fun export(db: Db, settings: Settings, atMs: Long): String {
        val o = JSONObject()
        o.put("format", FORMAT)
        o.put("version", 1)
        o.put("saved_at", atMs)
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
        })
        return o.toString(2)
    }

    /**
     * Adds what the file holds to what's here: blocks are merged (no duplicates), settings in the
     * file replace the ones here. Throws [IllegalArgumentException] for a file that isn't a backup.
     */
    fun import(text: String, db: Db, settings: Settings, atMs: Long): Result {
        val o = runCatching { JSONObject(text) }.getOrNull()
        require(o != null && o.optString("format") == FORMAT) { "This file isn't a Tracker Map backup." }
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
                if (bytes > 0) { db.setBudget(pkg, bytes); budgets++ }
            }
        }
        var quarantined = 0
        o.optJSONArray("quarantine")?.let { q ->
            for (i in 0 until q.length()) q.optString(i).takeIf { it.isNotBlank() }?.let { db.setQuarantine(it, true, atMs); quarantined++ }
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
                )
            }
        }
        return Result(rules, budgets, quarantined)
    }
}
