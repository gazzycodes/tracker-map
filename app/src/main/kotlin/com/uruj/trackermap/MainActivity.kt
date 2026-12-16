package com.uruj.trackermap

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.uruj.trackermap.ui.Nav
import com.uruj.trackermap.ui.Tab
import com.uruj.trackermap.ui.TrackerMapUi
import com.uruj.trackermap.ui.components.LocalAppIcon
import com.uruj.trackermap.ui.model.Screens
import java.util.concurrent.ConcurrentHashMap

class MainActivity : ComponentActivity() {
    private var vm: MainViewModel? = null
    private val nav = Nav()
    private val icons = ConcurrentHashMap<String, ImageBitmap>()
    private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        vm?.vpnPermissionResult(r.resultCode == Activity.RESULT_OK)
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm?.screenResumed() }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let { vm?.writeBackup(it) } }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm?.readBackup(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        resumeMonitoring()
        setContent {
            val model: MainViewModel = viewModel { MainViewModel(application) }
            vm = model
            val onboarded by model.onboarded.collectAsStateWithLifecycle()
            val pulse by model.pulse.collectAsStateWithLifecycle()
            val apps by model.apps.collectAsStateWithLifecycle()
            val sort by model.sort.collectAsStateWithLifecycle()
            val showSystem by model.showSystem.collectAsStateWithLifecycle()
            val detail by model.detail.collectAsStateWithLifecycle()
            val night by model.night.collectAsStateWithLifecycle()
            val alerts by model.alerts.collectAsStateWithLifecycle()
            val contacts by model.contacts.collectAsStateWithLifecycle()
            val scan by model.scan.collectAsStateWithLifecycle()
            val receipt by model.receipt.collectAsStateWithLifecycle()
            val settings by model.settings.collectAsStateWithLifecycle()
            val setupDone by model.setupDone.collectAsStateWithLifecycle()
            val dismissed by model.dismissed.collectAsStateWithLifecycle()
            val search by model.search.collectAsStateWithLifecycle()
            val today by model.today.collectAsStateWithLifecycle()
            val screens = Screens(
                onboarded, pulse, apps, sort, showSystem, detail, night, alerts, contacts, scan, receipt, settings,
                setupDone = setupDone, dismissed = dismissed, search = search, today = today,
            )

            LaunchedEffect(model) {
                model.events.collect { e ->
                    when (e) {
                        is UiEvent.NeedVpnPermission -> vpnPermission.launch(e.intent)
                        is UiEvent.Launch -> runCatching { startActivity(e.intent) }
                        is UiEvent.Toast -> Toast.makeText(this@MainActivity, e.text, Toast.LENGTH_LONG).show()
                        is UiEvent.CreateBackup -> runCatching { saveBackup.launch(e.name) }
                        UiEvent.PickBackup -> runCatching { openBackup.launch(arrayOf("application/json", "text/plain", "text/csv", "text/comma-separated-values", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }
                    }
                }
            }
            // New installs are asked during setup; once setup is done or skipped, ask anyone who still hasn't allowed it,
            // since alerts and the status notification depend on it.
            LaunchedEffect(setupDone) { if (setupDone) askForNotifications() }
            LaunchedEffect(model) { pendingApp?.let { model.openApp(it); pendingApp = null } }

            BackHandler(enabled = nav.canGoBack(detail != null, today.kind != null)) { nav.back(model, detail != null, today.kind != null) }
            val iconFor = remember { { pkg: String -> icon(pkg) } }
            CompositionLocalProvider(LocalAppIcon provides iconFor) {
                TrackerMapUi(screens, model, nav)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from Android's battery or notification screens: show what changed.
        vm?.screenResumed()
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        // Android 12+'s "capture more" (long screenshot) crashes this Compose version when a list changes
        // mid-capture (found by the random-tap test on Android 15). Plain screenshots still work.
        if (Build.VERSION.SDK_INT >= 31) window.decorView.scrollCaptureHint = android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
        pendingApp?.let { p -> vm?.openApp(p); pendingApp = null }
    }

    private var pendingApp: String? = null

    /** Opened from a notification (alert or app), the quick tile, or "Share" of a Play Store link. */
    private fun handle(i: Intent?) {
        i ?: return
        i.getStringExtra(EXTRA_APP)?.let { pendingApp = it }
        if (i.hasExtra(EXTRA_ALERT)) nav.tab = Tab.ALERTS
        if (i.action == Intent.ACTION_SEND) {
            // A Play Store link shared to us: show what we know about that app.
            val text = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            Regex("id=([A-Za-z0-9_.]+)").find(text)?.groupValues?.get(1)?.let { pendingApp = it }
        }
    }

    /**
     * Monitoring was on but isn't running (the app was force-stopped, crashed, or Android killed it and
     * didn't restart it): opening the app turns it back on, as the person expects.
     */
    private fun resumeMonitoring() {
        val g = TrackerMapApp.graph
        val st = g.live.snapshot.value.status
        if (g.settings.now.vpnWanted && (st == com.uruj.trackermap.vpn.VpnStatus.OFF || st == com.uruj.trackermap.vpn.VpnStatus.ERROR)) {
            runCatching { com.uruj.trackermap.vpn.TrackerVpnService.start(this) }
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun icon(pkg: String): ImageBitmap? {
        icons[pkg]?.let { return it }
        if (pkg in missing) return null
        val d = TrackerMapApp.graph.catalog.icon(pkg)
        val b = d?.let { runCatching { it.toBitmap(96, 96).asImageBitmap() }.getOrNull() }
        if (b == null) missing += pkg else icons[pkg] = b
        return b
    }

    companion object {
        const val EXTRA_APP = "app"
        const val EXTRA_ALERT = "alert"
    }
}
