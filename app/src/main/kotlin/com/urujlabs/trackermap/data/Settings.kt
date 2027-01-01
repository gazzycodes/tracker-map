package com.urujlabs.trackermap.data

import android.content.Context
import com.urujlabs.trackermap.core.insight.Plan
import com.urujlabs.trackermap.core.insight.PlanKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The person's choices. Kept in SharedPreferences and mirrored in a StateFlow for the UI. */
data class Prefs(
    val onboarded: Boolean = false,
    val disclosureAccepted: Boolean = false,
    val vpnWanted: Boolean = false,
    /** Drop QUIC so apps fall back to TCP, where we can read the server name. */
    val blockQuic: Boolean = true,
    /** The plan's price in [currency]; 0 means don't show money. The stored key still says rupees. */
    val planRupees: Double = 299.0,
    val planKind: PlanKind = PlanKind.PER_DAY,
    val planGbPerMonth: Double = 30.0,
    val planResetDay: Int = 1,
    val currency: String = "₹",
    val planGbPerDay: Double = 2.0,
    val planDays: Int = 28,
    /** The plan doesn't count data used on 5G (Jio, Airtel and others offer this). */
    val unlimited5g: Boolean = false,
    val quarantineNewApps: Boolean = false,
    val blockTrackers: Boolean = false,
    val notifyNewTrackers: Boolean = true,
    val notifyNight: Boolean = true,
    val notifySafety: Boolean = true,
    val quietFromHour: Int = 1,
    val quietToHour: Int = 5,
    /** Night follows when the screen was actually off; the quiet hours are the fallback. */
    val nightAuto: Boolean = true,
    val crowdOptIn: Boolean = false,
    val crowdServer: String = "",
    val capturePcap: Boolean = false,
    val desktopServer: Boolean = false,
    val desktopPin: String = "",
    /** The person chose Private DNS on purpose (e.g. for ad blocking) and hid the note about it. */
    val privateDnsNoteHidden: Boolean = false,
    /** The first-run setup (network, plan, battery) was finished or skipped. */
    val setupDone: Boolean = false,
    /** Apps the person chose not to hear about. Alerts for them still show in the app, quietly. */
    val mutedApps: Set<String> = emptySet(),
    /** The app's look: "DARK", "LIGHT" or "GEEK" (see ui.theme.Look). */
    val look: String = "DARK",
) {
    val plan get() = Plan(planRupees, planGbPerDay, planDays, unlimited5g, planKind, planGbPerMonth, planResetDay, currency)
}

