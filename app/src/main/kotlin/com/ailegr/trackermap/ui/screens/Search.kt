package com.ailegr.trackermap.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.ui.components.EmptyNote
import com.ailegr.trackermap.ui.components.SectionLabel
import com.ailegr.trackermap.ui.model.SearchHit
import com.ailegr.trackermap.ui.model.SearchState
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette
import com.ailegr.trackermap.ui.theme.Type

/** One box that finds an app, a company or a server anywhere in the kept history. */
@Composable
fun SearchScreen(s: SearchState, actions: UiActions, onBack: () -> Unit, contentPadding: PaddingValues) {
    var text by remember { mutableStateOf(s.query) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { BackRow("Search", onBack) }
        item {
            OutlinedTextField(
                text, { t -> text = t; actions.search(t) },
                label = { Text("App, company or server") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Cyan, unfocusedBorderColor = Palette.Edge),
            )
        }
        val none = s.apps.isEmpty() && s.companies.isEmpty() && s.servers.isEmpty()
        if (text.trim().length < 2) item { EmptyNote("Try an app like Swiggy, a company like Meta, or part of a server name like doubleclick.") }
        else if (none && s.query.trim() == text.trim()) item { EmptyNote("Nothing in your history matches \"${text.trim()}\".") }
        section("Apps", s.apps, actions)
        section("Companies", s.companies, actions)
        section("Servers", s.servers, actions)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(title: String, hits: List<SearchHit>, actions: UiActions) {
    if (hits.isEmpty()) return
    item { SectionLabel(title) }
    items(hits, key = { title + it.title + it.pkg + it.detail }) { h ->
        Row(
            Modifier.fillMaxWidth().clickable(enabled = h.pkg != null) { h.pkg?.let(actions::openApp) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(h.title, color = if (h.isTracker) Palette.Amber else Palette.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(h.detail, style = Type.Mono.copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (h.pkg != null) Text("›", color = Palette.Muted, fontSize = 18.sp)
        }
    }
}
