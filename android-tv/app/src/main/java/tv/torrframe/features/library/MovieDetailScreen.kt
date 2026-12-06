package tv.torrframe.features.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.MaterialTheme
import tv.torrframe.R
import tv.torrframe.core.models.*
import tv.torrframe.features.catalog.domain.*
import tv.torrframe.features.player.preferredVideo
import tv.torrframe.features.metadata.MetadataEditorDialog
import tv.torrframe.ui.components.*
import tv.torrframe.ui.sound.UiBackHandler as BackHandler
import tv.torrframe.ui.theme.*

private sealed interface DetailRow {
    val key: String
    data class Cards(val groups: List<SeasonGroup>) : DetailRow {
        override val key = "seasons:${groups.first().key}"
    }
    data class Heading(val number: Int?) : DetailRow { override val key = "heading:$number" }
    data class Episode(val entry: SeasonFile) : DetailRow { override val key = entry.file.episodeKey }
    data class File(val file: TorrentFile) : DetailRow { override val key = file.episodeKey }
}

@Composable fun MovieDetailScreen(item: LibraryItem, state: LibraryUi, vm: LibraryViewModel,
    back: () -> Unit, torrentSearch: (() -> Unit)? = null, restoreTorrentFocus: Boolean = false,
    jackettEnabled: Boolean = false, jackettSearch: (() -> Unit)? = null, restoreJackettFocus: Boolean = false,
    groupSeriesBySeason: Boolean = true, play: (String, TorrentFile) -> Unit) {
    var removing by remember { mutableStateOf(false) }
    var editingMetadata by rememberSaveable(item.hash) { mutableStateOf(false) }
    var restoreMetadata by remember { mutableStateOf(false) }
    val metadataFocus = remember { FocusRequester() }
    var restoreRemove by remember { mutableStateOf(false) }
    var infoKey by rememberSaveable(item.hash) { mutableStateOf<String?>(null) }
    val watchFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val torrentFocus = remember { FocusRequester() }
    val removeFocus = remember { FocusRequester() }
    val jackettFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val targetFocus = remember { FocusRequester() }
    var jackettFocused by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    var filesRequested by remember(item.hash) { mutableStateOf(false) }
    var focusKey by remember(item.hash) { mutableStateOf<String?>(null) }
    var returningTo by rememberSaveable(item.hash) { mutableStateOf<String?>(null) }
    var seasonKey by rememberSaveable(item.hash) { mutableStateOf<String?>(null) }
    var allEpisodes by rememberSaveable(item.hash) { mutableStateOf(false) }
    val files = remember(item.files) { item.files.filter { it.isVideo } }
    var grouping by remember(item.hash) { mutableStateOf<SeasonGrouping?>(null) }
    LaunchedEffect(item.hash, files) { grouping = vm.seasons(item.hash, files) }
    val groups = grouping?.groups.orEmpty()
    val season = groups.find { it.key == seasonKey }
    val isSeries = item.metadata?.kind == MediaKind.Tv
    val canGroup = grouping?.canGroupBySeasons(isSeries) == true
    val grouped = canGroup && groupSeriesBySeason
    val continuing = grouping?.takeIf { it.hasEpisodes || isSeries }?.continueWatching(isSeries)
    val latest = grouping?.lastPlayed
    val metadata = item.metadata
    val directRef = metadata?.takeIf { isSeries && it.provider.uppercase(java.util.Locale.ROOT) in setOf("TMDB", "CUB") }
        ?.id?.toIntOrNull()?.takeIf { it > 0 }?.let { CatalogRef(it, CatalogType.Tv) }
    val language by vm.episodeLanguage.collectAsState(initial = vm.currentEpisodeLanguage)
    val posterLanguage by vm.posterLanguage.collectAsState(initial = vm.currentPosterLanguage)
    var resolvedRef by remember(metadata, language) { mutableStateOf<CatalogRef?>(null) }
    val openedEpisodes = season != null || allEpisodes
    LaunchedEffect(metadata, language, grouped, openedEpisodes, directRef) {
        if (grouped && metadata != null && isSeries && directRef == null && resolvedRef == null) {
            resolvedRef = vm.resolveEpisodeSeries(metadata, language, openedEpisodes)
        }
    }
    val ref = directRef ?: resolvedRef
    val seasonDetails = remember(ref, language, posterLanguage) { mutableStateMapOf<Int, CatalogSeason>() }
    var posters by remember(ref, language, posterLanguage) { mutableStateOf(emptyMap<Int, String>()) }
    val seasonNumbers = remember(groups) { groups.mapNotNull(SeasonGroup::number) }
    LaunchedEffect(ref, language, posterLanguage, grouped, allEpisodes, seasonNumbers) {
        if (!grouped || allEpisodes || ref == null) return@LaunchedEffect
        val cached = vm.cachedSeasonPosters(ref, seasonNumbers, language)
        posters = cached
        if (seasonNumbers.any { it !in cached }) posters = cached + vm.seasonPosters(ref, language)
    }
    val seasonsByFile = remember(groups) {
        groups.filter { it.number != null }.flatMap { group ->
            group.entries.map { it.file.episodeKey to requireNotNull(group.number) }
        }.toMap()
    }
    LaunchedEffect(ref, language, posterLanguage, grouped, allEpisodes, season?.number, seasonsByFile) {
        if (!grouped || ref == null) return@LaunchedEffect
        if (!allEpisodes) {
            season?.number?.let { number ->
                vm.seasonDetails(ref, number, language).collect { result -> result.data?.let { seasonDetails[number] = it } }
            }
        } else {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.mapNotNull { seasonsByFile[it.key] }.distinct().take(2) }
                .collectLatest { numbers ->
                    coroutineScope {
                        numbers.filterNot(seasonDetails::containsKey).forEach { number ->
                            launch {
                                vm.seasonDetails(ref, number, language).collect { result ->
                                    result.data?.let { seasonDetails[number] = it }
                                }
                            }
                        }
                    }
                }
        }
    }

    LaunchedEffect(jackettEnabled) {
        if (!jackettEnabled && jackettFocused) { withFrameNanos { }; (if (torrentSearch != null) torrentFocus else watchFocus).requestFocus() }
    }
    LaunchedEffect(restoreMetadata) {
        if (restoreMetadata) { withFrameNanos { }; metadataFocus.requestFocus(); restoreMetadata = false }
    }
    LaunchedEffect(restoreRemove) {
        if (restoreRemove) { withFrameNanos { }; removeFocus.requestFocus(); restoreRemove = false }
    }
    LaunchedEffect(item.hash) {
        withFrameNanos { }
        if (returningTo != null) focusKey = returningTo
        else if (restoreTorrentFocus && torrentSearch != null) (if (restoreJackettFocus && jackettEnabled) jackettFocus else torrentFocus).requestFocus()
        else backFocus.requestFocus()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        returningTo?.let { focusKey = it; returningTo = null }
    }

    // Cached file paths are sufficient to build the grouped view.
    LaunchedEffect(item.hash, state.busy) {
        if (!state.busy && !filesRequested && item.torrentHashes.any { member -> files.none { it.hash.ifBlank { item.hash } == member } }) {
            filesRequested = true
            vm.files(item.hash)
        }
    }
    BackHandler(grouped && !allEpisodes && season != null) {
        focusKey = season?.let { "season:${it.key}" }
        seasonKey = null
    }

    fun episodeDetails(entry: SeasonFile): CatalogEpisode? {
        if (grouping?.isUnambiguousShow(entry.file.hash) != true) return null
        val number = entry.label.episodes.singleOrNull() ?: return null
        return entry.label.season?.let { seasonDetails[it]?.episodes?.get(number) }
    }
    fun launch(file: TorrentFile) {
        returningTo = file.episodeKey
        play(file.hash.ifBlank { item.hash }, file)
    }
    fun watch() = vm.files(item.hash) { currentFiles ->
        val current = vm.seasons(item.hash, currentFiles)
        val preferred = if (current.hasEpisodes || isSeries) current.continueWatching(isSeries) ?: currentFiles.singleOrNull()
            else preferredVideo(item, currentFiles)
        if (preferred != null) {
            if (grouped && !allEpisodes) {
                seasonKey = groups.firstOrNull { group -> group.entries.any { it.file.episodeKey == preferred.episodeKey } }?.key
            }
            launch(preferred)
        } else if (grouped && latest != null) {
            if (!allEpisodes) seasonKey = groups.firstOrNull { group -> group.entries.any { it.file == latest } }?.key
            focusKey = latest.episodeKey
        } else {
            focusKey = if (grouped) { if (allEpisodes) groups.firstOrNull()?.entries?.firstOrNull()?.file?.episodeKey else "tabs" }
                else currentFiles.firstOrNull()?.episodeKey
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().headerEdgeFade(enabled = list.canScrollBackward)) {
        val compactHeader = isSeries || canGroup
        val heroHeight = if (compactHeader) (maxHeight * .48f).coerceIn(200.dp, 264.dp)
            else (maxHeight * .68f).coerceIn(280.dp, 420.dp)
        val layout = LocalTvLayout.current
        val columns = ((maxWidth.value - 32) / if (layout.television) 190 else 150).toInt()
            .coerceIn(1, if (layout.television) 5 else if (layout.compact) 2 else 3)
        val rows = remember(files, groups, grouped, season, allEpisodes, columns) {
            if (!grouped) files.map { DetailRow.File(it) } else buildList<DetailRow> {
                if (!allEpisodes) groups.chunked(columns).forEach { add(DetailRow.Cards(it)) }
                val listed = if (allEpisodes) groups else listOfNotNull(season)
                listed.forEach { group ->
                    add(DetailRow.Heading(group.number))
                    group.entries.forEach { add(DetailRow.Episode(it)) }
                }
            }
        }
        LaunchedEffect(focusKey, rows, grouped, grouping, state.busy) {
            val key = focusKey ?: return@LaunchedEffect
            if (state.busy || (groupSeriesBySeason && grouping == null)) return@LaunchedEffect
            val row = rows.indexOfFirst { row ->
                row.key == key.removeSuffix(":info") || row is DetailRow.Cards && row.groups.any { "season:${it.key}" == key }
            }
            if (key == "tabs" || row >= 0) {
                val index = if (key == "tabs") 1 else row + 2
                if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
                withFrameNanos { }
                runCatching { (if (key == "tabs") contentFocus else targetFocus).requestFocus() }
            }
            focusKey = null
            returningTo = null
        }
        LazyColumn(Modifier.fillMaxSize().testTag("movie:content"), state = list,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item("hero") { MovieDetailHeader(item, heroHeight, compactHeader, backFocus, watchFocus, back) {
                FlowRow(Modifier.fillMaxWidth().testTag("movie:actions"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    TvIconAction(R.drawable.ic_play, if (item.inProgress || continuing != null) "Continue Watching" else "Watch",
                        Modifier.focusRequester(watchFocus).focusProperties {
                            up = backFocus
                            if (files.isNotEmpty()) down = contentFocus
                        }.testTag("movie:watch"), enabled = !state.busy, iconSize = 18.dp) { watch() }
                    TvIconAction(R.drawable.ic_delete, "Remove", Modifier.focusRequester(removeFocus)
                        .focusProperties { up = backFocus }.testTag("movie:remove"), enabled = !state.busy, iconSize = 18.dp) { removing = true }
                    TvAction(stringResource(R.string.library_metadata_action), !state.busy,
                        Modifier.focusRequester(metadataFocus).focusProperties { up = backFocus }.testTag("movie:metadata"),
                        singleLine = true, icon = R.drawable.ic_refresh, translate = false) { editingMetadata = true }
                    if (torrentSearch != null) TvAction("TorrentSearch", modifier = Modifier.focusRequester(torrentFocus)
                        .focusProperties { up = backFocus }.testTag("movie:torrentsearch"), singleLine = true, icon = R.drawable.ic_search, action = torrentSearch)
                    if (jackettEnabled) TvAction("Jackett", enabled = jackettSearch != null, modifier = Modifier.focusRequester(jackettFocus)
                        .onFocusChanged { jackettFocused = it.isFocused }.focusProperties { up = backFocus }.testTag("movie:jackett"),
                        translate = false, singleLine = true, icon = R.drawable.ic_extension) { jackettSearch?.invoke() }
                }
            } }
            item("files") {
                Column(Modifier.fillMaxWidth().testTag("movie:files"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (grouped) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvAction(stringResource(R.string.library_seasons), modifier = Modifier.weight(1f)
                            .then(if (!allEpisodes) Modifier.focusRequester(contentFocus) else Modifier)
                            .focusProperties { up = watchFocus }.semantics { selected = !allEpisodes }.testTag("movie:tab:seasons"),
                            icon = R.drawable.ic_seasons, selected = !allEpisodes, translate = false) { allEpisodes = false }
                        TvAction(stringResource(R.string.library_episodes), modifier = Modifier.weight(1f)
                            .then(if (allEpisodes) Modifier.focusRequester(contentFocus) else Modifier)
                            .focusProperties { up = watchFocus }.semantics { selected = allEpisodes }.testTag("movie:tab:episodes"),
                            icon = R.drawable.ic_episodes, selected = allEpisodes, translate = false) { allEpisodes = true }
                    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TvText("Files", style = MaterialTheme.typography.headlineSmall)
                        if (files.isNotEmpty()) TvText(pluralStringResource(R.plurals.library_video_count, files.size, files.size),
                            color = Muted, style = MaterialTheme.typography.labelLarge, translate = false)
                    }
                    if (state.busy) TvText("Loading…")
                    Message(state.message)
                    if (files.isEmpty() && !state.busy) TvAction(stringResource(R.string.library_load_files),
                        modifier = Modifier.testTag("movie:files:retry")) { vm.files(item.hash) }
                }
            }
            itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                val padding = Modifier.fillMaxWidth()
                fun Modifier.requested(key: String) = if (focusKey == key) focusRequester(targetFocus) else this
                when (row) {
                    is DetailRow.Cards -> Row(padding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.groups.forEach { group ->
                            val poster = group.number?.let { seasonDetails[it]?.poster?.takeIf(String::isNotBlank) ?: posters[it] }
                            SeasonCard(group, selected = seasonKey == group.key,
                                poster = poster,
                                modifier = Modifier.weight(1f).requested("season:${group.key}")
                                    .focusProperties { if (index == 0) up = contentFocus }, enabled = !state.busy) {
                                seasonKey = group.key
                                focusKey = group.entries.firstOrNull()?.file?.episodeKey
                            }
                        }
                        repeat(columns - row.groups.size) { Spacer(Modifier.weight(1f)) }
                    }
                    is DetailRow.Heading -> TvText(seasonTitle(row.number), padding.padding(top = 8.dp),
                        style = MaterialTheme.typography.titleLarge, translate = false)
                    is DetailRow.Episode -> {
                        val entry = row.entry
                        val file = entry.file
                        Box(padding) {
                            EpisodeCard(entry, episodeDetails(entry), Modifier.requested(row.key).testTag("movie:file:${file.id}"),
                                infoModifier = Modifier.requested("${row.key}:info"), enabled = !state.busy, play = {
                                    vm.files(item.hash) { fresh -> fresh.firstOrNull { it.episodeKey == row.key }?.let(::launch) }
                                }, showInfo = { infoKey = row.key })
                        }
                    }
                    is DetailRow.File -> MovieFileAction(row.file, index + 1,
                        padding.requested(row.key).then(if (index == 0) Modifier.focusRequester(contentFocus)
                            .focusProperties { up = watchFocus } else Modifier)
                            .testTag("movie:file:${row.file.id}"), enabled = !state.busy) {
                        vm.files(item.hash) { fresh -> fresh.firstOrNull { it.episodeKey == row.key }?.let(::launch) }
                    }
                }
            }
        }
    }
    val infoEntry = remember(infoKey, groups, grouped) {
        val key = infoKey
        if (!grouped || key == null) null
        else groups.firstNotNullOfOrNull { group -> group.entries.firstOrNull { it.file.episodeKey == key } }
    }
    infoEntry?.let { entry ->
        val key = entry.file.episodeKey
        EpisodeFileDetails(entry, episodeDetails(entry), enabled = !state.busy,
            close = { infoKey = null; focusKey = "$key:info" },
            play = {
                infoKey = null
                vm.files(item.hash) { fresh -> fresh.firstOrNull { it.episodeKey == key }?.let(::launch) }
            })
    }
    if (editingMetadata) MetadataEditorDialog(item, vm.metadataEditor, refresh = { vm.metadata(item.hash) }) {
        editingMetadata = false
        restoreMetadata = true
    }
    if (removing) Confirm("Remove from library?", "The torrent and its saved playback history will be removed.",
        { removing = false; restoreRemove = true }, destructive = true) { removing = false; vm.remove(item.hash, back) }
}
