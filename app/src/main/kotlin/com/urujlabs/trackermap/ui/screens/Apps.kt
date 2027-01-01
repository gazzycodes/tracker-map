package com.urujlabs.trackermap.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.ui.components.AppIcon
import com.urujlabs.trackermap.ui.components.EmptyNote
import com.urujlabs.trackermap.ui.components.GradeBadge
import com.urujlabs.trackermap.ui.components.Pill
import com.urujlabs.trackermap.ui.components.ScreenTitle
import com.urujlabs.trackermap.ui.components.Sparkline
import com.urujlabs.trackermap.ui.model.AppRow
import com.urujlabs.trackermap.ui.model.AppSort
import com.urujlabs.trackermap.ui.model.UiActions
import com.urujlabs.trackermap.ui.theme.Palette
import com.urujlabs.trackermap.ui.components.Buttons
import com.urujlabs.trackermap.ui.components.OpenRow
import com.urujlabs.trackermap.ui.components.SmallButton
import com.urujlabs.trackermap.ui.components.ToggleRow
import com.urujlabs.trackermap.ui.components.LocalRoomy
import com.urujlabs.trackermap.ui.theme.Type

@Composable
fun AppsScreen(apps: List<AppRow>, sort: AppSort, showSystem: Boolean, actions: UiActions, contentPadding: PaddingValues, onSearch: () -> Unit = {}) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { ScreenTitle("Apps", "Last 7 days · ${Format.plural(apps.size, "app")} went online") }
                SmallButton("Search", opens = true, does = "Find an app, company or server") { onSearch() }
            }
        }
        item {
            Buttons(Modifier.padding(vertical = 10.dp)) {
                Pill("Most data", sort == AppSort.DATA) { actions.setAppSort(AppSort.DATA) }
                Pill("Most trackers", sort == AppSort.TRACKERS, Palette.Amber) { actions.setAppSort(AppSort.TRACKERS) }
                Pill("Riskiest", sort == AppSort.RISK, Palette.Magenta) { actions.setAppSort(AppSort.RISK) }
                Pill("Updated lately", sort == AppSort.NEWEST_CHANGE) { actions.setAppSort(AppSort.NEWEST_CHANGE) }
            }
        }
        item { ToggleRow("Background system apps", null, showSystem) { actions.setShowSystemApps(it) } }
        if (apps.isEmpty()) item { EmptyNote("No app has gone online since monitoring started. Use your phone as usual and they'll show up here.") }
        items(apps, key = { it.pkg }) { AppRowView(it) { actions.openApp(it.pkg) } }
    }
}

@Composable
private fun AppRowView(a: AppRow, onClick: () -> Unit) {
    // Without room for both, the little chart makes way for the app's name.
    val roomy = LocalRoomy.current
    OpenRow("Open the app", onClick) {
        AppIcon(a.pkg, a.label, 42.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.label, color = if (a.blocked) Palette.Grey else Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp, maxLines = if (roomy) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (roomy) Tags(a)
            }
            if (!roomy && (a.change != null || a.blocked || a.quarantined)) Row { Tags(a, 0.dp) }
            val trackers = if (a.trackers > 0) "${Format.plural(a.trackers, "tracker")} · " else ""
            val data = if (roomy) "" else "${Format.bytes(a.bytesUp + a.bytesDown)} · "
            Text("$data$trackers${Format.plural(a.companies, "company", "companies")} · ${a.lastSeenText}", style = Type.Mono.copy(color = if (a.trackers > 0) Palette.Amber else Palette.Muted), maxLines = if (roomy) 2 else 5, overflow = TextOverflow.Ellipsis)
        }
        if (roomy) Spacer(Modifier.width(8.dp))
        if (roomy) Column(horizontalAlignment = Alignment.End) {
            Sparkline(a.spark, Modifier.width(56.dp).height(22.dp), if (a.trackers > 3) Palette.Amber else Palette.Cyan)
            Text(Format.bytes(a.bytesUp + a.bytesDown), style = Type.Mono.copy(fontSize = 11.sp))
        }
        Spacer(Modifier.width(10.dp))
        GradeBadge(a.grade)
    }
}

@Composable
private fun Tags(a: AppRow, before: androidx.compose.ui.unit.Dp = 6.dp) {
    a.change?.let { Tag(it, Palette.Amber, before) }
    if (a.blocked) Tag("blocked", Palette.Grey, before)
    if (a.quarantined) Tag("quarantined", Palette.Magenta, before)
}

@Composable
internal fun Tag(text: String, color: androidx.compose.ui.graphics.Color, before: androidx.compose.ui.unit.Dp = 6.dp) {
    Text(text, color = color, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = before, end = 6.dp - before))
}
