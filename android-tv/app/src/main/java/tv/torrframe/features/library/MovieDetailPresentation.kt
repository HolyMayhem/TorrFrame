package tv.torrframe.features.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import tv.torrframe.R
import tv.torrframe.core.models.LibraryItem
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.*
import java.util.Locale

/** Presentation only: file loading, playback and dialog state belong to MovieDetailScreen. */
@Composable internal fun MovieDetailHeader(item: LibraryItem, minHeight: Dp, compactSeries: Boolean,
    backFocus: FocusRequester, watchFocus: FocusRequester, back: () -> Unit,
    actions: @Composable (overviewAction: @Composable () -> Unit) -> Unit) {
    val overview = item.metadata?.overview.orEmpty().ifBlank { item.sourceTitle }
    var overviewOverflow by remember(overview) { mutableStateOf(false) }
    var showOverview by rememberSaveable(item.hash) { mutableStateOf(false) }
    var restoreOverview by remember { mutableStateOf(false) }
    val overviewFocus = remember { FocusRequester() }
    val backdrop = item.metadata?.backdrop.orEmpty()
    var failed by remember(item.hash, backdrop) { mutableStateOf(false) }
    var loaded by remember(item.hash, backdrop) { mutableStateOf(false) }
    val cinematic = backdrop.isNotBlank() && !failed
    val background = Background
    val backInset = if (compactSeries) 12.dp else 16.dp
    val overviewAction: @Composable () -> Unit = {
        if (compactSeries && overviewOverflow) TvAction(stringResource(R.string.library_episode_details),
            modifier = Modifier.focusRequester(overviewFocus).focusProperties { up = backFocus }
                .testTag("movie:overview:details"),
            singleLine = true, translate = false, icon = R.drawable.ic_file_info) { showOverview = true }
    }
    Column {
    BoxWithConstraints(Modifier.fillMaxWidth().clip(TorrFrameShapes.card).background(background)
        .testTag("movie:hero")) {
        if (cinematic) {
            AsyncImage(backdrop, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().testTag(if (loaded) "movie:backdrop:loaded" else "movie:backdrop:loading"),
                onSuccess = { loaded = true }, onError = { failed = true })
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to background, .28f to background.copy(alpha = .97f),
                .62f to background.copy(alpha = .65f), 1f to background.copy(alpha = .08f))))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to background.copy(alpha = .1f), .5f to background.copy(alpha = .2f), 1f to background)))
        }
        // Keep Back, the information column and its actions in the same composition
        // when an image fails, so a remote focus target is never replaced.
        val compact = LocalTvLayout.current.compact
        val compactPosterWidth = (maxWidth * .27f).coerceAtMost(104.dp)
        val titleSize = (maxWidth.value * .042f).coerceIn(if (compact) 22f else 30f, 44f).sp
        Row(Modifier.fillMaxWidth().heightIn(min = if (cinematic) minHeight else 0.dp)
            .padding(start = if (compactSeries) backInset else if (compact) 4.dp else 20.dp,
                end = if (compactSeries) backInset else if (compact) 4.dp else 20.dp,
                top = if (compactSeries) TvDimensions.actionHeight + backInset + 8.dp else 76.dp,
                bottom = if (compactSeries) 12.dp else 20.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact || compactSeries) 12.dp else 24.dp),
            verticalAlignment = if (compact) Alignment.Top else Alignment.Bottom) {
            if (!cinematic) MovieCover(item, Modifier.width(if (compact) compactPosterWidth else if (compactSeries) 104.dp else if (LocalTvLayout.current.short) 140.dp else 166.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compactSeries) 8.dp else 16.dp)) {
                Column(Modifier.fillMaxWidth(if (cinematic && !compact) .72f else 1f),
                    verticalArrangement = Arrangement.spacedBy(if (compactSeries) 4.dp else 10.dp)) {
                    if (!compactSeries) TvText(stringResource(R.string.library_in_library), color = Muted,
                        style = MaterialTheme.typography.labelLarge, translate = false)
                    TvText(item.title, style = MaterialTheme.typography.displaySmall.copy(fontSize = titleSize,
                        lineHeight = titleSize * 1.12f), modifier = Modifier.testTag("movie:title"), translate = false)
                    item.metadata?.originalTitle?.takeIf { it.isNotBlank() && it != item.title }?.let {
                        TvText(it, color = Muted, translate = false)
                    }
                    val facts = listOfNotNull(item.metadata?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(Locale.US, it) },
                        item.metadata?.year?.toString(), item.metadata?.runtime?.takeIf { it > 0 }?.let { "$it ${localize("min")}" })
                    if (facts.isNotEmpty()) TvText(facts.joinToString("  ·  "), color = Muted,
                        modifier = Modifier.testTag("movie:facts"), translate = false)
                    item.metadata?.genres?.takeIf { it.isNotBlank() }?.let {
                        TvText(it, color = Muted, modifier = Modifier.testTag("movie:genres"), translate = false)
                    }
                    Text(overview, modifier = Modifier.testTag("movie:overview"),
                        maxLines = if (compactSeries) 3 else Int.MAX_VALUE,
                        overflow = if (compactSeries) TextOverflow.Ellipsis else TextOverflow.Clip,
                        onTextLayout = { if (compactSeries) overviewOverflow = it.hasVisualOverflow })
                }
                if (!compact) actions(overviewAction)
            }
        }
        TvBackAction(Modifier.align(Alignment.TopStart).padding(backInset).focusRequester(backFocus)
            .focusProperties { down = watchFocus }.testTag("movie:back"), action = back)
    }
    if (LocalTvLayout.current.compact) Box(Modifier.padding(horizontal = backInset, vertical = 4.dp)) {
        actions(overviewAction)
    }
    }
    if (showOverview) SeriesInfoDialog("movie:series-details", close = {
        showOverview = false
        restoreOverview = true
    }) {
        TvText(stringResource(R.string.library_series_details), style = MaterialTheme.typography.labelLarge,
            color = AccentText, translate = false)
        TvText(item.title, style = MaterialTheme.typography.headlineSmall, translate = false)
        TvText(overview, translate = false)
    }
    LaunchedEffect(restoreOverview) {
        if (restoreOverview) {
            withFrameNanos { }
            if (overviewOverflow) overviewFocus.requestFocus()
            restoreOverview = false
        }
    }
}

