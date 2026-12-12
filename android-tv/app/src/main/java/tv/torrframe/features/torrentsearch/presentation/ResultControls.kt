package tv.torrframe.features.torrentsearch.presentation

import androidx.compose.foundation.lazy.rememberLazyListState
import tv.torrframe.ui.components.scrollEdgeFade
import tv.torrframe.ui.theme.SurfaceContainer
import tv.torrframe.ui.theme.TorrFrameShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import tv.torrframe.ui.components.*
import tv.torrframe.ui.sound.UiDialog
import tv.torrframe.ui.theme.Muted
import tv.torrframe.ui.theme.Surface
import tv.torrserve.torrentsearch.model.*
import java.util.Locale

internal enum class ResultControl { Filters, Sort, Sources }

@Composable internal fun ResultControls(
    control: ResultControl, state: TorrentSearchUi, facets: Map<ReleaseFacet, List<String>>,
    vm: TorrentSearchViewModel, dismiss: () -> Unit,
) {
    val back = remember { FocusRequester() }
    var advanced by remember { mutableStateOf(false) }
    val sources = state.snapshot.sources.associateBy { it.id }
    val filters = state.filters
    UiDialog(onDismissRequest = dismiss) {
        Column(Modifier.widthIn(max = 540.dp).fillMaxWidth().heightIn(max = 560.dp)
            .background(SurfaceContainer, TorrFrameShapes.dialog).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TvBackAction(Modifier.focusRequester(back), dismiss)
                TvText(when (control) {
                    ResultControl.Filters -> torrentText("Filters", "Фильтры")
                    ResultControl.Sort -> torrentText("Sort", "Сортировка")
                    ResultControl.Sources -> torrentText("Sources", "Источники")
                }, style = MaterialTheme.typography.titleLarge)
            }
            val listState = rememberLazyListState()
            LazyColumn(Modifier.weight(1f, fill = false)
                .scrollEdgeFade(listState, vertical = true, background = SurfaceContainer), state = listState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (control) {
                    ResultControl.Sort -> items(ReleaseSort.entries) { order ->
                        TvAction(sortLabel(order), selected = state.sort == order, modifier = Modifier.fillMaxWidth().testTag("torrentsearch:sort:${order.name}")) {
                            vm.sort(order)
                            dismiss()
                        }
                    }
                    ResultControl.Sources -> {
                        val jackettAvailable = vm.jackettAvailable()
                        item {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvAction(torrentText("All active sources", "Все активные источники"), selected = state.source == TorrentSearchSource.All,
                                    enabled = state.adding == null, modifier = Modifier.testTag("torrentsearch:scope:all")) {
                                    vm.source(TorrentSearchSource.All)
                                    dismiss()
                                }
                                TvAction("TorrentSearch", selected = state.source == TorrentSearchSource.Builtin, translate = false,
                                    enabled = state.adding == null, modifier = Modifier.testTag("torrentsearch:scope:builtin")) {
                                    vm.source(TorrentSearchSource.Builtin)
                                    dismiss()
                                }
                                TvAction("Jackett", selected = state.source == TorrentSearchSource.Jackett, translate = false,
                                    enabled = jackettAvailable && state.adding == null, modifier = Modifier.testTag("torrentsearch:scope:jackett")) {
                                    vm.source(TorrentSearchSource.Jackett)
                                    dismiss()
                                }
                            }
                            if (!jackettAvailable) {
                                TvText(torrentText("Enable and configure Jackett in Search settings.",
                                    "Включите и настройте Jackett в настройках поиска."), color = Muted)
                            }
                        }
                        item {
                            TvAction(torrentText("Show all results", "Показать все результаты"),
                                selected = filters.values[ReleaseFacet.Source].isNullOrEmpty()) {
                                vm.filter(filters.copy(values = filters.values - ReleaseFacet.Source))
                            }
                        }
                        items(state.snapshot.sources, key = { it.id }) { source ->
                            TvAction("${source.name} · ${sourceStatus(source)}", translate = false,
                                enabled = source.id in facets[ReleaseFacet.Source].orEmpty(),
                                selected = source.id in filters.values[ReleaseFacet.Source].orEmpty(),
                                modifier = Modifier.fillMaxWidth()) {
                                vm.filter(filters.toggle(ReleaseFacet.Source, source.id))
                            }
                        }
                    }
                    ResultControl.Filters -> {
                        item {
                            TvAction(torrentText("Reset filters", "Сбросить фильтры"), enabled = filters.activeCount > 0,
                                modifier = Modifier.testTag("torrentsearch:reset-filters")) {
                                vm.filter(ReleaseFilters())
                            }
                        }
                        val activeFacets = (facets.keys + filters.values.keys).filter {
                            it != ReleaseFacet.Source && (advanced || !it.advanced)
                        }
                        items(activeFacets) { facet ->
                            val values = (facets[facet].orEmpty() + filters.values[facet].orEmpty()).distinct()
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvText(facetLabel(facet), color = Muted)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    values.forEach { value ->
                                        TvAction(facetValue(facet, value, sources), selected = value in filters.values[facet].orEmpty(),
                                            translate = false, modifier = Modifier.testTag("torrentsearch:facet:${facet.name}:$value")) {
                                            vm.filter(filters.toggle(facet, value))
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            TvAction(if (advanced) torrentText("Hide advanced filters", "Скрыть дополнительные фильтры")
                            else torrentText("Advanced filters", "Дополнительные фильтры"), selected = advanced) { advanced = !advanced }
                        }
                        if (advanced) {
                            item {
                                Threshold(torrentText("Minimum seeds", "Минимум сидов"), listOf(1L, 5L, 10L, 20L, 50L, 100L), filters.minSeeds) {
                                    vm.filter(filters.copy(minSeeds = it))
                                }
                            }
                            item {
                                val gib = TorrentSearchOptions.GIB
                                val selected = filters.minBytes?.div(gib)
                                Threshold(torrentText("Minimum size, GiB", "Минимальный размер, ГиБ"), listOf(1L, 2L, 4L, 8L, 16L, 32L), selected) {
                                    val bytes = it?.times(gib)
                                    vm.filter(filters.copy(minBytes = bytes, maxBytes = filters.maxBytes?.takeIf { max -> bytes == null || max >= bytes }))
                                }
                            }
                            item {
                                val gib = TorrentSearchOptions.GIB
                                val selected = filters.maxBytes?.div(gib)
                                Threshold(torrentText("Maximum size, GiB", "Максимальный размер, ГиБ"), listOf(1L, 2L, 4L, 8L, 16L, 32L, 64L), selected) {
                                    val bytes = it?.times(gib)
                                    vm.filter(filters.copy(maxBytes = bytes, minBytes = filters.minBytes?.takeIf { min -> bytes == null || min <= bytes }))
                                }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; back.requestFocus() }
    }
}

@Composable private fun Threshold(label: String, values: List<Long>, selected: Long?, change: (Long?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TvText(label, color = Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvAction(torrentText("Any", "Любой"), selected = selected == null) { change(null) }
            values.forEach { value -> TvAction(value.toString(), selected = selected == value) { change(value) } }
        }
    }
}

@Composable private fun sortLabel(sort: ReleaseSort) = when (sort) {
    ReleaseSort.Recommended -> torrentText("Recommended", "Рекомендуемые")
    ReleaseSort.Seeds -> torrentText("Most seeds", "Больше сидов")
    ReleaseSort.Peers -> torrentText("Most peers", "Больше пиров")
    ReleaseSort.Resolution -> torrentText("Highest resolution", "Выше разрешение")
    ReleaseSort.SizeSmall -> torrentText("Smallest first", "Сначала маленькие")
    ReleaseSort.SizeLarge -> torrentText("Largest first", "Сначала большие")
    ReleaseSort.Recent -> torrentText("Most recent", "Сначала новые")
    ReleaseSort.Oldest -> torrentText("Oldest first", "Сначала старые")
    ReleaseSort.Title -> torrentText("Title", "По названию")
}

@Composable private fun facetLabel(facet: ReleaseFacet): String = when (facet) {
    ReleaseFacet.Resolution -> torrentText("Resolution", "Разрешение")
    ReleaseFacet.Audio -> torrentText("Audio language", "Язык озвучки")
    ReleaseFacet.Studio -> torrentText("Voice studio", "Студия озвучки")
    ReleaseFacet.Season -> torrentText("Season", "Сезон")
    ReleaseFacet.Format -> torrentText("Format", "Формат")
    ReleaseFacet.Color -> torrentText("HDR / Dolby Vision", "HDR / Dolby Vision")
    ReleaseFacet.VideoCodec -> torrentText("Video codec", "Видеокодек")
    ReleaseFacet.Subtitles -> torrentText("Subtitles", "Субтитры")
    ReleaseFacet.Source -> torrentText("Source", "Источник")
}

@Composable private fun facetValue(facet: ReleaseFacet, value: String, sources: Map<String, SourceState>) = when (facet) {
    ReleaseFacet.Audio -> value.uppercase(Locale.ROOT)
    ReleaseFacet.Source -> sources[value]?.name ?: value
    ReleaseFacet.Subtitles -> if (value == "available") torrentText("Available", "Есть") else torrentText("None", "Нет")
    else -> value
}
