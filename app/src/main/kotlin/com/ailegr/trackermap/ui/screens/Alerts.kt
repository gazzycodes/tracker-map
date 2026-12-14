package com.ailegr.trackermap.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.clickable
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
import com.ailegr.trackermap.core.model.AlertAction
import com.ailegr.trackermap.ui.components.ActionButton
import com.ailegr.trackermap.ui.components.AppIcon
import com.ailegr.trackermap.ui.components.EmptyNote
import com.ailegr.trackermap.ui.components.GlassCard
import com.ailegr.trackermap.ui.components.ScreenTitle
import com.ailegr.trackermap.ui.components.SectionLabel
import com.ailegr.trackermap.ui.model.AlertUi
import com.ailegr.trackermap.ui.model.FirstContactUi
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type

@Composable
fun AlertsScreen(alerts: List<AlertUi>, contacts: List<FirstContactUi>, dismissed: List<AlertUi>, actions: UiActions, contentPadding: PaddingValues) {
    // The alert just ignored, offered back for a few seconds.
    var undo by remember { mutableStateOf<AlertUi?>(null) }
    LaunchedEffect(undo) { if (undo != null) { delay(6_000); undo = null } }
    var showDismissed by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { ScreenTitle("Alerts", if (alerts.isEmpty()) "All quiet" else "${alerts.size} to look at") }
        undo?.let { u ->
            item(key = "undo") {
                GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ignored: ${u.title}", color = Palette.Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        ActionButton("Undo") { actions.restoreAlert(u.key); undo = null }
                    }
                }
            }
        }
        if (alerts.isEmpty()) item { EmptyNote("Nothing needs you. You'll hear about new trackers after updates, night-time uploads, spyware signs and data spikes here.") }
        items(alerts, key = { it.key }) { a -> AlertCard(a, actions) { undo = a }; Spacer(Modifier.size(10.dp)) }
        if (contacts.isNotEmpty()) {
            item { SectionLabel("New servers, last 2 days") }
            items(contacts, key = { "fc" + it.appLabel + it.domain }) { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.flag, fontSize = 14.sp)
                    Spacer(Modifier.width(10.dp))
                    // A bare address says little; lead with who runs it and keep the address small.
                    val bare = isAddress(c.domain)
                    val head = if (bare) c.owner.ifBlank { "an unnamed server" } else c.domain
                    val sub = if (bare) c.domain else c.owner
                    Column(Modifier.weight(1f)) {
                        Text("${c.appLabel} → $head", color = if (c.isTracker) Palette.Amber else Palette.Text, fontSize = 13.sp, maxLines = 1)
                        Text(sub, style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1)
                    }
                    Text(c.whenText, style = Type.Mono.copy(fontSize = 11.sp))
                }
            }
        }
        if (dismissed.isNotEmpty()) {
            item(key = "dismissed-head") {
                Row(
                    Modifier.fillMaxWidth().clickable { showDismissed = !showDismissed }.padding(top = 18.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("IGNORED (${dismissed.size})", style = Type.Label, modifier = Modifier.weight(1f))
                    Text(if (showDismissed) "Hide" else "Show", color = Palette.Cyan, fontSize = 13.sp)
                }
            }
            if (showDismissed) items(dismissed, key = { "d" + it.key }) { a ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.title, color = Palette.Muted, fontSize = 13.sp, maxLines = 2)
                        Text(listOfNotNull(a.appLabel, a.whenText).joinToString(" · "), style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1)
                    }
                    ActionButton("Restore", Palette.Cyan) { actions.restoreAlert(a.key) }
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
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
