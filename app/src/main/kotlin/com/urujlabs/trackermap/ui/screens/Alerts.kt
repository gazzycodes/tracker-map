package com.urujlabs.trackermap.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.ui.components.ActionButton
import com.urujlabs.trackermap.ui.components.AppIcon
import com.urujlabs.trackermap.ui.components.EmptyNote
import com.urujlabs.trackermap.ui.components.GlassCard
import com.urujlabs.trackermap.ui.components.ScreenTitle
import com.urujlabs.trackermap.ui.model.AlertUi
import com.urujlabs.trackermap.ui.model.FirstContactUi
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.OpenRow
import com.urujlabs.trackermap.ui.components.Segments
import com.urujlabs.trackermap.ui.components.SmallButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import com.urujlabs.trackermap.ui.theme.Type

private enum class AlertsTab(val label: String) { NOW("To look at"), SERVERS("New servers"), IGNORED("Ignored") }

/** Three lists side by side instead of one after the other, so none sits under another that keeps growing. */
@Composable
fun AlertsScreen(alerts: List<AlertUi>, contacts: List<FirstContactUi>, dismissed: List<AlertUi>, actions: UiActions, contentPadding: PaddingValues) {
    // The alert just ignored, offered back for a few seconds.
    var undo by remember { mutableStateOf<AlertUi?>(null) }
    LaunchedEffect(undo) { if (undo != null) { delay(6_000); undo = null } }
    var tab by rememberSaveable { mutableStateOf(AlertsTab.NOW) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { ScreenTitle("Alerts", if (alerts.isEmpty()) "All quiet" else "${alerts.size} to look at") }
        item {
            Segments(AlertsTab.entries, tab, { t ->
                val n = when (t) { AlertsTab.NOW -> alerts.size; AlertsTab.SERVERS -> contacts.size; AlertsTab.IGNORED -> dismissed.size }
                "${t.label} ($n)"
            }, Modifier.padding(top = 6.dp, bottom = 12.dp), does = "Show this list") { tab = it }
        }
        undo?.let { u ->
            item(key = "undo") {
                GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ignored: ${u.title}", color = Palette.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        SmallButton("Undo") { actions.restoreAlert(u.key); undo = null }
                    }
                }
            }
        }
        when (tab) {
            AlertsTab.NOW -> {
                if (alerts.isEmpty()) item { EmptyNote("Nothing needs you. You'll hear about new trackers after updates, night-time uploads, spyware signs and data spikes here.") }
                items(alerts, key = { it.key }) { a -> AlertCard(a, actions) { undo = a }; Spacer(Modifier.size(10.dp)) }
            }
            AlertsTab.SERVERS -> {
                item { Text("Servers that apps contacted for the first time in the last 2 days.", color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                if (contacts.isEmpty()) item { EmptyNote("No app has contacted a new server in the last 2 days.") }
                items(contacts, key = { "fc" + it.appLabel + it.pkg + it.domain }) { c ->
                    OpenRow("Open the app", c.pkg?.let { p -> { actions.openApp(p) } }, vertical = 6.dp) {
                        Text(c.flag, color = Palette.Text, fontSize = 14.sp)
                        Spacer(Modifier.width(10.dp))
                        // A bare address says little; lead with who runs it and keep the address small.
                        val bare = isAddress(c.domain)
                        val head = if (bare) c.owner.ifBlank { "an unnamed server" } else c.domain
                        val sub = if (bare) c.domain else c.owner
                        Column(Modifier.weight(1f)) {
                            Text("${c.appLabel} → $head", color = if (c.isTracker) Palette.Amber else Palette.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sub, style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(c.whenText, style = Type.Mono.copy(fontSize = 11.sp))
                    }
                }
            }
            AlertsTab.IGNORED -> {
                if (dismissed.isEmpty()) item { EmptyNote("Alerts you ignore go here, so you can bring one back.") }
                items(dismissed, key = { "d" + it.key }) { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.title, color = Palette.Text, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(a.appLabel, a.whenText).joinToString(" · "), style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        SmallButton("Restore") { actions.restoreAlert(a.key) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCard(a: AlertUi, actions: UiActions, onIgnored: () -> Unit) {
    val c = Palette.severity(a.severity)
    GlassCard(Modifier.fillMaxWidth(), accent = c) {
        Row(verticalAlignment = Alignment.Top) {
            AppIcon(a.pkg, a.appLabel ?: "!", 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
                Text(a.whenText, style = Type.Mono.copy(color = c))
            }
        }
        if (a.body.isNotBlank()) Text(a.body, color = Palette.Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
        Buttons(Modifier.padding(top = 12.dp)) {
            for (act in a.actions.take(3)) {
                val (label, col) = when (act) {
                    AlertAction.BLOCK_APP -> "Block" to Palette.Magenta
                    AlertAction.BLOCK_COMPANY -> "Block company" to Palette.Magenta
                    AlertAction.QUARANTINE -> "Quarantine" to Palette.Amber
                    AlertAction.IGNORE -> "Ignore" to Palette.Muted
                    AlertAction.OPEN_APP_DETAIL -> "Details" to Palette.Cyan
                    AlertAction.UNINSTALL -> "Uninstall" to Palette.Magenta
                    AlertAction.OPEN_SETTINGS -> "App settings" to Palette.Cyan
                }
                ActionButton(label, col) {
                    actions.alertAction(a.key, act, a.pkg)
                    if (act == AlertAction.IGNORE) onIgnored()
                }
            }
        }
    }
}

/** True for an IPv4 or IPv6 address rather than a site name. */
internal fun isAddress(s: String): Boolean = s.contains(':') || (s.isNotEmpty() && s.all { it.isDigit() || it == '.' })
