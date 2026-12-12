package tv.torrframe.features.torrentsearch.presentation

import tv.torrframe.ui.components.scrollEdgeFade
import tv.torrframe.ui.sound.UiBackHandler as BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.torrframe.ui.sound.UiDialog as Dialog
import androidx.tv.material3.*
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.*
import tv.torrserve.torrentsearch.model.*
import java.util.Locale

@Composable internal fun torrentText(en: String, ru: String) = if(LocalUiLanguage.current=="ru") ru else en
@Composable fun TorrentSearchScreen(state: TorrentSearchUi, vm: TorrentSearchViewModel, entryFocus: FocusRequester,
    back: () -> Unit) {
    val series = state.target?.type == MediaType.Series
    val snapshot = remember(state.snapshot, state.filters, state.sort, state.preferRussian, series) {
        state.filters.apply(state.snapshot, series, state.sort, state.preferRussian)
    }
    val facets = remember(state.snapshot.results, series) { ReleaseFilters.facets(state.snapshot.results, series) }
    var resultControl by remember(state.target) { mutableStateOf<ResultControl?>(null) }
    val list = rememberLazyListState()
    val listFocus = remember { FocusRequester() }
    val sourcesFocus = remember { FocusRequester() }
    val rowFocus = remember { FocusRequester() }
    var focusedKey by rememberSaveable(state.target) { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<TorrentResult?>(null) }
    var restoreFocus by remember { mutableStateOf(false) }
    var resultsHaveFocus by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    fun dismiss() { selected=null; restoreFocus=true }
    BackHandler(onBack=back)
    Column(Modifier.fillMaxSize().testTag("torrentsearch:screen"),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            TvBackAction(Modifier.focusRequester(entryFocus).focusProperties { down = sourcesFocus }
                .testTag("torrentsearch:back"),back)
            Column(Modifier.weight(1f)) {
                TvText(torrentText("Find torrents", "Поиск раздач"), style = MaterialTheme.typography.headlineSmall, translate = false)
                TvText(state.target?.title.orEmpty(),color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis,translate=false)
            }
            TvAction(torrentText("Retry","Повторить"),enabled=state.adding==null,
                modifier = Modifier.focusProperties { down = sourcesFocus }.testTag("torrentsearch:retry"), action = vm::retry)
        }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sourceLabel = when (state.source) {
                TorrentSearchSource.All -> torrentText("All sources", "Все источники")
                TorrentSearchSource.Builtin -> "TorrentSearch"
                TorrentSearchSource.Jackett -> "Jackett"
            }
            TvAction(sourceLabel, translate = false,
                modifier = Modifier.focusRequester(sourcesFocus).focusProperties {
                    up = entryFocus
                    if (snapshot.results.isNotEmpty()) down = listFocus
                }.testTag("torrentsearch:sources")) { resultControl = ResultControl.Sources }
            TvAction(torrentText("Russian first", "Русские выше"), selected = state.preferRussian,
                translate = false, modifier = Modifier.testTag("torrentsearch:russian")
                    .semantics { this.selected = state.preferRussian }, action = vm::toggleRussian)
            TvAction(torrentText("Filters", "Фильтры") + state.filters.activeCount.takeIf { it > 0 }?.let { " ($it)" }.orEmpty(),
                enabled = state.snapshot.results.isNotEmpty(), translate = false, modifier = Modifier.testTag("torrentsearch:filters")) { resultControl = ResultControl.Filters }
            TvAction(torrentText("Sort", "Сортировка"), enabled = state.snapshot.results.isNotEmpty(), translate = false, modifier = Modifier.testTag("torrentsearch:sort")) {
                resultControl = ResultControl.Sort
            }
        }
        if (state.queries.isNotEmpty()) TvText(state.queries.joinToString(" / "), color = Muted, maxLines = 1,
            overflow = TextOverflow.Ellipsis, translate = false, modifier = Modifier.testTag("torrentsearch:query"))
        TvText(torrentText("Results: ${snapshot.results.size}", "Найдено: ${snapshot.results.size}"), color = Muted,
            modifier = Modifier.testTag("torrentsearch:status"))
        val hiddenByPolicy = state.snapshot.hiddenByFilters
        val hiddenBySession = snapshot.hiddenByFilters - hiddenByPolicy
        if (hiddenByPolicy > 0) TvText(torrentText(
            "Excluded by TorrentSearch settings: $hiddenByPolicy", "Исключено настройками TorrentSearch: $hiddenByPolicy"),
            color = Muted)
        if (hiddenBySession > 0) TvText(hiddenByFilters(hiddenBySession), color = Muted)
        if(state.searching) {
            val finished=state.snapshot.sources.count { it.phase !in setOf(SourcePhase.Waiting,SourcePhase.Searching) }
            TvProgress(finished.toFloat() / state.snapshot.sources.size.coerceAtLeast(1),
                Modifier.testTag("torrentsearch:loading"))
        }
        val failed=state.snapshot.sources.count { it.phase.hasProblem }
        if(failed>0 && snapshot.results.isNotEmpty()) TvText(torrentText("Some sources returned incomplete results.","Часть источников вернула неполную выдачу."),color=Muted)
        if(state.adding!=null) TvText(actionProgress(state),color=Accent,modifier=Modifier.testTag("torrentsearch:adding"),translate=false)
        if(state.actionError!=null) TvText(actionError(state),color=Muted,modifier=Modifier.testTag("torrentsearch:action-error"),translate=false)
        if(!state.searching && snapshot.results.isEmpty()) TvText(
            if (hiddenBySession > 0) torrentText("Reset filters to see hidden results.", "Сбросьте фильтры, чтобы показать скрытые раздачи.")
            else if (hiddenByPolicy > 0) torrentText("Change TorrentSearch settings and retry.", "Измените настройки TorrentSearch и повторите поиск.")
            else if(state.snapshot.sources.isEmpty() && !state.searchError) torrentText("No enabled sources support this title. Choose sources in TorrentSearch settings.","Нет включённых источников для этого типа. Выберите их в настройках TorrentSearch.")
            else if(state.searchError || (failed>0 && failed==state.snapshot.sources.size)) torrentText("Search could not finish. Check the source statuses and retry.","Поиск не завершился. Проверьте статусы источников и повторите поиск.")
            else torrentText("No torrents found.","Раздачи не найдены."),color=Muted,modifier=Modifier.testTag("torrentsearch:empty"))
        LazyColumn(state=list,modifier=Modifier.weight(1f).fillMaxWidth().scrollEdgeFade(list, vertical = true).focusRequester(listFocus).onFocusChanged { resultsHaveFocus=it.hasFocus }.focusGroup().testTag("torrentsearch:results"),
            contentPadding=PaddingValues(6.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            itemsIndexed(snapshot.results,key={ _,row -> row.key }) { index,row ->
                TorrentRow(row,Modifier.fillMaxWidth()
                    .then(if(row.key==focusedKey)Modifier.focusRequester(rowFocus) else Modifier)
                    .focusProperties { if (index == 0) up = sourcesFocus }
                    .onFocusChanged { if(it.isFocused)focusedKey=row.key }) { selected=row }
            }
        }
    }
    LaunchedEffect(state.target) { withFrameNanos { }; entryFocus.requestFocus() }
    // Preserve the selected identity when a late source inserts higher-seeded torrents above it.
    LaunchedEffect(snapshot.results.map { it.key }) {
        val index=snapshot.results.indexOfFirst { it.key==focusedKey }
        if(index>=0 && resultsHaveFocus && windowFocused && selected==null && state.files.isEmpty()) {
            list.scrollToItem(index);withFrameNanos { };runCatching { rowFocus.requestFocus() }
        }
    }
    LaunchedEffect(restoreFocus,windowFocused) {
        if(restoreFocus && windowFocused) {
            val index=snapshot.results.indexOfFirst { it.key==focusedKey }
            if(index>=0)list.scrollToItem(index)
            withFrameNanos { };withFrameNanos { }
            runCatching { rowFocus.requestFocus() }.onFailure { entryFocus.requestFocus() }
            restoreFocus=false
        }
    }
    LaunchedEffect(state.adding,state.added,state.files,state.play) {
        if(selected!=null && state.adding==null && state.actionError==null && selected!!.key in state.added) dismiss()
    }
    resultControl?.let { control ->
        ResultControls(control, state, facets, vm) { resultControl = null }
    }
    selected?.let { row -> ActionMenu(row,state,vm,::dismiss) }
    if(state.files.isNotEmpty()) VideoFilesMenu(state,vm) { vm.closeFiles();restoreFocus=true }
}

