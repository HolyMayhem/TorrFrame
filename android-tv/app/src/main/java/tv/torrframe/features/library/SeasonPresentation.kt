package tv.torrframe.features.library

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import coil3.compose.AsyncImage
import tv.torrframe.R
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.features.catalog.domain.CatalogEpisode
import tv.torrframe.features.player.playbackTime
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.*

internal val SeasonGroup.key: String get() = number?.toString() ?: "unknown"
internal val TorrentFile.episodeKey: String get() = "video:$hash:$id"

@Composable internal fun seasonTitle(number: Int?): String = when (number) {
    null -> stringResource(R.string.library_unknown_season)
    0 -> stringResource(R.string.library_specials)
    else -> stringResource(R.string.library_season_number, number)
}

@Composable internal fun SeasonCard(group: SeasonGroup, selected: Boolean, artwork: List<String>,
    modifier: Modifier = Modifier, enabled: Boolean, open: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val color = if (selected) Accent.copy(alpha = .14f).compositeOn(Surface) else Surface
    val motion = rememberTvButtonMotion(enabled, shape = shape, container = color,
        outline = if (selected) Accent.copy(alpha = .8f) else Outline,
        focusedContainer = SurfaceSecondary, focusedContent = TextPrimary, focusedOutline = Accent)
    motion.LabeledButton(onClick = { motion.activate(); open() }, enabled = enabled,
        modifier = modifier.heightIn(min = 132.dp).testTag("movie:season:${group.key}")
            .semantics { this.selected = selected }
            .then(motion.modifier).then(motion.pointerClick(enabled, action = open)),
        shape = shape, padding = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxWidth().height(132.dp).clip(shape)) {
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.56f)) {
                EpisodeArtwork(artwork, R.drawable.ic_seasons, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(color, color.copy(alpha = .1f)))))
            }
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TvText(seasonTitle(group.number), Modifier.weight(1f), color = TextPrimary,
                        style = MaterialTheme.typography.titleMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, translate = false)
                    Box(Modifier.size(25.dp).clip(RoundedCornerShape(8.dp)).background(SurfaceSecondary),
                        contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.ic_play), null, Modifier.size(13.dp),
                            colorFilter = ColorFilter.tint(AccentText))
                    }
                }
                val count = if (group.episodeCount > 0) pluralStringResource(R.plurals.library_episode_count, group.episodeCount, group.episodeCount)
                    else pluralStringResource(R.plurals.library_video_count, group.entries.size, group.entries.size)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvText(count, color = TextPrimary, style = MaterialTheme.typography.labelLarge, translate = false)
                    if (group.episodeCount > 0) {
                        TvText(stringResource(R.string.library_season_watched_count, group.watchedCount),
                            style = MaterialTheme.typography.labelSmall, color = TextPrimary, translate = false)
                        EpisodeProgress(group.progress)
                    }
                }
            }
        }
    }
}

