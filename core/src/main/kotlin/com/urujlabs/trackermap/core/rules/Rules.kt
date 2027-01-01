package com.urujlabs.trackermap.core.rules

import com.urujlabs.trackermap.core.engine.Verdict

/** What a rule applies to. */
sealed class Target {
    data class App(val packageName: String) : Target()
    data class Company(val companyId: String, val name: String) : Target()
    data class Category(val category: String) : Target()
    data class Domain(val domain: String) : Target()
    /** Every tracker in the list, for every app. */
    object AllTrackers : Target()
}

/** When a rule applies. */
enum class When { ALWAYS, ON_WIFI, ON_MOBILE, SCREEN_OFF }

data class Rule(
    val id: Long,
    val target: Target,
    val whenever: When,
    /** If set, the rule only applies to this app (e.g. block Google Ads inside one game). */
    val forApp: String? = null,
    val allow: Boolean = false,
)

/** Everything the engine knows about a connection when it asks for a verdict. */
data class Context(
    val packageName: String?,
    val host: String?,
    val companyId: String?,
    val category: String?,
    val isTracker: Boolean,
    val onWifi: Boolean,
    val onMobile: Boolean,
    val screenOn: Boolean,
)

/**
 * How much blocking the build allows. The Play Store build only blocks whole apps (a firewall),
 * because Google Play does not allow apps that interfere with other apps' ads. The open-source
 * build can block trackers, companies and domains too.
 */
enum class BlockingLevel { APPS_ONLY, FULL }

data class Decision(val verdict: Verdict, val reason: String?)

/**
 * The rule book. Immutable: the app builds a new one when settings change and swaps it in, so the
 * engine thread never sees a half-made change.
 */
class RuleBook(
    val rules: List<Rule>,
    val level: BlockingLevel,
    /** Apps under quarantine: no network until the person lets them out. */
    val quarantined: Set<String> = emptySet(),
    /** Apps paused on mobile data because they used their daily budget. */
    val overBudget: Set<String> = emptySet(),
    /** Our own package and others that must never be blocked. */
    val neverBlock: Set<String> = emptySet(),
) {
    private val allows = rules.filter { it.allow }
    private val blocks = rules.filter { !it.allow }

    fun decide(c: Context): Decision {
        val pkg = c.packageName
        if (pkg != null && pkg in neverBlock) return ALLOW
        if (pkg != null && pkg in quarantined) return Decision(Verdict.BLOCK, "quarantine")
        if (pkg != null && c.onMobile && pkg in overBudget) return Decision(Verdict.BLOCK, "data budget")
        // An explicit allow beats a block of the same kind (e.g. allow one domain a company rule would block).
        if (allows.any { matches(it, c) }) return ALLOW
        val hit = blocks.firstOrNull { matches(it, c) } ?: return ALLOW
        return Decision(Verdict.BLOCK, describe(hit))
    }

    private fun matches(r: Rule, c: Context): Boolean {
        if (r.forApp != null && r.forApp != c.packageName) return false
        val timeOk = when (r.whenever) {
            When.ALWAYS -> true
            When.ON_WIFI -> c.onWifi
            When.ON_MOBILE -> c.onMobile
            When.SCREEN_OFF -> !c.screenOn
        }
        if (!timeOk) return false
        val t = r.target
        if (level == BlockingLevel.APPS_ONLY && t !is Target.App && !r.allow) return false
        return when (t) {
            is Target.App -> t.packageName == c.packageName
            is Target.Company -> t.companyId == c.companyId
            is Target.Category -> t.category == c.category
            is Target.Domain -> c.host != null && (c.host == t.domain || c.host.endsWith("." + t.domain))
            Target.AllTrackers -> c.isTracker
        }
    }

    private fun describe(r: Rule): String = when (val t = r.target) {
        is Target.App -> "app rule"
        is Target.Company -> "blocked company ${t.name}"
        is Target.Category -> "blocked ${t.category}"
        is Target.Domain -> "blocked ${t.domain}"
        Target.AllTrackers -> "tracker blocking"
    } + when (r.whenever) {
        When.ALWAYS -> ""; When.ON_WIFI -> " on Wi-Fi"; When.ON_MOBILE -> " on mobile data"; When.SCREEN_OFF -> " with the screen off"
    }

    companion object {
        private val ALLOW = Decision(Verdict.ALLOW, null)
        val EMPTY = RuleBook(emptyList(), BlockingLevel.APPS_ONLY)
    }
}
