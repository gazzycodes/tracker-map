package com.ailegr.trackermap.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.core.insight.Format
import com.ailegr.trackermap.ui.components.ActionButton
import com.ailegr.trackermap.ui.components.GlassCard
import com.ailegr.trackermap.ui.components.KeyValue
import com.ailegr.trackermap.ui.components.Pill
import com.ailegr.trackermap.ui.components.SectionLabel
import com.ailegr.trackermap.ui.components.ToggleRow
import com.ailegr.trackermap.ui.model.SettingsState
import com.ailegr.trackermap.ui.model.SystemScreen
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type

@Composable
fun SettingsScreen(s: SettingsState, actions: UiActions, onBack: () -> Unit, contentPadding: PaddingValues) {
    var confirmClear by remember { mutableStateOf(false) }
    fun set(f: (SettingsState) -> SettingsState) = actions.updateSettings(f)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { BackRow("Settings", onBack) }

        item { SectionLabel("Your mobile plan") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Used to count data in rupees.", color = Palette.Muted, fontSize = 13.sp)
                PlanChoices("Price", listOf(155.0, 199.0, 249.0, 299.0, 349.0, 449.0, 599.0), s.planRupees, { "₹" + it.toInt() }) { v -> set { it.copy(planRupees = v) } }
                PlanChoices("Data a day", listOf(1.0, 1.5, 2.0, 2.5, 3.0), s.planGbPerDay, { "${trim(it)} GB" }) { v -> set { it.copy(planGbPerDay = v) } }
                PlanChoices("Days", listOf(28.0, 30.0, 56.0, 84.0), s.planDays.toDouble(), { "${it.toInt()}" }) { v -> set { it.copy(planDays = v.toInt()) } }
                val perGb = s.planRupees / (s.planGbPerDay * s.planDays).coerceAtLeast(0.1)
                KeyValue("So 1 GB costs you", Format.rupees(perGb), Palette.Amber)
                val askPhone = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                ) { actions.phoneAccessChanged() }
                ToggleRow(
                    "My plan has unlimited 5G",
                    "Data used while your phone shows 5G is shown on its own and not counted against your daily data or in rupees. Works with any SIM company.",
                    s.unlimited5g,
                ) { v ->
                    set { it.copy(unlimited5g = v) }
                    if (v && !s.phoneAccess) askPhone.launch(android.Manifest.permission.READ_PHONE_STATE)
                }
                if (s.unlimited5g && !s.phoneAccess) {
                    Text("Allow phone access so Tracker Map can tell 5G from 4G. Until then all mobile data counts.", color = Palette.Amber, fontSize = 12.sp, lineHeight = 16.sp)
                    ActionButton("Allow phone access") { askPhone.launch(android.Manifest.permission.READ_PHONE_STATE) }
                }
            }
        }

        item { SectionLabel("Seeing and blocking") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                ToggleRow("Show names for QUIC traffic", "Blocks QUIC so apps fall back to connections where the server name is visible. Apps keep working.", s.blockQuic) { v -> set { it.copy(blockQuic = v) } }
                ToggleRow(
                    "Block known trackers", if (s.fullBlockingAvailable) "Stops connections to advertising and analytics companies in every app." else "Available in the open-source build. This build blocks whole apps.",
                    s.blockTrackers && s.fullBlockingAvailable, enabled = s.fullBlockingAvailable,
                ) { v -> set { it.copy(blockTrackers = v) } }
                ToggleRow("Quarantine new apps", "A newly installed app stays offline until you let it out.", s.quarantineNewApps) { v -> set { it.copy(quarantineNewApps = v) } }
                ToggleRow("Record packets (PCAP)", "For experts: saves raw packets to share with Wireshark. Takes effect on the next start.", s.capturePcap) { v -> set { it.copy(capturePcap = v) } }
            }
        }

        item { SectionLabel("Tell me when") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                ToggleRow("An update adds trackers", null, s.notifyNewTrackers) { v -> set { it.copy(notifyNewTrackers = v) } }
                ToggleRow("An app is busy at night", null, s.notifyNight) { v -> set { it.copy(notifyNight = v) } }
                ToggleRow("Something looks unsafe", "Loan-app uploads, spyware signs, data spikes, budgets.", s.notifySafety) { v -> set { it.copy(notifySafety = v) } }
                ActionButton("Notification settings", Palette.Muted, modifier = Modifier.padding(top = 6.dp)) { actions.openSystemSettings(SystemScreen.NOTIFICATIONS) }
            }
        }

        item { SectionLabel("On your laptop") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                ToggleRow("Desktop live view", "Watch the live feed in a browser on the same Wi-Fi. Only your home network can reach it, and it needs the key in the address.", s.desktopServer) { v -> set { it.copy(desktopServer = v) } }
                if (s.desktopServer) Text(s.desktopAddress ?: "Connect to Wi-Fi to get an address.", style = Type.Mono.copy(color = Palette.Cyan, fontSize = 13.sp), modifier = Modifier.padding(top = 4.dp))
            }
        }

        item { SectionLabel("Community scores") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                ToggleRow(
                    "Share anonymous app reports", "Sends, for each app version: which tracker domains and companies it used, rough data size and countries. Never your name, your IPs, or the sites you visit.",
                    s.crowdOptIn, enabled = s.crowdServer.isNotBlank(),
                ) { v -> set { it.copy(crowdOptIn = v) } }
                var server by remember(s.crowdServer) { mutableStateOf(s.crowdServer) }
                OutlinedTextField(
                    server, { server = it }, label = { Text("Server address (https)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Cyan, unfocusedBorderColor = Palette.Edge),
                )
                if (server != s.crowdServer) ActionButton("Save", modifier = Modifier.padding(top = 8.dp)) { set { it.copy(crowdServer = server, crowdOptIn = it.crowdOptIn && server.isNotBlank()) } }
            }
        }

        item { SectionLabel("Your data") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                KeyValue("History kept", "${s.historyDays} days")
                KeyValue("Edition", s.storeLabel + if (s.isPro) " · all features" else "")
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Export CSV") { actions.exportCsv() }
                    ActionButton("Share PCAP") { actions.sharePcap() }
                }
                Row(Modifier.padding(top = 10.dp)) {
                    if (!confirmClear) ActionButton("Clear history", Palette.Magenta) { confirmClear = true }
                    else ActionButton("Tap again to delete all history", Palette.Magenta, filled = true) { confirmClear = false; actions.clearHistory() }
                }
                Text("Everything stays on this phone unless you share it or turn on community scores.", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }
        item {
            Text(s.dataNotice, color = Palette.Faint, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 20.dp))
        }
    }
}

private fun trim(d: Double) = if (d == d.toInt().toDouble()) d.toInt().toString() else d.toString()

@Composable
private fun PlanChoices(label: String, options: List<Double>, current: Double, fmt: (Double) -> String, onPick: (Double) -> Unit) {
    Text(label, color = Palette.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in options) Pill(fmt(o), kotlin.math.abs(o - current) < 0.01) { onPick(o) }
    }
}
