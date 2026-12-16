package com.uruj.trackermap.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.uruj.trackermap.ui.components.ConfirmDialog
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
import com.uruj.trackermap.core.insight.Format
import com.uruj.trackermap.core.model.AlertAction
import com.uruj.trackermap.ui.components.ActionButton
import com.uruj.trackermap.ui.components.AppIcon
import com.uruj.trackermap.ui.components.Dot
import com.uruj.trackermap.ui.components.GlassCard
import com.uruj.trackermap.ui.components.GradeBadge
import com.uruj.trackermap.ui.components.KeyValue
import com.uruj.trackermap.ui.components.Pill
import com.uruj.trackermap.ui.components.SectionLabel
import com.uruj.trackermap.ui.components.ToggleRow
import com.uruj.trackermap.ui.model.AppDetailState
import com.uruj.trackermap.ui.model.CompanyNode
import com.uruj.trackermap.ui.model.SystemScreen
import com.uruj.trackermap.ui.model.UiActions
import com.uruj.trackermap.ui.theme.Palette
import com.uruj.trackermap.ui.theme.Type
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** One app: who it talks to (as a web), its versions, and the controls to rein it in. */
@Composable
fun AppDetailScreen(d: AppDetailState, actions: UiActions, contentPadding: PaddingValues) = androidx.compose.runtime.key(d.pkg) {
    // Keyed by app: opening another app's page starts at its top, not where the last one was left.
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { Header(d, actions) }
        item { Summary(d) }
        if (d.companies.isNotEmpty()) {
            item { SectionLabel("Who it talks to") }
            item { CompanyWeb(d) }
            items(d.companies, key = { "c" + it.name }) { CompanyRow(it, d, actions) }
        } else if (!d.loading) {
            item { SectionLabel("Who it talks to"); Text("No connections in the last 7 days.", color = Palette.Muted) }
        }
        item { SectionLabel("Controls") }
        item { Controls(d, actions) }
        if (d.versions.isNotEmpty()) {
            item { SectionLabel("Versions") }
            items(d.versions, key = { "v" + it.versionName + it.whenText }) { v ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Dot(if (v.newTrackers.isNotEmpty()) Palette.Amber else Palette.Cyan, 8.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("${v.versionName} · ${v.whenText}", color = Palette.Text, fontSize = 14.sp)
                        if (v.newTrackers.isNotEmpty()) Text("Added: " + v.newTrackers.joinToString(", "), color = Palette.Amber, fontSize = 12.sp)
                        if (v.goneTrackers.isNotEmpty()) Text("Dropped: " + v.goneTrackers.joinToString(", "), color = Palette.Green, fontSize = 12.sp)
                    }
                }
            }
        }
        if (d.domains.isNotEmpty()) {
            item { SectionLabel("Servers") }
            items(d.domains.take(60), key = { "d" + it.host }) { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.flag, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.host, color = if (r.isTracker) Palette.Amber else Palette.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textDecoration = if (r.blocked) TextDecoration.LineThrough else null)
                        Text(listOfNotNull(r.owner, "own analytics".takeIf { r.ownAnalytics }, r.countryName.ifBlank { null }).joinToString(" · "),
                            style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1)
                    }
                    Text("${r.connections}×", style = Type.Mono)
                }
            }
        }
        if (d.permissions.isNotEmpty()) {
            item { SectionLabel("Personal data it can read") }
            item { Text(d.permissions.joinToString(" · "), color = Palette.Muted, fontSize = 13.sp, lineHeight = 19.sp) }
        }
        item {
            Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("App settings", Palette.Muted) { actions.openSystemSettings(SystemScreen.APP_DETAILS, d.pkg) }
                ActionButton("Uninstall", Palette.Magenta) { actions.alertAction("", AlertAction.UNINSTALL, d.pkg) }
            }
        }
    }
}

