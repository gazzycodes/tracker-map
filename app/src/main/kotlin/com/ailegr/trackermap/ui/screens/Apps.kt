package com.ailegr.trackermap.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.core.insight.Format
import com.ailegr.trackermap.ui.components.AppIcon
import com.ailegr.trackermap.ui.components.EmptyNote
import com.ailegr.trackermap.ui.components.GradeBadge
import com.ailegr.trackermap.ui.components.Pill
import com.ailegr.trackermap.ui.components.ScreenTitle
import com.ailegr.trackermap.ui.components.Sparkline
import com.ailegr.trackermap.ui.model.AppRow
import com.ailegr.trackermap.ui.model.AppSort
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type

@Composable
fun AppsScreen(apps: List<AppRow>, sort: AppSort, showSystem: Boolean, actions: UiActions, contentPadding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { ScreenTitle("Apps", "Last 7 days · ${Format.plural(apps.size, "app")} went online") }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Most data", sort == AppSort.DATA) { actions.setAppSort(AppSort.DATA) }
                Pill("Riskiest", sort == AppSort.RISK, Palette.Magenta) { actions.setAppSort(AppSort.RISK) }
                Pill("Most trackers", sort == AppSort.TRACKERS, Palette.Amber) { actions.setAppSort(AppSort.TRACKERS) }
                Pill("Updated lately", sort == AppSort.NEWEST_CHANGE) { actions.setAppSort(AppSort.NEWEST_CHANGE) }
                Pill("Background system apps", showSystem, Palette.Muted) { actions.setShowSystemApps(!showSystem) }
            }
        }
        if (apps.isEmpty()) item { EmptyNote("No app has gone online since monitoring started. Use your phone as usual and they'll show up here.") }
        items(apps, key = { it.pkg }) { AppRowView(it) { actions.openApp(it.pkg) } }
    }
}

@Composable
private fun AppRowView(a: AppRow, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(a.pkg, a.label, 42.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.label, color = if (a.blocked) Palette.Grey else Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (a.changed) Tag("updated", Palette.Amber)
                if (a.blocked) Tag("blocked", Palette.Grey)
                if (a.quarantined) Tag("quarantined", Palette.Magenta)
            }
            val trackers = if (a.trackers > 0) "${Format.plural(a.trackers, "tracker")} · " else ""
            Text("$trackers${Format.plural(a.companies, "company", "companies")} · ${a.lastSeenText}", style = Type.Mono.copy(color = if (a.trackers > 0) Palette.Amber.copy(alpha = 0.8f) else Palette.Muted), maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Sparkline(a.spark, Modifier.width(64.dp).height(22.dp), if (a.trackers > 3) Palette.Amber else Palette.Cyan)
            Text(Format.bytes(a.bytesUp + a.bytesDown), style = Type.Mono.copy(fontSize = 11.sp))
        }
        Spacer(Modifier.width(10.dp))
        GradeBadge(a.grade)
    }
}

@Composable
internal fun Tag(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp))
}

@Suppress("unused") private val unusedSize = Modifier.size(0.dp)