@Composable internal fun MovieCover(item: LibraryItem, modifier: Modifier = Modifier) {
    var failed by remember(item.metadata?.poster) { mutableStateOf(false) }
    var loaded by remember(item.metadata?.poster) { mutableStateOf(false) }
    Box(modifier.aspectRatio(2f / 3f).clip(TorrFrameShapes.card).background(SurfaceSecondary)
        .testTag("movie:poster"), contentAlignment = Alignment.Center) {
        if (!failed && item.metadata?.poster?.isNotBlank() == true) AsyncImage(item.metadata.poster,
            contentDescription = item.title, modifier = Modifier.fillMaxSize().testTag(if (loaded) "movie:poster:loaded" else "movie:poster:loading"),
            contentScale = ContentScale.Crop, onSuccess = { loaded = true }, onError = { failed = true })
        else TvText(item.title.take(1).uppercase(), style = MaterialTheme.typography.displaySmall, color = Muted, translate = false)
    }
}

@Composable internal fun MovieFileAction(file: TorrentFile, number: Int, modifier: Modifier = Modifier,
    enabled: Boolean = true, episode: String? = null, showFileDetails: Boolean = false, action: () -> Unit) {
    val shape = TorrFrameShapes.field
    val motion = rememberTvButtonMotion(enabled, shape = shape)
    Button(onClick = { motion.activate(); action() }, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).then(motion.modifier).then(motion.pointerClick(enabled, action = action)),
        interactionSource = motion.interactions, colors = motion.colors, border = motion.border,
        shape = ButtonDefaults.shape(shape), contentPadding = PaddingValues(0.dp),
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f)) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                TvText(number.toString().padStart(2, '0'), Modifier.width(24.dp),
                    style = MaterialTheme.typography.labelLarge, translate = false)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (episode != null) TvText(episode, style = MaterialTheme.typography.titleMedium, translate = false)
                    TvText(file.path.substringAfterLast('/').substringAfterLast('\\'), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, translate = false)
                    TvText(when (file.source) {
                        "Jackett" -> "via Jackett"
                        "TorrentSearch" -> "via TorrentSearch"
                        "Manual" -> stringResource(R.string.library_source_manual)
                        else -> stringResource(R.string.library_source_unknown)
                    }, color = LocalContentColor.current.copy(alpha = .6f),
                        style = MaterialTheme.typography.bodySmall, translate = false)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvText(file.path.substringAfterLast('.', "").uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelLarge, translate = false)
                    if (showFileDetails && file.size > 0) TvText(
                        android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, file.size),
                        style = MaterialTheme.typography.labelSmall, translate = false)
                }
                Image(painterResource(R.drawable.ic_play), contentDescription = null,
                    colorFilter = ColorFilter.tint(LocalContentColor.current), modifier = Modifier.size(18.dp).then(motion.contentModifier))
            }
            if (showFileDetails && file.position > 0) TvText(
                if (file.watchedFraction == 1f) stringResource(R.string.library_episode_watched)
                else stringResource(R.string.library_episode_in_progress),
                Modifier.padding(start = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelSmall, translate = false)
            if (file.duration > 0) Box(Modifier.fillMaxWidth().height(3.dp).background(Muted.copy(alpha = .2f))
                .testTag("movie:file-progress:${file.hash}:${file.id}")) {
                Box(Modifier.fillMaxWidth(file.watchedFraction).height(3.dp).background(Accent))
            }
        }
    }
}
