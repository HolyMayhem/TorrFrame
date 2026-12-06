package tv.torrframe.features.library

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberConstraintsSizeResolver
import kotlinx.coroutines.launch
import tv.torrframe.R
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.features.catalog.domain.CatalogEpisode
import tv.torrframe.features.catalog.presentation.rememberCatalogImagePainter
import tv.torrframe.features.player.playbackTime
import tv.torrframe.ui.components.*
import tv.torrframe.ui.sound.UiDialog
import tv.torrframe.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal val SeasonGroup.key: String get() = number?.toString() ?: "unknown"
internal val TorrentFile.episodeKey: String get() = "video:$hash:$id"

@Composable internal fun seasonTitle(number: Int?): String = when (number) {
    null -> stringResource(R.string.library_unknown_season)
    0 -> stringResource(R.string.library_specials)
    else -> stringResource(R.string.library_season_number, number)
}

@Composable internal fun SeasonCard(group: SeasonGroup, selected: Boolean, poster: String?,
    modifier: Modifier = Modifier, enabled: Boolean, open: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val color = if (selected) androidx.compose.ui.graphics.lerp(Surface, Accent, .10f) else Surface
    val motion = rememberTvButtonMotion(enabled, shape = shape, container = color,
        outline = if (selected) Accent.copy(alpha = .55f) else Color.Transparent,
        focusedContainer = SurfaceSecondary, focusedContent = TextPrimary, focusedOutline = Accent)
    motion.LabeledButton(onClick = { motion.activate(); open() }, enabled = enabled,
        modifier = modifier.heightIn(min = 84.dp).testTag("movie:season:${group.key}")
            .semantics { this.selected = selected }
            .then(motion.modifier).then(motion.pointerClick(enabled, action = open)),
        shape = shape, padding = PaddingValues(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TvText(seasonTitle(group.number), style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, translate = false)
                val count = if (group.episodeCount > 0) {
                    pluralStringResource(R.plurals.library_season_progress, group.episodeCount, group.watchedCount, group.episodeCount)
                } else pluralStringResource(R.plurals.library_video_count, group.entries.size, group.entries.size)
                TvText(count, color = Muted, style = MaterialTheme.typography.labelMedium, translate = false)
                if (group.episodeCount > 0) EpisodeProgress(group.progress, Modifier.padding(top = 4.dp))
            }
            if (!poster.isNullOrBlank()) {
                CatalogArtwork(poster, "movie:season-art:loaded", Modifier.width(40.dp).aspectRatio(2f / 3)
                    .clip(RoundedCornerShape(8.dp)))
            }
        }
    }
}

@Composable internal fun EpisodeCard(entry: SeasonFile, details: CatalogEpisode?, modifier: Modifier = Modifier,
    infoModifier: Modifier = Modifier, enabled: Boolean, play: () -> Unit, showInfo: () -> Unit) {
    val file = entry.file
    val shape = RoundedCornerShape(12.dp)
    val motion = rememberTvButtonMotion(enabled, shape = shape, outline = Color.Transparent,
        focusedContainer = SurfaceSecondary, focusedContent = TextPrimary, focusedOutline = Accent)
    val playFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    Row(Modifier.fillMaxWidth().background(Surface, shape), verticalAlignment = Alignment.CenterVertically) {
        motion.LabeledButton(onClick = { motion.activate(); play() }, enabled = enabled,
            modifier = modifier.weight(1f).focusRequester(playFocus).focusProperties { right = infoFocus }
                .then(motion.modifier).then(motion.pointerClick(enabled, action = play)),
            shape = shape, padding = PaddingValues(12.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val showSummary = maxWidth >= 320.dp
                val previewWidth = (maxWidth * .28f).coerceIn(72.dp, 160.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    EpisodePreview(details?.still, Modifier.width(previewWidth).aspectRatio(16f / 9))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val facts = listOfNotNull(episodeCode(entry), episodeDuration(entry, details))
                            .joinToString(" · ")
                        if (facts.isNotBlank()) TvText(facts, style = MaterialTheme.typography.labelMedium,
                            color = Muted, translate = false)
                        TvText(episodeName(entry, details), style = MaterialTheme.typography.titleMedium, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, translate = false)
                        if (showSummary && !details?.overview.isNullOrBlank()) TvText(details.overview,
                            style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, translate = false)
                        if (file.watchedFraction >= 1f) TvText("✓ " + stringResource(R.string.library_episode_watched),
                            color = TextPrimary, style = MaterialTheme.typography.labelMedium, translate = false)
                        else if (file.position > 0L) {
                            if (file.duration > 0) EpisodeProgress(file.watchedFraction)
                            else TvText(stringResource(R.string.library_episode_in_progress), color = Muted,
                                style = MaterialTheme.typography.labelMedium, translate = false)
                        }
                    }
                }
            }
        }
        val infoShape = RoundedCornerShape(8.dp)
        val info = rememberTvButtonMotion(shape = infoShape, container = Color.Transparent, content = TextPrimary,
            outline = Color.Transparent, focusedContainer = SurfaceSecondary, focusedOutline = Accent,
            focusedContent = TextPrimary)
        info.LabeledButton(onClick = { info.activate(); showInfo() },
            modifier = infoModifier.padding(end = 8.dp).heightIn(min = 48.dp).focusRequester(infoFocus)
                .focusProperties { left = playFocus }
                .testTag("movie:file-info:${file.id}").then(info.modifier)
                .then(info.pointerClick(action = showInfo)),
            shape = infoShape, padding = PaddingValues(horizontal = 8.dp)) {
            TvText(stringResource(R.string.library_episode_details), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis, translate = false)
        }
    }
}

