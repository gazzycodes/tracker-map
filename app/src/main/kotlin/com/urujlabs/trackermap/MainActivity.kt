package com.urujlabs.trackermap

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.urujlabs.trackermap.ui.Nav
import com.urujlabs.trackermap.ui.Tab
import com.urujlabs.trackermap.ui.TrackerMapUi
import com.urujlabs.trackermap.ui.components.LocalAppIcon
import com.urujlabs.trackermap.ui.components.LocalMotion
import com.urujlabs.trackermap.ui.theme.Look
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.model.Screens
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
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm?.readFiles(uris) }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before anything is drawn, so the app never opens in one look and jumps to another.
        applyLook(lookOf(TrackerMapApp.graph.settings.now.look))
        super.onCreate(savedInstanceState)
        handle(intent)
        resumeMonitoring()
        setContent {
            val model: MainViewModel = viewModel { MainViewModel(application) }
            vm = model
            // After a rotation or a font size change this is a new activity with the old view model, which the old
            // activity told to rest: wake it, since onStart has already gone by.
            LaunchedEffect(model) { if (started) model.screenShown(true) }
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
            val history by model.history.collectAsStateWithLifecycle()
            val move by model.move.collectAsStateWithLifecycle()
            val look = settings.look
            LaunchedEffect(look) { if (look == lookOf(TrackerMapApp.graph.settings.now.look)) applyLook(look) }
            val screens = Screens(
                onboarded, pulse, apps, sort, showSystem, detail, night, alerts, contacts, scan, receipt, settings,
                setupDone = setupDone, dismissed = dismissed, search = search, today = today, history = history, move = move,
            )

            LaunchedEffect(model) {
                model.events.collect { e ->
                    when (e) {
                        is UiEvent.NeedVpnPermission -> vpnPermission.launch(e.intent)
                        is UiEvent.Launch -> runCatching { startActivity(e.intent) }
                        is UiEvent.Toast -> Toast.makeText(this@MainActivity, e.text, Toast.LENGTH_LONG).show()
                        is UiEvent.CreateBackup -> runCatching { saveBackup.launch(e.name) }
                        UiEvent.PickFiles -> runCatching { openBackup.launch(arrayOf("application/json", "text/plain", "text/csv", "text/comma-separated-values", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }
                    }
                }
            }
            // New installs are asked during setup; once setup is done or skipped, ask anyone who still hasn't allowed it,
            // since alerts and the status notification depend on it.
            LaunchedEffect(setupDone) { if (setupDone) askForNotifications() }
            LaunchedEffect(model) { pendingApp?.let { model.openApp(it); pendingApp = null } }

            BackHandler(enabled = move.open || nav.canGoBack(detail != null, today.kind != null)) {
                if (move.open) model.openMove(false) else nav.back(model, detail != null, today.kind != null)
            }
            val iconFor = remember { { pkg: String -> icon(pkg) } }
            CompositionLocalProvider(LocalAppIcon provides iconFor, LocalMotion provides motion) {
                TrackerMapUi(screens, model, nav)
            }
        }
    }

    private fun lookOf(name: String) = Look.entries.firstOrNull { it.name == name } ?: Look.DARK

    /** Colours, and the clock and battery icons at the top, which must be dark on a light page. */
    private fun applyLook(look: Look) {
        Palette.use(look)
        val clear = android.graphics.Color.TRANSPARENT
        val style = if (Palette.isLight) SystemBarStyle.light(clear, clear) else SystemBarStyle.dark(clear)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Palette.Void.toArgb()))
    }

    /** False when animations are removed in Android's settings or battery saver is on: then only a touch moves anything. */
    private var motion by mutableStateOf(true)
    private var started = false
    private val saverChanged = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context, i: Intent) = readMotion() }
    private fun readMotion() {
        val scale = android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val saver = (getSystemService(POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode
        motion = scale > 0f && !saver
    }

    override fun onStart() {
        super.onStart()
        started = true
        readMotion()
        registerReceiver(saverChanged, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        vm?.screenShown(true)
    }

    override fun onStop() {
        super.onStop()
        started = false
        runCatching { unregisterReceiver(saverChanged) }
        vm?.screenShown(false)
    }

    override fun onResume() {
        super.onResume()
        readMotion()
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
        if (i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_SEND_MULTIPLE) {
            val files = sentFiles(i)
            if (files.isNotEmpty()) {
                // Once: not again when the screen turns, and not when the app is reopened from recent apps.
                i.removeExtra(Intent.EXTRA_STREAM)
                if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) TrackerMapApp.graph.mover.offer(files)
                return
            }
            // A Play Store link shared to us: show what we know about that app.
            val text = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            Regex("id=([A-Za-z0-9_.]+)").find(text)?.groupValues?.get(1)?.let { pendingApp = it }
        }
    }

    @Suppress("DEPRECATION") // the typed versions need Android 13
    private fun sentFiles(i: Intent): List<android.net.Uri> = runCatching {
        if (i.action == Intent.ACTION_SEND_MULTIPLE) i.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM).orEmpty()
        else listOfNotNull(i.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
    }.getOrDefault(emptyList()).take(4)

    /**
     * Monitoring was on but isn't running (the app was force-stopped, crashed, or Android killed it and
     * didn't restart it): opening the app turns it back on, as the person expects.
     */
    private fun resumeMonitoring() {
        val g = TrackerMapApp.graph
        val st = g.live.snapshot.value.status
        if (g.settings.now.vpnWanted && (st == com.urujlabs.trackermap.vpn.VpnStatus.OFF || st == com.urujlabs.trackermap.vpn.VpnStatus.ERROR)) {
            runCatching { com.urujlabs.trackermap.vpn.TrackerVpnService.start(this) }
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
