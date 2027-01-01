package com.urujlabs.trackermap.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.urujlabs.trackermap.ui.components.ConfirmDialog
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.ui.components.ActionButton
import com.urujlabs.trackermap.ui.components.AppIcon
import com.urujlabs.trackermap.ui.components.Dot
import com.urujlabs.trackermap.ui.components.fixedSp
import com.urujlabs.trackermap.ui.components.LocalRoomy
import com.urujlabs.trackermap.ui.components.GlassCard
import com.urujlabs.trackermap.ui.components.GradeBadge
import com.urujlabs.trackermap.ui.components.KeyValue
import com.urujlabs.trackermap.ui.components.Pill
import com.urujlabs.trackermap.ui.components.SectionLabel
import com.urujlabs.trackermap.ui.components.ToggleRow
import com.urujlabs.trackermap.ui.model.AppDetailState
import com.urujlabs.trackermap.ui.model.CompanyNode
import com.urujlabs.trackermap.ui.model.SystemScreen
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.components.BackButton
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.ShowAll
import com.urujlabs.trackermap.ui.components.SmallButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.saveable.rememberSaveable
import com.urujlabs.trackermap.ui.theme.Type
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** One app: who it talks to (as a web), its versions, and the controls to rein it in. */
@Composable
fun AppDetailScreen(d: AppDetailState, actions: UiActions, contentPadding: PaddingValues) = androidx.compose.runtime.key(d.pkg) {
    // Keyed by app: opening another app's page starts at its top, not where the last one was left.
    var allCompanies by rememberSaveable { mutableStateOf(false) }
    var allVersions by rememberSaveable { mutableStateOf(false) }
    var allServers by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { Header(d, actions) }
        item { Summary(d) }
        // What can be done about the app comes before the lists about it, which have no end in sight.
        item { SectionLabel("Controls") }
        item { Controls(d, actions) }
        if (d.permissions.isNotEmpty()) {
            item { SectionLabel("Personal data it can read") }
            item { Text(d.permissions.joinToString(" · "), color = Palette.Muted, fontSize = 13.sp, lineHeight = 19.sp) }
        }
        item { SectionLabel("Who it talks to") }
        if (d.companies.isNotEmpty()) {
            item { CompanyWeb(d) }
            items(if (allCompanies) d.companies else d.companies.take(FIRST_COMPANIES), key = { "c" + it.name }) { CompanyRow(it, d, actions) }
            item { ShowAll(d.companies.size, FIRST_COMPANIES, "companies", allCompanies) { allCompanies = it } }
        } else if (!d.loading) {
            item { Text("No connections in the last 7 days.", color = Palette.Muted) }
        }
        if (d.versions.isNotEmpty()) {
            item { SectionLabel("Versions") }
            items(if (allVersions) d.versions else d.versions.take(FIRST_VERSIONS), key = { "v" + it.versionName + it.whenText }) { v ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) { Dot(if (v.newTrackers.isNotEmpty()) Palette.Amber else Palette.Cyan, 8.dp) }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("${v.versionName} · ${v.whenText}", color = Palette.Text, fontSize = 14.sp)
                        if (v.newTrackers.isNotEmpty()) Text("Added: " + v.newTrackers.joinToString(", "), color = Palette.Amber, fontSize = 12.sp)
                        if (v.goneTrackers.isNotEmpty()) Text("Dropped: " + v.goneTrackers.joinToString(", "), color = Palette.Green, fontSize = 12.sp)
                    }
                }
            }
            item { ShowAll(d.versions.size, FIRST_VERSIONS, "versions", allVersions) { allVersions = it } }
        }
        if (d.domains.isNotEmpty()) {
            item { SectionLabel("Servers") }
            items(if (allServers) d.domains else d.domains.take(FIRST_SERVERS), key = { "d" + it.host }) { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.flag, color = Palette.Text, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.host, color = if (r.isTracker) Palette.Amber else Palette.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textDecoration = if (r.blocked) TextDecoration.LineThrough else null)
                        Text(listOfNotNull(r.owner, "own analytics".takeIf { r.ownAnalytics }, r.countryName.ifBlank { null }).joinToString(" · "),
                            style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${r.connections}×", style = Type.Mono)
                }
            }
            item { ShowAll(d.domains.size, FIRST_SERVERS, "servers", allServers) { allServers = it } }
        }
    }
}

private const val FIRST_COMPANIES = 6
private const val FIRST_VERSIONS = 3
private const val FIRST_SERVERS = 8

@Composable
private fun Header(d: AppDetailState, actions: UiActions) {
    val name = @Composable { modifier: Modifier ->
        Column(modifier) {
            Text(d.label, color = Palette.Text, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(d.versionName, d.installedText).filter { it.isNotBlank() }.joinToString(" · "), style = Type.Mono)
        }
    }
    val roomy = LocalRoomy.current
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BackButton({ actions.closeApp() })
        Spacer(Modifier.width(12.dp))
        AppIcon(d.pkg, d.label, 48.dp)
        Spacer(Modifier.width(14.dp))
        if (roomy) name(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        d.score?.let { GradeBadge(it.grade, 40.dp) }
    }
    if (!roomy) name(Modifier.padding(bottom = 10.dp))
}

