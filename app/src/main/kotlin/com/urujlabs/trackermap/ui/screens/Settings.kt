package com.urujlabs.trackermap.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import com.urujlabs.trackermap.ui.components.LocalRoomy
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.urujlabs.trackermap.core.insight.PlanKind
import com.urujlabs.trackermap.core.insight.Plan
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.components.ActionButton
import com.urujlabs.trackermap.ui.components.GlassCard
import com.urujlabs.trackermap.ui.components.KeyValue
import com.urujlabs.trackermap.ui.components.Pill
import com.urujlabs.trackermap.ui.components.SectionLabel
import com.urujlabs.trackermap.ui.components.ToggleRow
import com.urujlabs.trackermap.ui.model.SettingsState
import com.urujlabs.trackermap.ui.model.SystemScreen
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.Dot
import com.urujlabs.trackermap.ui.components.SmallButton
import com.urujlabs.trackermap.ui.components.tap
import com.urujlabs.trackermap.ui.theme.Look
import com.urujlabs.trackermap.ui.theme.colorsFor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import com.urujlabs.trackermap.ui.theme.Type

@Composable
fun SettingsScreen(s: SettingsState, actions: UiActions, onBack: () -> Unit, contentPadding: PaddingValues) {
    var confirmClear by remember { mutableStateOf(false) }
    fun set(f: (SettingsState) -> SettingsState) = actions.updateSettings(f)
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = contentPadding) {
        item { BackRow("Settings", onBack) }
        // Straight to a section, since the page is long. Each section is two items: its name and its card.
        item {
            Buttons(Modifier.padding(top = 14.dp)) {
                SECTIONS.forEachIndexed { i, name -> SmallButton(name, does = "Go to $name") { scope.launch { list.animateScrollToItem(2 + i * 2) } } }
            }
        }

        item { SectionLabel("Look") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                for (l in Look.entries) LookRow(l, s.look == l) { set { it.copy(look = l) } }
            }
        }

        item { SectionLabel("Your mobile plan") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    "For the SIM that carries your mobile data, with any phone company. Wi-Fi, hotspots and roaming are shown on their own and never taken out of it.",
                    color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp,
                )
                Text("My data limit is", color = Palette.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                // Short labels so all three fit on the narrowest phone without scrolling sideways.
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Per day", s.planKind == PlanKind.PER_DAY) { set { it.copy(planKind = PlanKind.PER_DAY) } }
                    Pill("Per month", s.planKind == PlanKind.PER_MONTH) { set { it.copy(planKind = PlanKind.PER_MONTH) } }
                    Pill("Unlimited", s.planKind == PlanKind.UNLIMITED) { set { it.copy(planKind = PlanKind.UNLIMITED) } }
                }
                when (s.planKind) {
                    PlanKind.PER_DAY -> Fields { share ->
                        NumberField("GB a day", s.planGbPerDay, share(1f), min = 0.1) { v -> set { it.copy(planGbPerDay = v) } }
                        NumberField("Days the pack lasts", s.planDays.toDouble(), share(1f), min = 1.0, whole = true) { v -> set { it.copy(planDays = v.toInt()) } }
                    }
                    PlanKind.PER_MONTH -> Fields { share ->
                        NumberField("GB a month", s.planGbPerMonth, share(1f), min = 0.1) { v -> set { it.copy(planGbPerMonth = v) } }
                        NumberField("Starts again on day", s.planResetDay.toDouble(), share(1f), min = 1.0, max = 28.0, whole = true) { v -> set { it.copy(planResetDay = v.toInt()) } }
                    }
                    PlanKind.UNLIMITED -> Text(
                        "Tracker Map shows how much you use, with no plan warnings. Limits you set for single apps still work.",
                        color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (s.planKind != PlanKind.UNLIMITED) {
                    Fields { share ->
                        NumberField(if (s.planKind == PlanKind.PER_DAY) "Price of the pack" else "Price a month", s.planRupees, share(2f), min = 0.0) { v -> set { it.copy(planRupees = v) } }
                        TextSetting("Currency", s.currency, share(1f)) { v -> set { it.copy(currency = v) } }
                    }
                    val plan = Plan(s.planRupees, s.planGbPerDay, s.planDays, s.unlimited5g, s.planKind, s.planGbPerMonth, s.planResetDay, s.currency)
                    if (plan.showsCost) KeyValue("So 1 GB costs you", plan.money(plan.pricePerGb), Palette.Amber)
                    else Text("Leave the price at 0 to see data only, without money.", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
                val askPhone = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                ) { actions.phoneAccessChanged() }
                ToggleRow(
                    "My plan has unlimited 5G",
                    "Data used while your phone shows 5G is shown on its own and not counted against your plan or its cost. Works with any phone company.",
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

        item { SectionLabel("Keep running in the background") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                KeyValue("Runs without battery limits", if (s.batteryExempt) "Yes" else "Not yet", if (s.batteryExempt) Palette.Cyan else Palette.Amber)
                Text(
                    if (s.batteryExempt) "Android won't stop Tracker Map to save battery, so nights and uploads are never missed."
                    else "Android may stop Tracker Map in the background to save battery, and it then misses what apps do at night.",
                    color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp),
                )
                Buttons(Modifier.padding(top = 10.dp)) {
                    if (!s.batteryExempt) ActionButton("Allow", filled = true) { actions.requestBatteryExemption() }
                    ActionButton("App settings", Palette.Muted) { actions.openSystemSettings(SystemScreen.APP_DETAILS) }
                }
                Text(
                    "In App settings, also set Battery to Unrestricted (or turn on Allow background usage).",
                    color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 8.dp),
                )
                MakerSteps(s, actions)
                Spacer(Modifier.height(12.dp))
                KeyValue(
                    "Always-on VPN",
                    when (s.alwaysOn) { true -> "On"; false -> "Off"; null -> "Unknown" },
                    if (s.alwaysOn == true) Palette.Cyan else Palette.Muted,
                )
                Text(
                    if (s.alwaysOn == true) "Android itself keeps Tracker Map running and restarts it if it stops."
                    else "The strongest setting: Android itself restarts Tracker Map if it stops. In VPN settings, tap the gear next to Tracker Map and turn on Always-on VPN.",
                    color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp),
                )
                if (s.alwaysOn != true) Row(Modifier.padding(top = 10.dp)) {
                    ActionButton("VPN settings", Palette.Muted) { actions.openSystemSettings(SystemScreen.VPN) }
                }
                if (s.lastStop != null) Text(
                    s.lastStop, color = Palette.Amber, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 10.dp),
                )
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
                if (s.mutedApps > 0) Text(
                    "${s.mutedApps} app${if (s.mutedApps == 1) " is" else "s are"} muted. Open an app's page to change it.",
                    color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp),
                )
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
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Cyan, unfocusedBorderColor = Palette.Muted),
                )
                if (server != s.crowdServer) ActionButton("Save", modifier = Modifier.padding(top = 8.dp)) { set { it.copy(crowdServer = server, crowdOptIn = it.crowdOptIn && server.isNotBlank()) } }
            }
        }

        item { SectionLabel("Your data") }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                KeyValue("Single connections kept", "${s.historyDays} days")
                Text("Totals for each day are kept for good: see Week, Month, Year and All time on Pulse.", color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
                KeyValue("Edition", s.storeLabel + if (s.isPro) " · all features" else "")
                Buttons(Modifier.padding(top = 10.dp)) {
                    ActionButton("Export CSV") { actions.exportCsv() }
                    ActionButton("Share PCAP") { actions.sharePcap() }
                }
                Text("Move from the old app or another phone", color = Palette.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
                Text("Step by step: blocks, settings, totals and connections, with a check that every day arrived.", color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
                Row(Modifier.padding(top = 8.dp)) { ActionButton("Bring history in") { actions.openMove(true) } }
                Text("Blocks, settings and daily totals", color = Palette.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
                Text("Save them to a file to keep a copy or move them to another phone. The file also names the companies and countries your apps reached. Import also takes a file from Export CSV and puts those connections back.", color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
                Buttons(Modifier.padding(top = 8.dp)) {
                    ActionButton("Export") { actions.exportBackup() }
                    ActionButton("Import") { actions.importBackup() }
                }
                ActionButton("Run setup again", Palette.Muted, modifier = Modifier.padding(top = 10.dp)) { actions.restartSetup() }
                Row(Modifier.padding(top = 10.dp)) {
                    if (!confirmClear) ActionButton("Clear history", Palette.Magenta) { confirmClear = true }
                    else ActionButton("Tap again to delete history and totals", Palette.Magenta, filled = true) { confirmClear = false; actions.clearHistory() }
                }
                Text("Everything stays on this phone unless you share it or turn on community scores.", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }
        item {
            Text("Tracker Map ${s.version}, made by URUJ Labs", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 20.dp))
        }
        item {
            Text(s.dataNotice, color = Palette.Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** The sections in the order they come, by the short names on the buttons at the top. */
private val SECTIONS = listOf("Look", "Plan", "Background", "Blocking", "Alerts", "Laptop", "Scores", "Your data")

/** One look to pick, with a small sample of its real colours. */
@Composable
private fun LookRow(l: Look, picked: Boolean, onPick: () -> Unit) {
    val c = colorsFor(l)
    Row(
        Modifier.fillMaxWidth().tap("Use the ${l.label} look", role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onPick)
            .semantics { selected = picked }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).background(c.void).border(if (picked) 2.dp else 1.dp, if (picked) Palette.Cyan else Palette.Muted.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) { for (x in listOf(c.text, c.cyan, c.amber, c.magenta)) Dot(x, 9.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(l.label, color = Palette.Text, fontSize = 15.sp, fontWeight = if (picked) androidx.compose.ui.text.font.FontWeight.SemiBold else null)
            Text(l.blurb, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.RadioButton(picked, onClick = null, colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = Palette.Cyan, unselectedColor = Palette.Muted))
    }
}

private fun trim(d: Double) = if (d == d.toInt().toDouble()) d.toInt().toString() else d.toString()

/** Two boxes side by side, or one above the other where their names wouldn't fit. */
@Composable
internal fun Fields(content: @Composable (share: @Composable (Float) -> Modifier) -> Unit) {
    if (LocalRoomy.current) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content { Modifier.weight(it) } }
    else Column { content { Modifier.fillMaxWidth() } }
}

/** A typed number that is saved as soon as it is valid, so any plan anywhere fits. */
@Composable
internal fun NumberField(label: String, value: Double, modifier: Modifier, min: Double, max: Double = 1e7, whole: Boolean = false, onValue: (Double) -> Unit) {
    val shown = if (whole) value.toInt().toString() else trim(value)
    var text by remember { mutableStateOf(shown) }
    // Follow a change made elsewhere, but leave half-typed numbers like "2." alone.
    androidx.compose.runtime.LaunchedEffect(shown) { if (text.replace(',', '.').toDoubleOrNull() != value) text = shown }
    val parsed = text.replace(',', '.').toDoubleOrNull()
    val ok = parsed != null && parsed in min..max && (!whole || parsed % 1.0 == 0.0)
    OutlinedTextField(
        text, { t -> text = t; t.replace(',', '.').toDoubleOrNull()?.takeIf { it in min..max && (!whole || it % 1.0 == 0.0) }?.let(onValue) },
        label = { Text(label, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, singleLine = true, isError = !ok,
        keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal),
        modifier = modifier.padding(top = 8.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Cyan, unfocusedBorderColor = Palette.Muted),
    )
}

@Composable
internal fun TextSetting(label: String, value: String, modifier: Modifier, onValue: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    androidx.compose.runtime.LaunchedEffect(value) { if (text.trim() != value) text = value }
    OutlinedTextField(
        text, { t -> text = t.take(4); if (text.isNotBlank()) onValue(text.trim()) },
        label = { Text(label, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, singleLine = true,
        modifier = modifier.padding(top = 8.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Cyan, unfocusedBorderColor = Palette.Muted),
    )
}

/** The extra settings this phone's maker adds, each with a button to its own screen where one can be opened. */
@Composable
internal fun MakerSteps(s: SettingsState, actions: UiActions) {
    if (s.makerSteps.isEmpty()) return
    Spacer(Modifier.height(14.dp))
    Text("On your ${s.makerName} phone", color = Palette.Text, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    Text(
        "${s.makerName} adds its own limits that can close Tracker Map even with the settings above. Check these too:",
        color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp),
    )
    s.makerSteps.forEachIndexed { i, st ->
        Text("${i + 1}. ${st.title}", color = Palette.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
        Text(st.how, color = Palette.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
        if (st.canOpen) ActionButton("Open", Palette.Muted, modifier = Modifier.padding(top = 6.dp)) { actions.openMakerStep(i) }
    }
    s.makerHelpUrl?.let { url ->
        ActionButton("More help for this phone", Palette.Muted, modifier = Modifier.padding(top = 12.dp)) { actions.openWeb(url) }
    }
}
