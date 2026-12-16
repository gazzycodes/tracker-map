package com.uruj.trackermap.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uruj.trackermap.ui.components.EmptyNote
import com.uruj.trackermap.ui.model.TodayListState
import com.uruj.trackermap.ui.model.UiActions
import com.uruj.trackermap.ui.theme.Palette
import com.uruj.trackermap.ui.theme.Type

/** The list behind a number on Pulse: what went where today. Tapping a row opens the app that made it. */
@Composable
fun TodayScreen(s: TodayListState, actions: UiActions, contentPadding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize().testTag("today-list"), contentPadding = contentPadding) {
        item { BackRow(s.kind?.title ?: "Today") { actions.closeToday() } }
        if (s.headline.isNotEmpty()) item {
            Text(s.headline, style = Type.Mono, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
        }
        if (s.loading && s.rows.isEmpty()) item { EmptyNote("Loading today's list…") }
        else if (s.rows.isEmpty()) item { EmptyNote("Nothing yet today. Turn on monitoring and this fills in as your apps connect.") }
        items(s.rows, key = { it.key }) { r ->
            Row(
                Modifier.fillMaxWidth().clickable(enabled = r.pkg != null) { r.pkg?.let(actions::openApp) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                        color = when { r.blocked -> Palette.Grey; r.isTracker -> Palette.Amber; else -> Palette.Text },
                    )
                    Text(r.detail, style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r.extra?.let { Text(it, style = Type.Mono.copy(fontSize = 11.sp, color = Palette.Muted), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
                if (r.pkg != null) Text("›", color = Palette.Muted, fontSize = 18.sp)
            }
        }
        if (s.more > 0) item { EmptyNote("And ${s.more} more. Search in More finds any of them.") }
    }
}
