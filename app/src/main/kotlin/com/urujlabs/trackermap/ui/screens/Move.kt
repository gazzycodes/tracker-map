package com.urujlabs.trackermap.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.components.ActionButton
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.GlassCard
import com.urujlabs.trackermap.ui.components.VSpace
import com.urujlabs.trackermap.ui.components.fixedSp
import com.urujlabs.trackermap.ui.model.ArrivedUi
import com.urujlabs.trackermap.ui.model.MoveUi
import com.urujlabs.trackermap.ui.model.SystemScreen
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.theme.Type

/**
 * Brings history in, step by step. With the old app on the phone it ends with removing that one, which only opens up once
 * both files are in and every day was checked. Without it, the same page takes files from another phone or a kept copy.
 */
@Composable
fun MoveScreen(m: MoveUi, vpnOn: Boolean, ready: Boolean, actions: UiActions) {
    val old = m.oldId != null
    val moved = !old && m.hadOld && m.complete
    val scroll = rememberScrollState()
    // A question, a problem or progress shows at the top: bring it into sight.
    LaunchedEffect(m.offered.isNotEmpty(), m.problem, m.busy != null) { if (m.offered.isNotEmpty() || m.problem != null || m.busy != null) scroll.animateScrollTo(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        BackRow(if (old) "Move from the old app" else "Bring your history in") { actions.openMove(false) }
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            Words(
                when {
                    old -> "Tracker Map is now made by URUJ Labs, and Android treats it as a new app. Your old one (build ${m.oldBuild}) is still here with your history. Two files bring it across, and nothing is removed until you say so."
                    moved -> "The old app is gone and your history is here. You're all moved."
                    else -> "From another phone or a copy you kept. Tracker Map's Export and Export CSV buttons make the two files."
                },
                Modifier.padding(top = 12.dp),
            )
            // Nothing left to do: the way out is right here, not below everything else.
            if (moved) Buttons(Modifier.padding(top = 12.dp)) { ActionButton("Done", filled = true) { actions.openMove(false) } }
            when {
                m.busy != null -> Progress(m, actions)
                m.offered.isNotEmpty() -> Notice(if (m.offered.size == 1) "Bring in this file?" else "Bring in these files?", Palette.Cyan, m.offered.joinToString("\n") + "\nWhat is here already stays. A settings file replaces your settings.") {
                    ActionButton("Bring in", filled = true) { actions.answerOffer(true) }
                    ActionButton("Not now", Palette.Muted) { actions.answerOffer(false) }
                }
                m.problem != null -> Notice("That didn't work", Palette.Amber, m.problem) { ActionButton("OK", Palette.Amber) { actions.clearMoveProblem() } }
            }

            Step(1, "Blocks, settings and daily totals", m.backup) {
                if (m.backup?.ok != true) Words(
                    if (old) "In the old app open More, Settings, Your data. Tap Export and save the file. Then pick it here." else "Pick the file from Export. Its name starts with tracker-map-backup."
                )
                Buttons(Modifier.padding(top = 10.dp)) {
                    if (old && m.backup?.ok != true) ActionButton("Open the old app") { actions.openOldApp() }
                    ActionButton(if (m.backup == null) "Pick the file" else "Pick it again", if (m.backup?.ok == true) Palette.Muted else Palette.Cyan) { actions.importBackup() }
                }
            }
            Step(2, "Your connections", m.history) {
                if (m.history?.ok != true) Words(
                    if (old) "In the same place tap Export CSV. When Android asks where to send it, choose Tracker Map." else "Pick the file from Export CSV. Its name starts with trackermap-connections."
                )
                m.note?.let { Words(it, Modifier.padding(top = 6.dp)) }
                Buttons(Modifier.padding(top = 10.dp)) {
                    if (old && m.history?.ok != true) ActionButton("Open the old app") { actions.openOldApp() }
                    ActionButton(if (m.history != null) "Pick it again" else if (old) "Pick a saved file" else "Pick the file", if (old || m.history?.ok == true) Palette.Muted else Palette.Cyan) { actions.importBackup() }
                }
            }
            if (old) {
                Step(3, "Turn on monitoring here", if (vpnOn) ArrivedUi("This app is watching", "", true) else null) {
                    if (!vpnOn) {
                        Words("Android lets one app watch at a time, so the old one stops by itself when this one starts. Do it soon after the files: what the old app sees in between stays behind. If the old app is your Always-on VPN, turn that off in VPN settings first.")
                        Buttons(Modifier.padding(top = 10.dp)) {
                            ActionButton("Turn on here") { if (ready) actions.toggleVpn(true) else actions.openMove(false) }
                            ActionButton("VPN settings", Palette.Muted) { actions.openSystemSettings(SystemScreen.VPN) }
                        }
                    }
                }
            }
            GlassCard(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Head(if (old) "What stays behind" else "Not in the files")
                Words("Past alerts and the Ignored list, screen on and off times of past nights, earlier versions of your apps, and packet recordings. Alerts from the last days are worked out again from your connections.", Modifier.padding(top = 4.dp))
                Words("Android asks again for: VPN, notifications, phone access for 5G, running in the background, Always-on VPN and the quick-settings tile. Desktop view, community scores and packet recording start switched off.", Modifier.padding(top = 8.dp))
            }
            if (old) Step(4, "Remove the old app", null) {
                if (m.complete) {
                    if (!vpnOn) Words("Turn on monitoring here first. Until then the old app may still be the one watching, and what it sees goes with it.", Modifier.padding(bottom = 6.dp))
                    Words("Both files are in and every day matches. Android asks you once more before it removes anything. Until then the old app may still send a notice.")
                    Buttons(Modifier.padding(top = 10.dp)) { ActionButton("Remove the old app", Palette.Magenta) { actions.removeOldApp() } }
                } else Words("This opens once both files are in and every day matches. Until then keep the old app: it has the only copy of your history.")
            }
            if (moved) VSpace(24.dp) else Buttons(Modifier.padding(top = 16.dp, bottom = 24.dp)) { ActionButton(if (m.complete) "Done" else "Later", if (m.complete && !old) Palette.Cyan else Palette.Muted, filled = m.complete && !old) { actions.openMove(false) } }
        }
    }
}