@Composable internal fun EpisodeCard(entry: SeasonFile, details: CatalogEpisode?, modifier: Modifier = Modifier,
    enabled: Boolean, play: () -> Unit, showInfo: () -> Unit) {
    val file = entry.file
    val shape = RoundedCornerShape(12.dp)
    val motion = rememberTvButtonMotion(enabled, shape = shape, outline = Outline,
        focusedContainer = SurfaceSecondary, focusedContent = TextPrimary, focusedOutline = Accent)
    val name = file.path.substringAfterLast('/').substringAfterLast('\\')
    val episodeLabel = episodeTitle(entry.label.episodes)
    val title = details?.title?.takeIf(String::isNotBlank) ?: episodeLabel ?: name
    val secondary = if (details?.title.isNullOrBlank() && title != name) name else null
    val code = remember(entry.label) {
        entry.label.season?.takeIf { entry.label.episodes.isNotEmpty() }?.let { season ->
            "S" + season.toString().padStart(2, '0') + entry.label.episodes.joinToString("") { "E" + it.toString().padStart(2, '0') }
        }
    }
    val duration = if (file.duration > 0) playbackTime(file.duration)
        else details?.runtime?.let { playbackTime(it * 60_000L) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        motion.LabeledButton(onClick = { motion.activate(); play() }, enabled = enabled,
            modifier = modifier.weight(1f).then(motion.modifier).then(motion.pointerClick(enabled, action = play)),
            shape = shape, padding = PaddingValues(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(if (LocalTvLayout.current.compact) 82.dp else 128.dp).aspectRatio(16f / 9)
                    .clip(RoundedCornerShape(7.dp))) {
                    EpisodeArtwork(listOfNotNull(details?.still), R.drawable.ic_play, Modifier.fillMaxSize())
                    if (!details?.still.isNullOrBlank()) {
                        Box(Modifier.align(Alignment.BottomStart).padding(4.dp).size(22.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = .64f)), contentAlignment = Alignment.Center) {
                            Image(painterResource(R.drawable.ic_play), null, Modifier.size(12.dp), colorFilter = ColorFilter.tint(Color.White))
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val facts = listOfNotNull(code, duration).joinToString(" · ")
                    if (facts.isNotBlank()) TvText(facts, style = MaterialTheme.typography.labelSmall,
                        color = AccentText, translate = false)
                    TvText(title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, translate = false)
                    val summary = details?.overview?.takeIf(String::isNotBlank) ?: secondary
                    if (summary != null) TvText(summary, style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = .75f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, translate = false)
                    if (file.position > 0) {
                        TvText(stringResource(if (file.watchedFraction == 1f) R.string.library_episode_watched
                            else R.string.library_episode_in_progress), style = MaterialTheme.typography.labelSmall, translate = false)
                        if (file.watchedFraction in 0f..<1f && file.duration > 0) EpisodeProgress(file.watchedFraction)
                    }
                }
            }
        }
        TvIconAction(R.drawable.ic_file_info, stringResource(R.string.library_file_details),
            Modifier.testTag("movie:file-info:${file.id}"), action = showInfo)
    }
}

@Composable internal fun EpisodeFileDetails(file: TorrentFile, close: () -> Unit) {
    val size = Formatter.formatShortFileSize(LocalContext.current, file.size)
    val source = when (file.source) {
        "Jackett" -> "Jackett"
        "TorrentSearch" -> "TorrentSearch"
        "Manual" -> stringResource(R.string.library_source_manual)
        else -> stringResource(R.string.library_source_unknown)
    }
    Confirm(stringResource(R.string.library_file_details), "${file.path}\n$size · $source",
        close, confirmLabel = stringResource(R.string.library_close_details), confirm = close)
}

@Composable private fun EpisodeArtwork(images: List<String>, icon: Int, modifier: Modifier) {
    val urls = images.filter(String::isNotBlank).distinct()
    var index by remember(urls) { mutableIntStateOf(0) }
    Box(modifier.background(SurfaceSecondary), contentAlignment = Alignment.Center) {
        Image(painterResource(icon), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Muted))
        urls.getOrNull(index)?.let { url ->
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onError = { if (index < urls.size) index++ })
        }
    }
}

@Composable private fun EpisodeProgress(value: Float) {
    Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp)).background(Outline)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f) }) {
        Box(Modifier.fillMaxWidth(value).height(3.dp).background(Accent))
    }
}

@Composable private fun episodeTitle(episodes: List<Int>): String? = when (episodes.size) {
    0 -> null
    1 -> stringResource(R.string.library_episode_number, episodes.single())
    else -> stringResource(R.string.library_episode_numbers,
        if (episodes.zipWithNext().all { (a, b) -> b == a + 1 }) "${episodes.first()}–${episodes.last()}"
        else episodes.joinToString(", "))
}

private fun Color.compositeOn(background: Color) = androidx.compose.ui.graphics.lerp(background, copy(alpha = 1f), alpha)
