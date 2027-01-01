package com.urujlabs.trackermap.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.ui.model.Screens
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.screens.AlertsScreen
import com.urujlabs.trackermap.ui.screens.AppDetailScreen
import com.urujlabs.trackermap.ui.screens.AppsScreen
import com.urujlabs.trackermap.ui.screens.MoreMenu
import com.urujlabs.trackermap.ui.screens.MoveScreen
import com.urujlabs.trackermap.ui.screens.MorePage
import com.urujlabs.trackermap.ui.screens.NightScreen
import com.urujlabs.trackermap.ui.screens.OnboardingScreen
import com.urujlabs.trackermap.ui.screens.PulseScreen
import com.urujlabs.trackermap.ui.screens.ReceiptScreen
import com.urujlabs.trackermap.ui.screens.ScanScreen
import com.urujlabs.trackermap.ui.screens.SettingsScreen
import com.urujlabs.trackermap.ui.screens.SetupScreen
import com.urujlabs.trackermap.ui.screens.SearchScreen
import com.urujlabs.trackermap.ui.screens.TodayScreen
import com.urujlabs.trackermap.ui.theme.Palette
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import com.urujlabs.trackermap.ui.components.FitText
import com.urujlabs.trackermap.ui.components.LocalRoomy
import com.urujlabs.trackermap.ui.components.tap
import com.urujlabs.trackermap.ui.theme.Type
import com.urujlabs.trackermap.ui.theme.TrackerMapTheme

enum class Tab(val label: String, val glyph: String) { PULSE("Pulse", "◉"), APPS("Apps", "▦"), NIGHT("Night", "☾"), ALERTS("Alerts", "!"), MORE("More", "⋯") }

/** Where the person is. Plain state so the activity can wire the system back gesture to [back]. */
@Stable
class Nav {
    var tab by mutableStateOf(Tab.PULSE)
    var more by mutableStateOf(MorePage.MENU)
    /** Search was opened from Apps, so going back goes there. */
    private var searchFromApps = false

    fun searchFromApps() { searchFromApps = true; more = MorePage.SEARCH; tab = Tab.MORE }

    fun leaveMorePage() { if (more == MorePage.SEARCH && searchFromApps) tab = Tab.APPS; searchFromApps = false; more = MorePage.MENU }

    fun canGoBack(detailOpen: Boolean, todayOpen: Boolean = false) = detailOpen || todayOpen || (tab == Tab.MORE && more != MorePage.MENU) || tab != Tab.PULSE

    fun back(actions: UiActions, detailOpen: Boolean, todayOpen: Boolean = false) {
        when {
            detailOpen -> actions.closeApp()
            todayOpen -> actions.closeToday()
            tab == Tab.MORE && more != MorePage.MENU -> leaveMorePage()
            else -> tab = Tab.PULSE
        }
    }
}

/** The whole app as a function of [Screens]. Used by MainActivity and by the desktop screenshot check. */
@Composable
fun TrackerMapUi(s: Screens, actions: UiActions, nav: Nav) {
    TrackerMapTheme {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalRoomy provides (maxWidth.value / LocalDensity.current.fontScale >= 345)) { Pages(s, actions, nav) }
        }
    }
}