@Composable
private fun Header(d: AppDetailState, actions: UiActions) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", color = Palette.Cyan, fontSize = 34.sp, modifier = Modifier.clickable { actions.closeApp() }.padding(end = 14.dp))
        AppIcon(d.pkg, d.label, 48.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(d.label, color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(d.versionName, d.installedText).filter { it.isNotBlank() }.joinToString(" · "), style = Type.Mono)
        }
        d.score?.let { GradeBadge(it.grade, 40.dp) }
    }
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
            nodes.forEachIndexed { i, n ->
                val ang = -Math.PI / 2 + 2 * Math.PI * i / nodes.size
                val p = Offset(c.x + (rx * cos(ang)).toFloat(), c.y + (ry * sin(ang)).toFloat())
                val col = when { n.blocked -> Palette.Grey; n.isTracker -> Palette.Amber; else -> Palette.Cyan }
                val w = 1f + 5f * (ln(1f + n.connections) / ln(1f + max))
                drawLine(col.copy(alpha = 0.55f), c, p, strokeWidth = w)
                drawCircle(col.copy(alpha = 0.18f), 14f + w * 2, p)
                drawCircle(col, 5f + w, p)
                val name = if (n.name.length > 14) n.name.take(13) + "…" else n.name
                val m = measurer.measure(name, Type.Mono.copy(fontSize = 10.sp, color = col.copy(alpha = 0.9f)))
                val below = sin(ang) >= -0.2
                val tl = Offset(
                    (p.x - m.size.width / 2).coerceIn(0f, size.width - m.size.width),
                    if (below) p.y + 14f + w else p.y - 14f - w - m.size.height,
                )
                drawText(m, topLeft = tl)
            }
            drawCircle(Palette.Void, 26f, c)
            drawCircle(Palette.Cyan, 26f, c, style = Stroke(2f))
        }
        Text(d.label.take(1).uppercase(), color = Palette.Cyan, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

@Composable
private fun CompanyRow(n: CompanyNode, d: AppDetailState, actions: UiActions) {
    val col = when { n.blocked -> Palette.Grey; n.isTracker -> Palette.Amber; else -> Palette.Cyan }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(col, 9.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(n.name, color = if (n.blocked) Palette.Grey else Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val what = listOfNotNull(n.category?.let { if (it == com.uruj.trackermap.core.intel.LocalNet.CATEGORY) "to devices on your network" else it.replace('_', ' ') }, "${n.connections}×", Format.bytes(n.bytes), n.countries.take(3).joinToString(" ").ifBlank { null })
            Text(what.joinToString(" · "), style = Type.Mono.copy(fontSize = 11.sp, color = col.copy(alpha = 0.8f)), maxLines = 1)
        }
        if (d.controls.canBlockCompanies && n.companyId != null) {
            var ask by remember(n.name) { mutableStateOf(false) }
            val warning = blockWarning(n, d.label)
            // Content networks and the person's own DNS get a quieter button: blocking them is rarely what's wanted.
            val quiet = n.isCdn || n.isPrivateDns
            Text(
                if (n.blocked) "Unblock" else "Block",
                color = when { n.blocked -> Palette.Cyan; quiet -> Palette.Muted; else -> Palette.Magenta },
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable {
                    if (!n.blocked && warning != null) ask = true else actions.blockCompany(d.pkg, n.companyId, n.name, !n.blocked)
                }.padding(8.dp),
            )
            if (ask && warning != null) ConfirmDialog(
                title = "Block ${n.name} for ${d.label}?", body = warning, confirm = "Block anyway",
                onConfirm = { ask = false; actions.blockCompany(d.pkg, n.companyId, n.name, true) },
                onDismiss = { ask = false },
            )
        }
    }
}

private val budgetChoices = listOf(0, 50, 100, 250, 500, 1000)

@Composable
private fun Controls(d: AppDetailState, actions: UiActions) {
    val c = d.controls
    GlassCard(Modifier.fillMaxWidth()) {
        ToggleRow("Block always", "Cut this app off the internet.", c.blockedAlways) { actions.blockApp(d.pkg, it, c.blockedMobile, c.blockedScreenOff) }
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
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mb in budgetChoices) Pill(if (mb == 0) "None" else if (mb >= 1000) "${mb / 1000} GB" else "$mb MB", c.budgetMb == mb) { actions.setBudget(d.pkg, mb) }
        }
        if (!c.canBlockCompanies) {
            Text("This build blocks whole apps. The open-source build can also block single companies.", color = Palette.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

/** What could break if this company is blocked for the app, or null when nothing obvious would. */
internal fun blockWarning(n: CompanyNode, app: String): String? = when {
    n.isPrivateDns -> "This is your Private DNS server. Blocking it stops name lookups for $app, and for every app if you block it here for system services. Sites and apps can stop loading until you unblock it or turn Private DNS off in Android's settings."
    n.isCdn -> "${n.name} delivers images, videos and downloads for many apps. Blocking it can leave parts of $app blank or stop it loading."
    n.alsoServesApp -> "$app also uses ${n.name} for things it needs, not only tracking, such as maps, sign-in or payments. Blocking all of ${n.name} can break those parts of the app."
    else -> null
}
