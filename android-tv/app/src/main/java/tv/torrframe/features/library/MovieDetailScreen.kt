package tv.torrframe.features.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import tv.torrframe.ui.sound.UiBackHandler as BackHandler
import tv.torrframe.features.player.preferredVideo
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.res.stringResource
import tv.torrframe.R
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import tv.torrframe.ui.components.TvText as Text
import tv.torrframe.core.models.*
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.*

@Composable fun MovieDetailScreen(item: LibraryItem, state: LibraryUi, vm: LibraryViewModel,
    back: () -> Unit, torrentSearch: (() -> Unit)? = null, restoreTorrentFocus: Boolean = false, jackettEnabled: Boolean = false, jackettSearch: (() -> Unit)? = null, restoreJackettFocus: Boolean = false, play: (String, TorrentFile) -> Unit) {
    var removing by remember { mutableStateOf(false) }
    val watchFocus = remember { FocusRequester() }; val backFocus = remember { FocusRequester() }
    val torrentFocus = remember { FocusRequester() }
    val removeFocus = remember { FocusRequester() }; val jackettFocus = remember { FocusRequester() }
    var jackettFocused by remember { mutableStateOf(false) }
    val removedFocusedJackett = !jackettEnabled && jackettFocused
    LaunchedEffect(jackettEnabled) {
        if (removedFocusedJackett) { withFrameNanos { }; (if(torrentSearch != null) torrentFocus else watchFocus).requestFocus() }
    }
    val fileFocus = remember { FocusRequester() }; val list = rememberLazyListState()
    var filesRequested by remember(item.hash) { mutableStateOf(false) }
    var focusIndex by remember(item.hash) { mutableIntStateOf(-1) }
    var fileFocusIndex by remember(item.hash) { mutableIntStateOf(0) }
    var seasonKey by rememberSaveable(item.hash) { mutableStateOf<String?>(null) }
    val groupingFocus = remember { FocusRequester() }
    val seasonBackFocus = remember { FocusRequester() }
    var restoreAction by remember { mutableStateOf<String?>(null) }
    val files = remember(item.files) { item.files.filter { it.isVideo } }
    var grouping by remember(item.hash) { mutableStateOf<SeasonGrouping?>(null) }
    LaunchedEffect(item.hash, files) { grouping = vm.seasons(item.hash, files) }
    val groups = grouping?.groups.orEmpty()
    val season = groups.find { it.key == seasonKey }
    val grouped = item.groupBySeasons
    val continuing = grouping?.takeIf { it.hasEpisodes || item.metadata?.kind == MediaKind.Tv }
        ?.continueWatching(item.metadata?.kind == MediaKind.Tv)
    val latest = grouping?.lastPlayed
    fun leaveSeason() {
        focusIndex = 2 + groups.indexOfFirst { it.key == seasonKey }.coerceAtLeast(0)
        seasonKey = null
    }
    BackHandler(grouped && season != null) { leaveSeason() }
    LaunchedEffect(grouped) { if (!grouped) { seasonKey = null; fileFocusIndex = 0 } }
    // Cached torrent files are shown immediately. Fetch once only when this card
    // has no file metadata, after any existing library operation has completed.
    LaunchedEffect(item.hash, state.busy) {
        if (!state.busy && item.torrentHashes.any { member -> files.none { it.hash.ifBlank { item.hash } == member } } && !filesRequested) { filesRequested = true; vm.files(item.hash) }
    }
    LaunchedEffect(focusIndex, seasonKey, files.isNotEmpty(), groups.isNotEmpty(), state.busy) {
        val target = focusIndex
        if (target >= 0 && files.isNotEmpty() && !state.busy) {
            if (target >= 2) fileFocusIndex = target - 2 else fileFocusIndex = 0
            list.scrollToItem(target.coerceAtMost((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)))
            withFrameNanos { }
            runCatching { if (target == 1 && grouped && season != null) seasonBackFocus.requestFocus() else fileFocus.requestFocus() }
            focusIndex = -1
        }
    }
    LaunchedEffect(restoreAction) {
        restoreAction?.let { action ->
            withFrameNanos { }
            if (action == "remove") removeFocus.requestFocus()
            restoreAction = null
        }
    }
    LaunchedEffect(item.hash) { withFrameNanos { };if(restoreTorrentFocus && torrentSearch!=null)(if(restoreJackettFocus && jackettEnabled)jackettFocus else torrentFocus).requestFocus()else backFocus.requestFocus() }
    fun focusLastOrList() {
        val lastSeason = groups.find { group -> group.entries.any { it.file == latest } }
        if (grouped && lastSeason != null) {
            seasonKey = lastSeason.key
            focusIndex = 2 + lastSeason.entries.indexOfFirst { it.file == latest }
        } else {
            focusIndex = 2
        }
    }
    fun watch() = vm.files(item.hash) { currentFiles ->
        val current = vm.seasons(item.hash, currentFiles)
        val preferred = if (current.hasEpisodes || item.metadata?.kind == MediaKind.Tv) {
            current.continueWatching(item.metadata?.kind == MediaKind.Tv) ?: currentFiles.singleOrNull()
        } else preferredVideo(item, currentFiles)
        if (preferred != null) play(preferred.hash.ifBlank { item.hash }, preferred) else focusLastOrList()
    }
    BoxWithConstraints(Modifier.fillMaxSize().headerEdgeFade(enabled = list.canScrollBackward)) {
        val heroHeight = (maxHeight * .68f).coerceIn(280.dp, 420.dp)
        LazyColumn(Modifier.fillMaxSize().testTag("movie:content"), state = list,
            contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("hero") { MovieDetailHeader(item, heroHeight, backFocus, watchFocus, back) {
                FlowRow(Modifier.fillMaxWidth().testTag("movie:actions"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                    itemVerticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TvIconAction(R.drawable.ic_play, if (item.inProgress || continuing != null) "Continue Watching" else "Watch",
                    Modifier.focusRequester(watchFocus).focusProperties { up = backFocus; down = groupingFocus }
                        .testTag("movie:watch"), enabled = !state.busy) { watch() }
                TvIconAction(R.drawable.ic_delete, "Remove", Modifier.focusRequester(removeFocus).focusProperties { up = backFocus }.testTag("movie:remove"),
                    enabled = !state.busy) { removing = true }
                TvAction("Refresh Metadata", !state.busy, Modifier.focusProperties { up = backFocus }.testTag("movie:metadata")) { vm.metadata(item.hash) }
                if(torrentSearch != null) TvAction("TorrentSearch", modifier = Modifier.focusRequester(torrentFocus).focusProperties { up = backFocus }.testTag("movie:torrentsearch"), action = torrentSearch)
                if (jackettEnabled) TvAction("Jackett", enabled = jackettSearch != null, modifier = Modifier.focusRequester(jackettFocus).onFocusChanged { jackettFocused=it.isFocused }.focusProperties { up = backFocus }.testTag("movie:jackett"), translate = false) { jackettSearch?.invoke() }
                }
                TvToggle(stringResource(R.string.library_group_seasons), grouped,
                    Modifier.focusRequester(groupingFocus).focusProperties {
                        up = watchFocus
                        if (files.isNotEmpty()) down = if (grouped && season != null) seasonBackFocus else fileFocus
                    }.testTag("movie:group-seasons")) { vm.setSeasonGrouping(item.hash, it) }
            } }
            item("files") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("movie:files"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (grouped && season != null) TvAction(stringResource(R.string.library_all_seasons),
                        modifier = Modifier.focusRequester(seasonBackFocus).focusProperties { up = groupingFocus; down = fileFocus }
                            .testTag("movie:all-seasons"), translate = false, action = ::leaveSeason)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        if (grouped) Text(season?.let { seasonTitle(it.number) } ?: stringResource(R.string.library_seasons),
                            style = MaterialTheme.typography.headlineSmall, translate = false)
                        else Text("Files", style = MaterialTheme.typography.headlineSmall)
                        if (!grouped && files.isNotEmpty()) Text(pluralStringResource(R.plurals.library_video_count, files.size, files.size),
                            color = Muted, style = MaterialTheme.typography.labelLarge, translate = false)
                    }
                    if(state.busy || (grouped && grouping == null)) Text("Loading…")
                    Message(state.message)
                    if (files.isEmpty() && !state.busy) TvAction(stringResource(R.string.library_load_files),
                        modifier = Modifier.testTag("movie:files:retry")) { vm.files(item.hash) }
                }
            }
            if (grouped && season == null) {
                itemsIndexed(groups, key = { _, group -> "season:${group.key}" }) { index, group ->
                    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TvAction(seasonTitle(group.number), !state.busy,
                            Modifier.fillMaxWidth().then(if (index == fileFocusIndex)
                                Modifier.focusRequester(fileFocus) else Modifier)
                                .focusProperties { if (index == 0) up = groupingFocus }.testTag("movie:season:${group.key}"),
                            translate = false) { seasonKey = group.key; focusIndex = 1 }
                        val count = if (group.episodeCount > 0) pluralStringResource(R.plurals.library_episode_count, group.episodeCount, group.episodeCount)
                        else pluralStringResource(R.plurals.library_video_count, group.entries.size, group.entries.size)
                        Text(if (group.hasHistory && group.episodeCount > 0)
                            stringResource(R.string.library_season_watched, count, group.watchedCount) else count,
                            Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.labelLarge, color = Muted, translate = false)
                        if (group.episodeCount > 0) Box(Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(3.dp)
                            .background(Muted.copy(alpha = .2f)).semantics {
                                progressBarRangeInfo = ProgressBarRangeInfo(group.progress, 0f..1f)
                            }) { Box(Modifier.fillMaxWidth(group.progress).height(3.dp).background(Accent)) }
                    }
                }
            } else {
                val rows = if (grouped) season?.entries.orEmpty() else emptyList()
                val visible = if (grouped) rows.map { it.file } else files
                itemsIndexed(visible, key = { _, file -> "video:${file.hash}:${file.id}" }) { index, file ->
                    val label = if (grouped) episodeTitle(rows[index].label.episodes) else null
                    MovieFileAction(file, index + 1, enabled = !state.busy, episode = label, showFileDetails = grouped,
                        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("movie:file:${file.id}")
                            .then(if (index == fileFocusIndex)
                                Modifier.focusRequester(fileFocus) else Modifier)
                            .focusProperties { if (index == 0) up = if (grouped && season != null) seasonBackFocus else groupingFocus }
                    ) { vm.files(item.hash) { fresh -> fresh.firstOrNull { it.hash == file.hash && it.id == file.id }?.let { play(item.hash, it) } } }
                }
            }
        }
    }
    if(removing) Confirm("Remove from library?", "The torrent and its saved playback history will be removed.",
        { removing = false; restoreAction = "remove" }, destructive = true) { removing = false; vm.remove(item.hash, back) }

}

private val SeasonGroup.key: String get() = number?.toString() ?: "unknown"

@Composable private fun seasonTitle(number: Int?): String = when (number) {
    null -> stringResource(R.string.library_unknown_season)
    0 -> stringResource(R.string.library_specials)
    else -> stringResource(R.string.library_season_number, number)
}

@Composable private fun episodeTitle(episodes: List<Int>): String? = when (episodes.size) {
    0 -> null
    1 -> stringResource(R.string.library_episode_number, episodes.single())
    else -> {
        val numbers = if (episodes.zipWithNext().all { (a, b) -> b == a + 1 })
            "${episodes.first()}–${episodes.last()}" else episodes.joinToString(", ")
        stringResource(R.string.library_episode_numbers, numbers)
    }
}
