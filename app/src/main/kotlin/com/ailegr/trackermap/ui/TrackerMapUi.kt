package com.ailegr.trackermap.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.ailegr.trackermap.ui.model.Screens
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.screens.AlertsScreen
import com.ailegr.trackermap.ui.screens.AppDetailScreen
import com.ailegr.trackermap.ui.screens.AppsScreen
import com.ailegr.trackermap.ui.screens.MoreMenu
import com.ailegr.trackermap.ui.screens.MorePage
import com.ailegr.trackermap.ui.screens.NightScreen
import com.ailegr.trackermap.ui.screens.OnboardingScreen
import com.ailegr.trackermap.ui.screens.PulseScreen
import com.ailegr.trackermap.ui.screens.ReceiptScreen
import com.ailegr.trackermap.ui.screens.ScanScreen
import com.ailegr.trackermap.ui.screens.SettingsScreen
import com.ailegr.trackermap.ui.screens.SetupScreen
import com.ailegr.trackermap.ui.screens.SearchScreen
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.TrackerMapTheme

enum class Tab(val label: String, val glyph: String) { PULSE("Pulse", "◉"), APPS("Apps", "▦"), NIGHT("Night", "☾"), ALERTS("Alerts", "!"), MORE("More", "⋯") }

/** Where the person is. Plain state so the activity can wire the system back gesture to [back]. */
@Stable
class Nav {
    var tab by mutableStateOf(Tab.PULSE)
    var more by mutableStateOf(MorePage.MENU)

    fun canGoBack(detailOpen: Boolean) = detailOpen || (tab == Tab.MORE && more != MorePage.MENU) || tab != Tab.PULSE

    fun back(actions: UiActions, detailOpen: Boolean) {
        when {
            detailOpen -> actions.closeApp()
            tab == Tab.MORE && more != MorePage.MENU -> more = MorePage.MENU
            else -> tab = Tab.PULSE
        }
    }
}

/** The whole app as a function of [Screens]. Used by MainActivity and by the desktop screenshot check. */
@Composable
fun TrackerMapUi(s: Screens, actions: UiActions, nav: Nav) {
    TrackerMapTheme {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF071018), Palette.Void, Palette.Void)))) {
            if (!s.onboarded) {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { OnboardingScreen(s.pulse, actions) }
                return@Box
            }
            if (!s.setupDone) {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { SetupScreen(s.settings, actions) }
                return@Box
            }
            val pad = PaddingValues(start = 18.dp, end = 18.dp, bottom = 110.dp)
            val detail = s.detail
            AnimatedContent(
                targetState = if (detail != null) "detail" else s.let { nav.tab.name + nav.more.name },
                transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen",
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
            ) { key ->
                if (key == "detail" && detail != null) {
                    AppDetailScreen(detail, actions, pad)
                } else when (nav.tab) {
                    Tab.PULSE -> PulseScreen(s.pulse, actions, onOpenAlerts = { nav.tab = Tab.ALERTS }, contentPadding = pad)
                    Tab.APPS -> AppsScreen(s.apps, s.sort, s.showSystem, actions, pad)
                    Tab.NIGHT -> NightScreen(s.night, actions, pad)
                    Tab.ALERTS -> AlertsScreen(s.alerts, s.contacts, s.dismissed, actions, pad)
                    Tab.MORE -> when (nav.more) {
                        MorePage.MENU -> MoreMenu({ nav.more = it }, pad)
                        MorePage.SCAN -> ScanScreen(s.scan, actions, { nav.more = MorePage.MENU }, pad)
                        MorePage.RECEIPT -> ReceiptScreen(s.receipt, actions, { nav.more = MorePage.MENU }, pad)
                        MorePage.SETTINGS -> SettingsScreen(s.settings, actions, { nav.more = MorePage.MENU }, pad)
                        MorePage.SEARCH -> SearchScreen(s.search, actions, { nav.more = MorePage.MENU }, pad)
                    }
                }
            }
            BottomBar(nav, s.alerts.size, Modifier.align(Alignment.BottomCenter)) { t ->
                if (s.detail != null) actions.closeApp()
                if (t == Tab.MORE && nav.tab == Tab.MORE) nav.more = MorePage.MENU
                nav.tab = t
            }
        }
    }
}

/** A floating glass bar. */
@Composable
private fun BottomBar(nav: Nav, alertCount: Int, modifier: Modifier, onTab: (Tab) -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xF7080F15))
            .border(1.dp, Palette.Edge, RoundedCornerShape(28.dp))
            .padding(vertical = 8.dp),
    ) {
        for (t in Tab.entries) {
            val on = nav.tab == t
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable { onTab(t) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Text(t.glyph, color = if (on) Palette.Cyan else Palette.Muted, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (t == Tab.ALERTS && alertCount > 0) {
                        Box(Modifier.offset(x = 10.dp, y = (-2).dp).size(8.dp).clip(CircleShape).background(Palette.Magenta))
                    }
                }
                Text(t.label, color = if (on) Palette.Cyan else Palette.Muted, fontSize = 11.sp)
            }
        }
    }
}
