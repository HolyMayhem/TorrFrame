package tv.torrframe.features.library

import tv.torrframe.ui.components.scrollEdgeFade
import tv.torrframe.ui.theme.TorrFrameShapes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import tv.torrframe.ui.theme.SurfaceSecondary
import tv.torrframe.ui.theme.Muted
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import tv.torrframe.R
import tv.torrframe.features.catalog.domain.CatalogUserList
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import tv.torrframe.ui.components.TvText as Text
import tv.torrframe.core.models.*
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.TvDimensions
import tv.torrframe.ui.theme.LocalTvLayout

@Composable fun LibraryScreen(state: LibraryUi, refresh: () -> Unit, search: () -> Unit, entryFocus: FocusRequester? = null,
    availability: LibraryAvailability = LibraryAvailability.Ready, serverSettings: () -> Unit = {},
    addMagnet: ((String) -> Unit)? = null, openList: ((CatalogUserList) -> Unit)? = null, restoreListFocus: CatalogUserList? = null,
    listFocusRestored: () -> Unit = {}, remove: (String, () -> Unit) -> Unit = { _, _ -> }, open: (String) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val layout = LocalTvLayout.current
    val compact = layout.compact
    var removing by remember { mutableStateOf<LibraryItem?>(null) }
    var restorePoster by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("All") }
    var focused by rememberSaveable { mutableStateOf<String?>(null) }
    val requester = remember { FocusRequester() }; val grid = rememberLazyGridState()
    val localFallback = remember { FocusRequester() }
    val fallback = entryFocus ?: localFallback
    val listFocus = CatalogUserList.entries.associateWith { remember { FocusRequester() } }
    LaunchedEffect(restoreListFocus, state.savedLists) {
        restoreListFocus?.let { list ->
            withFrameNanos { }
            if (list in state.savedLists) listFocus.getValue(list).requestFocus() else fallback.requestFocus()
            listFocusRestored()
        }
    }
    val items = remember(state.items, filter) {
        state.items.sortedByDescending { it.addedAt }.filter {
            val kind = it.metadata?.kind ?: tv.torrframe.features.metadata.MediaNameParser.parse(it.sourceTitle).kind
            filter == "All" || kind == if(filter == "Movies") MediaKind.Movie else MediaKind.Tv
        }
    }
    val header: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("My Library", style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.library_torrserve_hint), color = Muted,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("library:source-hint"))
            }
    }
    val actions: @Composable () -> Unit = {
        TvQuietAction("Refresh", enabled = !state.busy, modifier = Modifier.focusRequester(fallback), filled = true, action = refresh)
        if (addMagnet != null) TvQuietAction(stringResource(R.string.library_add_magnet), enabled = !state.busy && availability == LibraryAvailability.Ready,
            filled = true, translate = false, modifier = Modifier.testTag("library:add-magnet")) { adding = true }
        else TvQuietAction("Explore catalog", filled = true, action = search)
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (layout.television) 16.dp else 8.dp)) {
        if (compact) {
            header(Modifier)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
        } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            header(Modifier.weight(1f))
            actions()
        }
        val filters = rememberScrollState()
        if (state.items.isNotEmpty() || (openList != null && state.savedLists.isNotEmpty())) Row(Modifier.fillMaxWidth().then(if (layout.television) Modifier else Modifier.scrollEdgeFade(filters).horizontalScroll(filters)), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.items.isNotEmpty()) listOf("All", "Movies", "TV Shows").forEach { value ->
                TvQuietAction(value, selected = value == filter, underline = true) { filter = value }
            }
            if (layout.television) Spacer(Modifier.weight(1f))
            if (openList != null) CatalogUserList.entries.filter { it in state.savedLists }.forEach { list ->
                TvQuietAction(stringResource(if (list == CatalogUserList.Favorites) R.string.library_favorites else R.string.library_watch_later),
                    translate = false,
                    modifier = Modifier.focusRequester(listFocus.getValue(list)).testTag("library:list:${list.name}")) { openList(list) }
            }
        }
        if(availability != LibraryAvailability.Ready) {
            val title=stringResource(when(availability) {
                LibraryAvailability.Stopped -> R.string.library_server_stopped
                LibraryAvailability.Connecting -> R.string.library_server_connecting
                else -> R.string.library_server_unavailable
            })
            val explanation=stringResource(when(availability) {
                LibraryAvailability.Stopped -> R.string.library_server_stopped_hint
                LibraryAvailability.Connecting -> R.string.library_server_connecting_hint
                LibraryAvailability.AccessDenied -> R.string.server_access_denied
                LibraryAvailability.InvalidResponse -> R.string.server_invalid_response
                else -> R.string.library_server_unavailable_hint
            })
            if(state.items.isEmpty())InfoPanel(title,explanation,Modifier.fillMaxWidth().testTag("library:server-status")) {
                TvAction(stringResource(R.string.library_server_settings),modifier=Modifier.testTag("library:server-settings"),action=serverSettings)
            } else Row(Modifier.fillMaxWidth().testTag("library:server-status").background(SurfaceSecondary,TorrFrameShapes.card).padding(12.dp),
                horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(title,style=MaterialTheme.typography.titleMedium)
                    Text(explanation,color=Muted,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                }
                TvAction(stringResource(R.string.library_server_settings),modifier=Modifier.testTag("library:server-settings"),action=serverSettings)
            }
            if(state.items.isEmpty())return@Column
        }
        if(state.items.isEmpty() && !state.busy) {
            Message(state.message)
            InfoPanel("Your library is empty.", "Your added torrents and viewing progress appear here. Explore movies and series in Catalog.", Modifier.fillMaxWidth().padding(top = 8.dp)) {
                TvAction("Explore catalog", primary = true, action = search)
            }
            return@Column
        }
        Message(state.message)
        if (state.busy) Text("Loading…")
        if (items.isEmpty()) Text("No titles match this filter.")
        LazyVerticalGrid(columns = if (layout.television) GridCells.Adaptive(TvDimensions.posterWidth) else GridCells.Fixed(layout.libraryColumns), state = grid,
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(8.dp), modifier = Modifier.weight(1f).scrollEdgeFade(grid, vertical = true)) {
            items(items, key = { it.hash }) { item -> Poster(item,
                if (item.hash == focused) Modifier.focusRequester(requester) else Modifier,
                focused = { focused = item.hash }, onLongClick = { if (!state.busy) removing = item }) { open(item.hash) } }
        }
    }
    if (adding && addMagnet != null) TextEditor(stringResource(R.string.library_add_magnet), "", dismiss = { adding = false },
        keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri) {
        adding = false
        addMagnet(it.trim())
    }
    removing?.let { item -> Confirm(stringResource(R.string.library_remove_title),
        stringResource(R.string.library_remove_message, item.title),
        { removing = null; restorePoster = true }, confirmLabel = stringResource(R.string.library_delete), destructive = true) {
        removing = null
        remove(item.hash) { focused = null; restorePoster = true }
    } }
    LaunchedEffect(restorePoster) {
        if (restorePoster) {
            withFrameNanos { }
            if (items.any { it.hash == focused }) runCatching { requester.requestFocus() }.onFailure { fallback.requestFocus() }
            else fallback.requestFocus()
            restorePoster = false
        }
    }
    LaunchedEffect(Unit) { if(focused != null && restoreListFocus == null) { withFrameNanos { }; runCatching {
        if(items.any { it.hash == focused }) requester.requestFocus() else fallback.requestFocus()
    }.onFailure { fallback.requestFocus() } } }
}