class Settings(private val context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** A random number for this installation. It only goes into backup files, so the app knows its own (see Backup). */
    val installId: String by lazy {
        sp.getString("install_id", null) ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString("install_id", it).apply() }
    }

    /**
     * What a new person sees before touching the plan: an Indian prepaid pack (2 GB a day, 28 days) on an
     * Indian SIM, which is what this build has always assumed; elsewhere an unlimited plan that just shows
     * usage, with the local currency ready for when they add a price.
     */
    private val country: String by lazy {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager?
        listOf(tm?.simCountryIso, tm?.networkCountryIso, java.util.Locale.getDefault().country)
            .firstOrNull { !it.isNullOrBlank() }?.uppercase(java.util.Locale.ROOT) ?: ""
    }
    private val india get() = country == "IN"
    private val localCurrency: String by lazy {
        if (india) "₹" else runCatching {
            java.util.Currency.getInstance(java.util.Locale("", country)).getSymbol(java.util.Locale.getDefault())
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "₹"
    }
    // Someone who already set a plan in an earlier build keeps a daily pack.
    private val defaultKind get() = if (india || sp.contains("plan_rupees")) PlanKind.PER_DAY else PlanKind.UNLIMITED
    private val state = MutableStateFlow(read())
    val prefs: StateFlow<Prefs> = state.asStateFlow()
    val now: Prefs get() = state.value

    fun update(change: (Prefs) -> Prefs) {
        synchronized(this) {
            val p = change(state.value)
            write(p)
            state.value = p
        }
    }

    private fun read() = Prefs(
        onboarded = sp.getBoolean("onboarded", false),
        disclosureAccepted = sp.getBoolean("disclosure", false),
        vpnWanted = sp.getBoolean("vpn_wanted", false),
        blockQuic = sp.getBoolean("block_quic", true),
        planRupees = sp.getFloat("plan_rupees", if (india || sp.contains("plan_rupees")) 299f else 0f).toDouble(),
        planKind = sp.getString("plan_kind", null)?.let { k -> PlanKind.entries.firstOrNull { it.name == k } } ?: defaultKind,
        planGbPerMonth = sp.getFloat("plan_gb_month", 30f).toDouble(),
        planResetDay = sp.getInt("plan_reset_day", 1),
        currency = sp.getString("currency", null) ?: localCurrency,
        planGbPerDay = sp.getFloat("plan_gb_day", 2f).toDouble(),
        planDays = sp.getInt("plan_days", 28),
        unlimited5g = sp.getBoolean("unlimited_5g", false),
        quarantineNewApps = sp.getBoolean("quarantine_new", false),
        blockTrackers = sp.getBoolean("block_trackers", false),
        notifyNewTrackers = sp.getBoolean("notify_new_trackers", true),
        notifyNight = sp.getBoolean("notify_night", true),
        notifySafety = sp.getBoolean("notify_safety", true),
        quietFromHour = sp.getInt("quiet_from", 1),
        quietToHour = sp.getInt("quiet_to", 5),
        nightAuto = sp.getBoolean("night_auto", true),
        crowdOptIn = sp.getBoolean("crowd_opt_in", false),
        crowdServer = sp.getString("crowd_server", "") ?: "",
        capturePcap = sp.getBoolean("capture_pcap", false),
        desktopServer = sp.getBoolean("desktop_server", false),
        privateDnsNoteHidden = sp.getBoolean("private_dns_note_hidden", false),
        desktopPin = sp.getString("desktop_pin", "") ?: "",
        // People who set up an earlier build already chose their plan: don't make them do it again.
        setupDone = sp.getBoolean("setup_done", sp.getBoolean("onboarded", false)),
        mutedApps = sp.getStringSet("muted_apps", emptySet())?.toSet() ?: emptySet(),
        look = sp.getString("look", "DARK") ?: "DARK",
    )

    private fun write(p: Prefs) {
        sp.edit()
            .putBoolean("onboarded", p.onboarded)
            .putBoolean("disclosure", p.disclosureAccepted)
            .putBoolean("vpn_wanted", p.vpnWanted)
            .putBoolean("block_quic", p.blockQuic)
            .putFloat("plan_rupees", p.planRupees.toFloat())
            .putFloat("plan_gb_day", p.planGbPerDay.toFloat())
            .putInt("plan_days", p.planDays)
            .putString("plan_kind", p.planKind.name)
            .putFloat("plan_gb_month", p.planGbPerMonth.toFloat())
            .putInt("plan_reset_day", p.planResetDay.coerceIn(1, 28))
            .putString("currency", p.currency)
            .putBoolean("unlimited_5g", p.unlimited5g)
            .putBoolean("quarantine_new", p.quarantineNewApps)
            .putBoolean("block_trackers", p.blockTrackers)
            .putBoolean("notify_new_trackers", p.notifyNewTrackers)
            .putBoolean("notify_night", p.notifyNight)
            .putBoolean("notify_safety", p.notifySafety)
            .putInt("quiet_from", p.quietFromHour)
            .putInt("quiet_to", p.quietToHour)
            .putBoolean("night_auto", p.nightAuto)
            .putBoolean("crowd_opt_in", p.crowdOptIn)
            .putString("crowd_server", p.crowdServer)
            .putBoolean("capture_pcap", p.capturePcap)
            .putBoolean("desktop_server", p.desktopServer)
            .putBoolean("private_dns_note_hidden", p.privateDnsNoteHidden)
            .putString("desktop_pin", p.desktopPin)
            .putBoolean("setup_done", p.setupDone)
            .putStringSet("muted_apps", p.mutedApps)
            .putString("look", p.look)
            .apply()
    }
}