/** The card on Pulse while the old app is still on the phone. */
@Composable
internal fun MoveCard(m: MoveUi, actions: UiActions) {
    GlassCard(Modifier.fillMaxWidth().padding(top = 12.dp), accent = Palette.Cyan) {
        Head(if (m.complete) "Your history is in" else "The old Tracker Map is still here")
        Words(if (m.complete) "You can remove the old app now." else if (m.busy != null) m.busy else "Bring your history and settings across before you remove it.", Modifier.padding(top = 2.dp))
        Buttons(Modifier.padding(top = 10.dp)) {
            ActionButton(if (m.complete) "See the last step" else "Bring it across") { actions.openMove(true) }
            ActionButton("Hide", Palette.Muted) { actions.hideMoveCard() }
        }
    }
}

@Composable
private fun Step(n: Int, title: String, arrived: ArrivedUi?, content: @Composable ColumnScope.() -> Unit) {
    val color = when (arrived?.ok) { true -> Palette.Green; false -> Palette.Amber; null -> Palette.Cyan }
    GlassCard(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(n, arrived?.ok == true, color)
            Spacer(Modifier.width(12.dp))
            Head(title)
        }
        if (arrived != null) {
            Text(arrived.headline, color = color, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
            if (arrived.detail.isNotEmpty()) Words(arrived.detail, Modifier.padding(top = 3.dp))
            if (!arrived.ok) VSpace(8.dp)
        } else VSpace(8.dp)
        content()
    }
}

/** The step's number, or a drawn tick once it is done. */
@Composable
private fun Badge(n: Int, done: Boolean, color: Color) {
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)).border(1.dp, color.copy(alpha = 0.6f), CircleShape)
            .semantics { contentDescription = if (done) "Step $n, done" else "Step $n" },
        contentAlignment = Alignment.Center,
    ) {
        if (done) Canvas(Modifier.size(14.dp)) {
            val w = 2.dp.toPx()
            drawLine(color, Offset(size.width * 0.08f, size.height * 0.55f), Offset(size.width * 0.38f, size.height * 0.84f), w, StrokeCap.Round)
            drawLine(color, Offset(size.width * 0.38f, size.height * 0.84f), Offset(size.width * 0.94f, size.height * 0.20f), w, StrokeCap.Round)
        } else Text("$n", style = Type.Mono.copy(color = color, fontSize = 14.dp.fixedSp, fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun Notice(title: String, color: Color, body: String, buttons: @Composable () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().padding(top = 12.dp), accent = color) {
        Head(title, color)
        Words(body, Modifier.padding(top = 4.dp))
        Buttons(Modifier.padding(top = 10.dp)) { buttons() }
    }
}

@Composable
private fun Progress(m: MoveUi, actions: UiActions) {
    val part = if (m.total > 0) m.done.toFloat() / m.total else 0f
    GlassCard(Modifier.fillMaxWidth().padding(top = 12.dp), accent = Palette.Cyan) {
        Head(m.busy.orEmpty(), Palette.Cyan)
        Box(
            Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Palette.Muted.copy(alpha = 0.25f))
                .semantics { progressBarRangeInfo = if (m.total > 0) ProgressBarRangeInfo(part, 0f..1f) else ProgressBarRangeInfo.Indeterminate },
        ) { Box(Modifier.fillMaxWidth(part).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Palette.Cyan)) }
        Words(if (m.total > 0) "${Format.count(m.done.toLong())} of ${Format.count(m.total.toLong())}. You can leave this page; it goes on." else "You can leave this page; it goes on.", Modifier.padding(top = 8.dp))
        Buttons(Modifier.padding(top = 10.dp)) { ActionButton("Stop", Palette.Muted) { actions.stopImport() } }
    }
}

@Composable
private fun Head(text: String, color: Color = Palette.Text) = Text(text, color = color, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Words(text: String, modifier: Modifier = Modifier) = Text(text, color = Palette.Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = modifier)