@Composable internal fun EpisodeFileDetails(entry: SeasonFile, details: CatalogEpisode?,
    enabled: Boolean, close: () -> Unit, play: () -> Unit) {
    val file = entry.file
    val size = file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(LocalContext.current, it) }
    val source = when (file.source) {
        "Jackett" -> "Jackett"
        "TorrentSearch" -> "TorrentSearch"
        "Manual" -> stringResource(R.string.library_source_manual)
        else -> stringResource(R.string.library_source_unknown)
    }
    val language = LocalContext.current.resources.configuration.locales[0]
    val date = remember(details?.airDate, language) {
        details?.airDate?.takeIf(String::isNotBlank)?.let { raw ->
            runCatching { LocalDate.parse(raw).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(language)) }
                .getOrNull()
        }
    }
    SeriesInfoDialog("movie:episode-details", close, if (enabled) play else null) {
        EpisodePreview(details?.still, Modifier.fillMaxWidth().aspectRatio(16f / 9))
        val code = episodeCode(entry) ?: episodeTitle(entry.label.episodes)
        if (code != null) TvText(code, color = AccentText, style = MaterialTheme.typography.labelLarge, translate = false)
        TvText(episodeName(entry, details), style = MaterialTheme.typography.headlineSmall, translate = false)
        episodeDuration(entry, details)?.let {
            TvText(stringResource(R.string.library_episode_duration, it), color = Muted, translate = false)
        }
        if (date != null) TvText(stringResource(R.string.library_episode_air_date, date), color = Muted, translate = false)
        if (!details?.overview.isNullOrBlank()) TvText(details.overview, translate = false)
        TvText(stringResource(R.string.library_file_details), Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.titleMedium, translate = false)
        TvText(file.path, style = MaterialTheme.typography.bodySmall, translate = false)
        TvText(listOfNotNull(file.path.substringAfterLast('.', "").uppercase(Locale.ROOT).takeIf(String::isNotBlank), size, source)
            .joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodySmall, translate = false)
    }
}

@Composable internal fun SeriesInfoDialog(tag: String, close: () -> Unit, play: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    val television = LocalTvLayout.current.television
    val bodyFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 80.dp.toPx() }
    UiDialog(onDismissRequest = close) {
        BoxWithConstraints(Modifier.widthIn(max = 540.dp).fillMaxWidth()) {
            val scrollNavigation = if (television) Modifier.focusRequester(bodyFocus).focusProperties { down = closeFocus }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false
                    else when {
                        event.key == Key.DirectionDown && scroll.canScrollForward -> {
                            scope.launch { scroll.scrollBy(step) }; true
                        }
                        event.key == Key.DirectionUp && scroll.canScrollBackward -> {
                            scope.launch { scroll.scrollBy(-step) }; true
                        }
                        else -> false
                    }
                }.focusable() else Modifier
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight * .92f)
                .background(Surface, RoundedCornerShape(24.dp)).padding(if (television) 24.dp else 16.dp).testTag(tag),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f, fill = false).fillMaxWidth().then(scrollNavigation).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TvAction(stringResource(R.string.library_close_details),
                        modifier = Modifier.focusRequester(closeFocus).focusProperties { if (television) up = bodyFocus },
                        translate = false, action = close)
                    if (play != null) TvAction("Watch", modifier = Modifier
                        .focusProperties { if (television) up = bodyFocus }.testTag("movie:details:play"),
                        icon = R.drawable.ic_play, action = play)
                }
            }
        }
    }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
}

@Composable private fun CatalogArtwork(url: String, loadedTag: String, modifier: Modifier) {
    val resolver = rememberConstraintsSizeResolver()
    val painter = rememberCatalogImagePainter(url, resolver)
    val state by painter.state.collectAsStateWithLifecycle()
    Box(modifier.then(resolver)) {
        if (state is AsyncImagePainter.State.Success) Image(painter, null,
            Modifier.matchParentSize().testTag(loadedTag), contentScale = ContentScale.Crop)
    }
}

@Composable private fun EpisodePreview(url: String?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceSecondary), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_episodes), null, Modifier.size(20.dp),
            colorFilter = ColorFilter.tint(Muted))
        if (!url.isNullOrBlank()) CatalogArtwork(url, "movie:still:loaded", Modifier.matchParentSize())
    }
}

@Composable private fun EpisodeProgress(value: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(2.dp)).background(Outline)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f) }) {
        Box(Modifier.fillMaxWidth(value).fillMaxHeight().background(Accent))
    }
}

@Composable private fun episodeName(entry: SeasonFile, details: CatalogEpisode?): String =
    details?.title?.takeIf(String::isNotBlank) ?: episodeTitle(entry.label.episodes)
        ?: entry.file.path.substringAfterLast('/').substringAfterLast('\\')

private fun episodeCode(entry: SeasonFile): String? =
    entry.label.season?.takeIf { entry.label.episodes.isNotEmpty() }?.let { season ->
        "S" + season.toString().padStart(2, '0') +
            entry.label.episodes.joinToString("") { "E" + it.toString().padStart(2, '0') }
    }

private fun episodeDuration(entry: SeasonFile, details: CatalogEpisode?): String? =
    if (entry.file.duration > 0) playbackTime(entry.file.duration)
    else details?.runtime?.let { playbackTime(it * 60_000L) }

@Composable private fun episodeTitle(episodes: List<Int>): String? = when (episodes.size) {
    0 -> null
    1 -> stringResource(R.string.library_episode_number, episodes.single())
    else -> stringResource(R.string.library_episode_numbers,
        if (episodes.zipWithNext().all { (a, b) -> b == a + 1 }) "${episodes.first()}–${episodes.last()}"
        else episodes.joinToString(", "))
}