@Composable
private fun Summary(d: AppDetailState) {
    GlassCard(Modifier.fillMaxWidth()) {
        KeyValue("Sent / received (7 days)", "${Format.bytes(d.totalUp)} / ${Format.bytes(d.totalDown)}")
        KeyValue("Sent with the screen off", Format.bytes(d.nightUpload), if (d.nightUpload > 5_000_000) Palette.Magenta else Palette.Text)
        d.mobileCost?.let { KeyValue("Mobile data cost", it, Palette.Amber) }
        d.score?.let { s ->
            KeyValue("Privacy score", "${s.score}/100", Palette.grade(s.grade))
            if (s.reasons.isNotEmpty()) {
                Spacer(Modifier.size(6.dp))
                Text(s.reasons.joinToString(". ") + ".", color = Palette.Muted, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
}

/** The app in the middle, each company around it; thicker lines mean more connections. */
@Composable
private fun CompanyWeb(d: AppDetailState) {
    val nodes = d.companies.take(14)
    val max = (nodes.maxOfOrNull { it.connections } ?: 1).toFloat()
    val measurer = rememberTextMeasurer()
    Box(Modifier.fillMaxWidth().aspectRatio(1.5f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val rx = size.width * 0.36f
            val ry = size.height * 0.36f
            drawCircle(Brush.radialGradient(listOf(Palette.Cyan.copy(alpha = 0.18f), Color.Transparent), c, size.height * 0.3f), size.height * 0.3f, c)
            // A name that would run into one already written is left to the list below.
            val written = mutableListOf<androidx.compose.ui.geometry.Rect>()
            nodes.forEachIndexed { i, n ->
                val ang = -Math.PI / 2 + 2 * Math.PI * i / nodes.size
                val p = Offset(c.x + (rx * cos(ang)).toFloat(), c.y + (ry * sin(ang)).toFloat())
                val col = when { n.blocked -> Palette.Grey; n.isTracker -> Palette.Amber; else -> Palette.Cyan }
                val w = 1f + 5f * (ln(1f + n.connections) / ln(1f + max))
                drawLine(col.copy(alpha = 0.55f), c, p, strokeWidth = w)
                drawCircle(col.copy(alpha = 0.18f), 14f + w * 2, p)
                drawCircle(col, 5f + w, p)
                val name = if (n.name.length > 14) n.name.take(13) + "…" else n.name
                val m = measurer.measure(name, Type.Mono.copy(fontSize = 10.sp, color = if (Palette.isLight) Palette.Text else col.copy(alpha = 0.9f)))
                val below = sin(ang) >= -0.2
                val tl = Offset(
                    (p.x - m.size.width / 2).coerceIn(0f, size.width - m.size.width),
                    if (below) p.y + 14f + w else p.y - 14f - w - m.size.height,
                )
                val place = androidx.compose.ui.geometry.Rect(tl, androidx.compose.ui.geometry.Size(m.size.width.toFloat(), m.size.height.toFloat()))
                if (written.none { it.overlaps(place) }) { drawText(m, topLeft = tl); written += place }
            }
            drawCircle(Palette.Deep, 26f, c)
            drawCircle(Palette.Cyan, 26f, c, style = Stroke(2f))
        }
        Text(d.label.take(1).uppercase(), color = Palette.Cyan, fontWeight = FontWeight.Bold, fontSize = 18.dp.fixedSp)
    }
}

@Composable
private fun CompanyRow(n: CompanyNode, d: AppDetailState, actions: UiActions) {
    val col = when { n.blocked -> Palette.Grey; n.isTracker -> Palette.Amber; else -> Palette.Cyan }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(col, 9.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(n.name, color = if (n.blocked) Palette.Grey else Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val what = listOfNotNull(n.category?.let { if (it == com.urujlabs.trackermap.core.intel.LocalNet.CATEGORY) "to devices on your network" else it.replace('_', ' ') }, "${n.connections}×", Format.bytes(n.bytes), n.countries.take(3).joinToString(" ").ifBlank { null })
            Text(what.joinToString(" · "), style = Type.Mono.copy(fontSize = 11.sp, color = col), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (d.controls.canBlockCompanies && n.companyId != null) {
            var ask by remember(n.name) { mutableStateOf(false) }
            val warning = blockWarning(n, d.label)
            // Content networks and the person's own DNS get a quieter button: blocking them is rarely what's wanted.
            val quiet = n.isCdn || n.isPrivateDns
            Spacer(Modifier.width(8.dp))
            SmallButton(
                if (n.blocked) "Unblock" else "Block",
                when { n.blocked -> Palette.Cyan; quiet -> Palette.Muted; else -> Palette.Magenta },
                does = "${if (n.blocked) "Unblock" else "Block"} ${n.name} for this app",
            ) { if (!n.blocked && warning != null) ask = true else actions.blockCompany(d.pkg, n.companyId, n.name, !n.blocked) }
            if (ask && warning != null) ConfirmDialog(
                title = "Block ${n.name} for ${d.label}?", body = warning, confirm = "Block anyway",
                onConfirm = { ask = false; actions.blockCompany(d.pkg, n.companyId, n.name, true) },
                onDismiss = { ask = false },
            )
        }
    }
}

private val budgetChoices = listOf(0, 50, 100, 250, 500, 1000)

/** The block switch in plain sight, the finer choices one tap away, and the way to Android's own page for the app. */
@Composable
private fun Controls(d: AppDetailState, actions: UiActions) {
    val c = d.controls
    var more by rememberSaveable { mutableStateOf(false) }
    // What is set among the folded choices, so nothing that blocks an app is ever out of sight.
    val set = listOfNotNull(
        "blocked on mobile data".takeIf { c.blockedMobile }, "blocked with the screen off".takeIf { c.blockedScreenOff }, "in quarantine".takeIf { c.quarantined },
        "limit ${size(c.budgetMb)} a day".takeIf { c.budgetMb > 0 }, "notifications off".takeIf { c.alertsMuted },
    )
    GlassCard(Modifier.fillMaxWidth()) {
        ToggleRow("Block always", "Cut this app off the internet.", c.blockedAlways) { actions.blockApp(d.pkg, it, c.blockedMobile, c.blockedScreenOff) }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("More controls", color = Palette.Text, fontSize = 15.sp)
                Text(
                    if (set.isEmpty()) "Mobile data, screen off, quarantine, daily limit, notifications." else "Now: " + set.joinToString(", ") + ".",
                    color = if (set.isEmpty()) Palette.Muted else Palette.Amber, fontSize = 12.sp, lineHeight = 16.sp,
                )
            }
            Spacer(Modifier.width(10.dp))
            SmallButton(if (more) "Hide" else "Show", does = if (more) "Hide more controls" else "Show more controls") { more = !more }
        }
        AnimatedVisibility(more) {
            Column(Modifier.padding(top = 4.dp)) {
                ToggleRow("Block on mobile data", "Let it online on Wi-Fi only.", c.blockedMobile) { actions.blockApp(d.pkg, c.blockedAlways, it, c.blockedScreenOff) }
                ToggleRow("Block with the screen off", "Stops uploads while you sleep or the phone is in your pocket.", c.blockedScreenOff) { actions.blockApp(d.pkg, c.blockedAlways, c.blockedMobile, it) }
                ToggleRow("Quarantine", "Blocked until you let it out. Good for a new app you don't trust yet.", c.quarantined) { actions.setQuarantine(d.pkg, it) }
                ToggleRow(
                    "Notify me about this app",
                    if (c.alertsMuted) "Muted: its alerts still show in the Alerts tab, and danger alerts like spyware signs still notify." else "Off mutes notifications for this app only.",
                    !c.alertsMuted,
                ) { actions.setAlertsMuted(d.pkg, !it) }
                Text("Daily mobile data limit", color = Palette.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
                Text("Blocked on mobile data once it uses this much in a day.", color = Palette.Muted, fontSize = 12.sp)
                Buttons(Modifier.padding(top = 8.dp)) {
                    for (mb in budgetChoices) Pill(if (mb == 0) "None" else size(mb), c.budgetMb == mb) { actions.setBudget(d.pkg, mb) }
                }
                if (!c.canBlockCompanies) {
                    Text("This build blocks whole apps. The open-source build can also block single companies.", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
        Buttons(Modifier.padding(top = 14.dp)) {
            ActionButton("App settings", Palette.Muted) { actions.openSystemSettings(SystemScreen.APP_DETAILS, d.pkg) }
            ActionButton("Uninstall", Palette.Magenta) { actions.alertAction("", AlertAction.UNINSTALL, d.pkg) }
        }
    }
}

private fun size(mb: Int) = if (mb >= 1000) "${mb / 1000} GB" else "$mb MB"

/** What could break if this company is blocked for the app, or null when nothing obvious would. */
internal fun blockWarning(n: CompanyNode, app: String): String? = when {
    n.isPrivateDns -> "This is your Private DNS server. Blocking it stops name lookups for $app, and for every app if you block it here for system services. Sites and apps can stop loading until you unblock it or turn Private DNS off in Android's settings."
    n.isCdn -> "${n.name} delivers images, videos and downloads for many apps. Blocking it can leave parts of $app blank or stop it loading."
    n.alsoServesApp -> "$app also uses ${n.name} for things it needs, not only tracking, such as maps, sign-in or payments. Blocking all of ${n.name} can break those parts of the app."
    else -> null
}