@Composable
private fun Pages(s: Screens, actions: UiActions, nav: Nav) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.Top, Palette.Void, Palette.Void)))) {
        // Above everything, the first screens too: history comes in best before monitoring starts.
        if (s.move.open) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { MoveScreen(s.move, s.pulse.vpnOn, s.onboarded, actions) }
            return@Box
        }
        if (!s.onboarded) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { OnboardingScreen(s.pulse, actions, s.move) }
            return@Box
        }
        if (!s.setupDone) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { SetupScreen(s.settings, actions) }
            return@Box
        }
        val pad = PaddingValues(start = 18.dp, end = 18.dp, bottom = 110.dp)
        val detail = s.detail
        // What each open page shows, kept so the page that is leaving still shows its own content while it goes.
        val lastDetail = remember { mutableStateOf(detail) }
        if (detail != null) SideEffect { lastDetail.value = detail }
        val lastToday = remember { mutableStateOf(s.today) }
        if (s.today.kind != null) SideEffect { lastToday.value = s.today }
        val page = if (detail != null) "detail" else if (s.today.kind != null) "today" else if (nav.tab == Tab.MORE) nav.tab.name + nav.more.name else nav.tab.name
        // Going back from an app's page finds the list where it was left. A page that was closed starts at its top next time.
        val places = rememberSaveableStateHolder()
        LaunchedEffect(page) {
            if (page != "detail") {
                places.removeState("detail")
                if (page != "today") places.removeState("today")
                for (m in MorePage.entries) if (m != MorePage.MENU && page != Tab.MORE.name + m.name) places.removeState(Tab.MORE.name + m.name)
            }
        }
        AnimatedContent(
            targetState = page,
            // A page that opens on top comes in from the side and leaves the same way; tabs just change.
            transitionSpec = {
                val deep = depth(targetState) - depth(initialState)
                if (deep == 0) fadeIn(tween(160)) togetherWith fadeOut(tween(110))
                else (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 10 * deep.coerceIn(-1, 1) }) togetherWith
                    (fadeOut(tween(120)) + slideOutHorizontally(tween(220)) { -it / 10 * deep.coerceIn(-1, 1) })
            }, label = "screen",
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
        ) { key ->
            places.SaveableStateProvider(key) {
                val shown = detail ?: lastDetail.value
                val tab = Tab.entries.firstOrNull { key.startsWith(it.name) } ?: nav.tab
                if (key == "detail" && shown != null) {
                    AppDetailScreen(shown, actions, pad)
                } else if (key == "today") {
                    TodayScreen(if (s.today.kind != null) s.today else lastToday.value, actions, pad)
                } else when (tab) {
                    Tab.PULSE -> PulseScreen(s.pulse, actions, onOpenAlerts = { nav.tab = Tab.ALERTS }, onOpenApps = { nav.tab = Tab.APPS }, contentPadding = pad, history = s.history, move = s.move)
                    Tab.APPS -> AppsScreen(s.apps, s.sort, s.showSystem, actions, pad) { nav.searchFromApps() }
                    Tab.NIGHT -> NightScreen(s.night, actions, pad)
                    Tab.ALERTS -> AlertsScreen(s.alerts, s.contacts, s.dismissed, actions, pad)
                    Tab.MORE -> when (MorePage.entries.firstOrNull { it.name == key.removePrefix(tab.name) } ?: nav.more) {
                        MorePage.MENU -> MoreMenu({ nav.more = it }, pad)
                        MorePage.SCAN -> ScanScreen(s.scan, actions, { nav.more = MorePage.MENU }, pad)
                        MorePage.RECEIPT -> ReceiptScreen(s.receipt, actions, { nav.more = MorePage.MENU }, pad)
                        MorePage.SETTINGS -> SettingsScreen(s.settings, actions, { nav.more = MorePage.MENU }, pad)
                        MorePage.SEARCH -> SearchScreen(s.search, actions, { nav.leaveMorePage() }, pad)
                    }
                }
            }
        }
        BottomBar(nav, s.alerts.size, Modifier.align(Alignment.BottomCenter)) { t ->
            if (s.detail != null) actions.closeApp()
            if (s.today.kind != null) actions.closeToday()
            if (nav.tab == Tab.MORE && (t == Tab.MORE || nav.more == MorePage.SEARCH)) nav.leaveMorePage()
            nav.tab = t
        }
    }
}

private fun depth(key: String) = when { key == "detail" -> 3; key == "today" -> 2; key.startsWith(Tab.MORE.name) && !key.endsWith(MorePage.MENU.name) -> 1; else -> 0 }

/** A floating glass bar. */
@Composable
private fun BottomBar(nav: Nav, alertCount: Int, modifier: Modifier, onTab: (Tab) -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Palette.Bar)
            .border(1.dp, if (Palette.isLight) Palette.Edge else Palette.Muted.copy(alpha = 0.3f), RoundedCornerShape(28.dp))
            .padding(vertical = 8.dp),
    ) {
        for (t in Tab.entries) {
            val on = nav.tab == t
            val fill by animateColorAsState(if (on) Palette.Cyan.copy(alpha = 0.14f) else Color.Transparent, tween(160), label = "tab")
            Column(
                Modifier.weight(1f).padding(horizontal = 4.dp).tap("Open ${t.label}", corner = 18.dp, role = Role.Tab) { onTab(t) }
                    .semantics { selected = on; if (t == Tab.ALERTS && alertCount > 0) stateDescription = "$alertCount to look at" }
                    .background(fill).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Text(t.glyph, color = if (on) Palette.Cyan else Palette.Muted, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (t == Tab.ALERTS && alertCount > 0) {
                        Box(Modifier.offset(x = 10.dp, y = (-2).dp).size(8.dp).clip(CircleShape).background(Palette.Magenta))
                    }
                }
                FitText(t.label, Type.Label.copy(letterSpacing = 0.sp, color = if (on) Palette.Cyan else Palette.Muted, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), smallest = 8f)
            }
        }
    }
}