@Composable private fun actionProgress(state: TorrentSearchUi) = if (state.loadingFiles)
    androidx.compose.ui.res.stringResource(tv.torrframe.R.string.library_files_loading)
else torrentText("Adding…","Добавление…")

@Composable private fun actionError(state: TorrentSearchUi) = state.fileProblem?.let {
    androidx.compose.ui.res.stringResource(it.resource, *it.formatArgs())
} ?: when (checkNotNull(state.actionError)) {
    TorrentActionError.Add -> torrentText("Could not add the torrent. Check TorrServer and the source, or select another result.","Не удалось добавить торрент. Проверьте TorrServer и источник или выберите другую раздачу.")
    TorrentActionError.Files -> torrentText("Torrent added, but video files are unavailable. Try later from the library.","Торрент добавлен, но список видео недоступен. Попробуйте позже из медиатеки.")
    TorrentActionError.Link -> androidx.compose.ui.res.stringResource(tv.torrframe.R.string.torrent_search_link_unavailable)
}

@Composable private fun hiddenByFilters(count: Int) =
    torrentText("Hidden by filters: $count", "Скрыто фильтрами: $count")

@Composable internal fun sourceStatus(source: SourceState): String {
    val count = source.count
    return when (source.phase) {
        SourcePhase.Waiting -> torrentText("waiting", "ожидание")
        SourcePhase.Searching -> if (count == 0) torrentText("searching…", "поиск…") else torrentText("$count found…", "найдено $count…")
        SourcePhase.Complete -> torrentText("$count found", "найдено $count")
        SourcePhase.Empty -> torrentText("no results", "ничего не найдено")
        SourcePhase.Partial -> when (source.issue) {
            SourcePhase.AccessRestricted -> torrentText("$count found, access restricted", "найдено $count, доступ ограничен")
            SourcePhase.AuthenticationRequired -> torrentText("$count found, sign-in required", "найдено $count, нужен вход")
            else -> torrentText("$count found, partial", "найдено $count, частично")
        }
        SourcePhase.AuthenticationRequired -> torrentText("sign-in required", "нужен вход")
        SourcePhase.AccessRestricted -> torrentText("access restricted", "доступ ограничен")
        SourcePhase.InvalidResponse -> torrentText("invalid response", "ошибка ответа")
        SourcePhase.TimedOut -> torrentText("timed out", "тайм-аут")
        SourcePhase.Unsupported -> torrentText("not supported by this server", "сервер не поддерживает поиск")
        SourcePhase.Unavailable -> torrentText("unavailable", "недоступен")
    }
}
private fun size(row: TorrentResult): String {
    row.sizeBytes?.let { value ->
        var n=value.toDouble();var unit=0;val units=listOf("B","KiB","MiB","GiB","TiB")
        while(n>=1024 && unit<units.lastIndex){n/=1024;unit++}
        return String.format(Locale.ROOT,"%.1f %s",n,units[unit])
    }
    return row.sizeText?.takeIf { it.isNotBlank() } ?: "—"
}
@Composable private fun TorrentRow(row: TorrentResult,modifier: Modifier,select: () -> Unit) {
    val shape=RoundedCornerShape(12.dp);val motion=rememberTvButtonMotion(shape=shape)
    Button(onClick={motion.activate();select()},modifier=modifier.then(motion.modifier).then(motion.pointerClick(action=select))
        .testTag("torrentsearch:row:${row.key}"),shape=ButtonDefaults.shape(shape),contentPadding=PaddingValues(12.dp),
        colors=motion.colors,border=motion.border,interactionSource=motion.interactions,
        scale=ButtonDefaults.scale(focusedScale=1f,pressedScale=1f)) {
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            TvText(row.title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis,translate=false)
            TvText(torrentText("Seeds: ","Сиды: ")+(row.seeds?.toString() ?: "—")+"   "+torrentText("Peers: ","Пиры: ")+(row.peers?.toString() ?: "—")+
                "   ·   "+size(row)+"   ·   "+row.trackers.sorted().joinToString(" / "),style=MaterialTheme.typography.labelLarge,translate=false)
            val summary = listOf(row.quality, row.release.audioLanguages.joinToString(" / ").uppercase(Locale.ROOT),
                row.release.studios.joinToString(" / "), releaseScope(row.release.scope)).filter(String::isNotBlank)
            if (summary.isNotEmpty()) TvText(summary.joinToString(" · "), style=MaterialTheme.typography.labelLarge,
                maxLines=2, overflow=TextOverflow.Ellipsis, translate=false)
        }
    }
}
@Composable private fun releaseScope(scope: ReleaseEpisodes): String {
    val season = scope.seasons?.let { if (it.first == it.last) "S${it.first}" else "S${it.first}–${it.last}" }
        ?: scope.seasonNumbers.sorted().joinToString(", ") { "S$it" }.ifBlank { null }
    val episodes = scope.episodes.sorted().let {
        when {
            it.isEmpty() -> null
            it.size > 2 && it.last() - it.first() == it.size - 1 -> "E${it.first()}–${it.last()}"
            else -> it.joinToString(", ") { number -> "E$number" }
        }
    }
    val pack = when {
        scope.special -> torrentText("Specials", "Спецвыпуски")
        scope.completeSeries -> torrentText("Complete series", "Полный сериал")
        scope.completeSeason -> torrentText("Complete season", "Полный сезон")
        else -> null
    }
    return listOfNotNull(season, episodes, pack).joinToString(" ")
}
@Composable private fun ActionMenu(row: TorrentResult,state: TorrentSearchUi,vm: TorrentSearchViewModel,dismiss: () -> Unit) {
    val first=remember { FocusRequester() };val back=remember { FocusRequester() }
    Dialog(onDismissRequest=dismiss) {
        Column(Modifier.width(440.dp).background(SurfaceContainer, TorrFrameShapes.dialog)
            .padding(20.dp).testTag("torrentsearch:actions"),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            TvText(row.title,style=MaterialTheme.typography.titleMedium,maxLines=2,translate=false)
            val subtitles = row.release.subtitleLanguages.joinToString(" / ").uppercase(Locale.ROOT)
            val voice = row.release.translations.map { translation ->
                when (translation) {
                    "dub" -> torrentText("Dubbed", "Дубляж")
                    "multi" -> torrentText("Multi-voice", "Многоголосый перевод")
                    "dual" -> torrentText("Two voices", "Двухголосый перевод")
                    "single" -> torrentText("Single voice", "Одноголосый перевод")
                    "author" -> torrentText("Named translator", "Авторский перевод")
                    else -> translation
                }
            }.joinToString(" / ")
            val technical = listOf(row.release.details, voice, subtitles.takeIf { it.isNotBlank() }?.let {
                torrentText("Subtitles: $it", "Субтитры: $it")
            }.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
            if (technical.isNotBlank()) TvText(technical, style = MaterialTheme.typography.bodyMedium, translate = false)
            val providers = row.sourceNames.sorted().joinToString(" / ")
            if (providers.isNotBlank()) TvText(torrentText("Sources: $providers", "Источники: $providers"),
                style = MaterialTheme.typography.bodyMedium, translate = false)
            if(state.actionError!=null)TvText(actionError(state),color=Muted,translate=false)
            if(state.adding!=null)TvText(actionProgress(state),color=Muted,translate=false)
            TvAction(if(row.key in state.added)torrentText("Added to TorrServer","Добавлено в TorrServer") else torrentText("Add to TorrServer","Добавить в TorrServer"),
                enabled=state.adding==null && row.key !in state.added,modifier=Modifier.fillMaxWidth().focusRequester(first).testTag("torrentsearch:add")) { vm.act(row,false) }
            TvAction(torrentText("Watch","Смотреть"),enabled=state.adding==null,modifier=Modifier.fillMaxWidth().testTag("torrentsearch:watch")) { vm.act(row,true) }
            TvBackAction(Modifier.focusRequester(back),dismiss)
        }
        LaunchedEffect(state.adding) { withFrameNanos { };if(state.adding!=null || row.key in state.added)back.requestFocus() else first.requestFocus() }
    }
}
@Composable private fun VideoFilesMenu(state: TorrentSearchUi,vm: TorrentSearchViewModel,dismiss: () -> Unit) {
    val first=remember { FocusRequester() }
    Dialog(onDismissRequest=dismiss) {
        Column(Modifier.width(560.dp).heightIn(max=400.dp).background(SurfaceContainer, TorrFrameShapes.dialog).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            TvText(torrentText("Choose a video","Выберите видео"),style=MaterialTheme.typography.titleLarge)
            val files = rememberLazyListState()
            LazyColumn(Modifier.weight(1f).scrollEdgeFade(files, vertical = true, background = SurfaceContainer), state = files, verticalArrangement=Arrangement.spacedBy(8.dp)) {
                itemsIndexed(state.files,key={_,file -> file.id}) { index,file ->
                    TvAction(file.path,modifier=Modifier.fillMaxWidth().then(if(index==0)Modifier.focusRequester(first)else Modifier)
                        .testTag("torrentsearch:file:${file.id}")) { vm.chooseFile(file) }
                }
            }
            TvBackAction(action=dismiss)
        }
        LaunchedEffect(Unit) { withFrameNanos { };first.requestFocus() }
    }
}
