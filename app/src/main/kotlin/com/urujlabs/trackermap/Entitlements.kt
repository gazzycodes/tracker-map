package com.urujlabs.trackermap

/** Paid features from the spec. The open-source build unlocks everything. */
enum class Feature { UNLIMITED_HISTORY, COST_AND_BUDGETS, QUARANTINE, NIGHT_HISTORY, WEEKLY_REPORT, DESKTOP, EXPORT, FAMILY }

interface Entitlements {
    fun has(f: Feature): Boolean
    /** Days of connection history to keep. */
    val historyDays: Int get() = if (has(Feature.UNLIMITED_HISTORY)) 90 else 7
    val isPro: Boolean get() = has(Feature.UNLIMITED_HISTORY)
}

object AllUnlocked : Entitlements {
    override fun has(f: Feature) = true
}
