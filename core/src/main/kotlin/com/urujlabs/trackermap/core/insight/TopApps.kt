package com.urujlabs.trackermap.core.insight

import com.urujlabs.trackermap.core.model.Flow

/** One app's day, as the "Top apps today" list on Pulse shows it. */
data class AppDay(
    val packageName: String,
    /** Connections to trackers, blocked ones included, counted the same way as the "to trackers" number on Pulse. */
    val trackers: Int,
    /** How many of [trackers] were blocked. */
    val blockedTrackers: Int,
    /** Companies that got data from the app: blocked connections and the local network don't count, as on Pulse. */
    val companies: Int,
    val bytes: Long,
    val connections: Int,
)

object TopApps {
    /**
     * Today's apps, the ones that reached trackers most first, then the ones that used the most data.
     * Connections with no known app are left out, since a row has to open an app.
     */
    fun rank(flows: List<Flow>): List<AppDay> =
        flows.filter { it.packageName != null }.groupBy { it.packageName!! }.map { (pkg, fs) ->
            AppDay(
                packageName = pkg,
                trackers = fs.count { it.isTracker },
                blockedTrackers = fs.count { it.isTracker && it.blocked },
                companies = fs.filter { !it.blocked && !it.isLocalNetwork && it.owner.isNotBlank() }.map { it.owner }.distinct().size,
                bytes = fs.sumOf { it.bytes },
                connections = fs.size,
            )
        }.sortedWith(compareByDescending<AppDay> { it.trackers }.thenByDescending { it.bytes }.thenBy { it.packageName })
}
