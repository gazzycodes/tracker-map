package com.ailegr.trackermap.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.ui.components.ActionButton
import com.ailegr.trackermap.ui.components.Dot
import com.ailegr.trackermap.ui.components.GlassCard
import com.ailegr.trackermap.ui.components.Globe
import com.ailegr.trackermap.ui.model.PulseState
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette

/**
 * Three short pages. The last is the disclosure Google Play requires before a VPN app starts its
 * VPN: what is collected, why, and that it stays on the phone. Nothing starts until "Agree".
 */
@Composable
fun OnboardingScreen(pulse: PulseState, actions: UiActions) {
    var page by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 32.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.2f), contentAlignment = Alignment.Center) {
            Globe(pulse.landLat, pulse.landLon, pulse.arcs, pulse.homeLat, pulse.homeLon, Modifier.fillMaxSize())
        }
        AnimatedContent(page, label = "onb", modifier = Modifier.weight(1f)) { p ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                when (p) {
                    0 -> Page(
                        "See who your apps talk to",
                        "Every connection from every app, with the company behind it and the country it goes to. Live, on a map.",
                    )
                    1 -> Page(
                        "Catch what others miss",
                        "Know when an update adds trackers, which app uploaded at 3 AM, what your data costs in rupees, and whether a loan app just copied your contacts.",
                    )
                    else -> Disclosure()
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (i in 0..2) Dot(if (i == page) Palette.Cyan else Palette.Faint, 7.dp) }
            Spacer(Modifier.weight(1f))
            if (page < 2) ActionButton("Next", filled = true) { page++ }
            else ActionButton("Agree and turn on", filled = true) { actions.finishOnboarding() }
        }
    }
}

@Composable
private fun Page(title: String, body: String) {
    Text(title, color = Palette.Text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp, modifier = Modifier.padding(top = 12.dp))
    Text(body, color = Palette.Muted, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun Disclosure() {
    Text("Before you turn it on", color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 10.dp))
    GlassCard(Modifier.fillMaxWidth()) {
        Bullet("Tracker Map uses Android's VPN feature to see your phone's network traffic. The VPN runs only on this phone; your traffic is not sent to any server of ours.")
        Bullet("It records, for each connection: which app made it, the server name and address, the company and country, the time, and how much data moved. It does not decode the content of your messages or pages. (If you turn on packet recording in Settings, raw packets are saved on the phone for you to export.)")
        Bullet("It reads your list of installed apps and their permissions to name apps and spot risky ones.")
        Bullet("This stays on your phone. Nothing is shared unless you share a receipt or export, or turn on community scores in Settings.")
    }
    Spacer(Modifier.size(8.dp))
    Text("You can turn monitoring off at any time from the app, the quick-settings tile or the notification.", color = Palette.Muted, fontSize = 13.sp)
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.padding(vertical = 5.dp)) {
        Box(Modifier.padding(top = 7.dp, end = 10.dp)) { Dot(Palette.Cyan, 5.dp) }
        Text(text, color = Palette.Text, fontSize = 14.sp, lineHeight = 20.sp)
    }
}
