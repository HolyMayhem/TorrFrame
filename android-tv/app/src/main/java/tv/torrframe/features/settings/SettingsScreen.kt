package tv.torrframe.features.settings

import tv.torrframe.ui.sound.UiBackHandler as BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density
import tv.torrframe.ui.sound.UiDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import tv.torrframe.R
import tv.torrframe.core.server.ConnectionState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import tv.torrframe.ui.components.TvText as Text
import tv.torrframe.core.server.ServerState
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.*
import tv.torrframe.BuildConfig
import tv.torrframe.core.storage.ExternalSearchSource
import tv.torrframe.core.storage.searchSource
import tv.torrframe.core.storage.UiAccent

enum class SettingsCategory(val title: Int, val parent: SettingsCategory? = null, val source: ExternalSearchSource? = null) {
    PhoneRemote(R.string.phone_title), TorrServer(R.string.settings_torrserver), Search(R.string.settings_search),
    Catalog(R.string.catalog_network_title), Metadata(R.string.settings_metadata), Playback(R.string.settings_playback),
    Updates(R.string.settings_updates), App(R.string.settings_app), About(R.string.settings_about), Developer(R.string.settings_developer),
    SearchGeneral(R.string.settings_search_general, Search), TorrentSearch(R.string.settings_search_builtin, Search),
    Jackett(R.string.settings_jackett_name, Search, ExternalSearchSource.Jackett),
    Prowlarr(R.string.settings_prowlarr_name, Search, ExternalSearchSource.Prowlarr),
    JacRed(R.string.settings_jacred_name, Search, ExternalSearchSource.JacRed),
    TorrServerSearch(R.string.settings_torrserver_search_name, Search, ExternalSearchSource.TorrServer),
    Torznab(R.string.settings_torznab_name, Search, ExternalSearchSource.Torznab)
}

@Composable fun SettingsScreen(state: SettingsUi, server: ServerState, vm: SettingsViewModel,
    torrState: TorrServerSettingsUi, connection: ConnectionState, torrVm: TorrServerSettingsViewModel,
    initialCategory: SettingsCategory? = null, dismiss: () -> Unit,
    onSetup: () -> Unit = vm::restartSetup, exiting: Boolean = false, onExit: () -> Unit,
    phoneRemote: @Composable () -> Unit = {}, localNetworkPermission: (() -> Unit)? = null,
    backdrop: (Float, Float) -> Unit = { _, _ -> }, updates: @Composable () -> Unit) {
    val policy by vm.performance.collectAsState()
    val sourceStatuses by vm.sourceConnection.collectAsState()
    val developerEnabled by vm.developer.accessible.collectAsState()
    val credentialRecovery by vm.credentialRecovery.collectAsState()
    val categories = remember(developerEnabled) { SettingsCategory.entries.filter { it.parent == null && (it != SettingsCategory.Developer || developerEnabled) } }
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var confirmExit by rememberSaveable { mutableStateOf(false) }
    var engineOpen by rememberSaveable { mutableStateOf(false) }
    var licenses by remember { mutableStateOf(false) }
    val categoriesState = rememberLazyListState()
    val categoryFocus = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    var returnCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    val backFocus = remember { FocusRequester() }
    val engineFocus = remember { FocusRequester() }
    var restoreEngineFocus by remember { mutableStateOf(false) }
    var focusedPage by remember { mutableStateOf<String?>(null) }
    var panelHasFocus by remember { mutableStateOf(false) }
    val motionDuration = if (LocalAnimationsEnabled.current) motionDuration(240) else 0
    val inputMode = LocalInputModeManager.current
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val layout = LocalTvLayout.current
    fun close() { visible.targetState = false }
    fun back() {
        if (engineOpen) { engineOpen = false; restoreEngineFocus = true }
        else if (category != null) { returnCategory = category; category = category?.parent }
        else close()
    }
    LaunchedEffect(visible.currentState, visible.isIdle) {
        if (visible.isIdle && !visible.currentState && !visible.targetState) dismiss()
    }
    val contentDensity = LocalDensity.current
    val platformDensity = Density(LocalContext.current.resources.displayMetrics.density, LocalConfiguration.current.fontScale)
    // Keep the native dialog stable while the user's UI scale changes inside it.
    CompositionLocalProvider(LocalDensity provides platformDensity) {
        Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            CompositionLocalProvider(LocalDensity provides contentDensity) {
                val window = (LocalView.current.parent as DialogWindowProvider).window
                SideEffect { window.setDimAmount(0f) }
                BackHandler(onBack = ::back)
                BoxWithConstraints(Modifier.fillMaxSize().testTag("settings:overlay")) {
                    val horizontalEdge = if (layout.compact) TorrFrameSpacing.medium else TorrFrameSpacing.section
                    val slideEdge = with(LocalDensity.current) { horizontalEdge.roundToPx() }
                    val verticalEdge = if (layout.short) TorrFrameSpacing.medium else TorrFrameSpacing.section
                    val drawerHeight = (maxHeight - verticalEdge * 2).coerceAtLeast(0.dp)
                    val targetWidth = when {
                        layout.television && category == null -> (maxWidth * .19f).coerceIn(232.dp, 320.dp)
                        layout.television -> (maxWidth * .46f).coerceIn(400.dp, 660.dp)
                        layout.compact -> maxWidth
                        category == null -> (maxWidth * .30f).coerceIn(300.dp, 400.dp)
                        else -> (maxWidth * .34f).coerceIn(360.dp, 480.dp)
                    }.coerceAtMost((maxWidth - horizontalEdge * 2).coerceAtLeast(0.dp))
                    val drawerWidth by animateDpAsState(targetWidth, tween(motionDuration), label = "settingsWidth")
                    val reveal by animateFloatAsState(if (visible.targetState) 1f else 0f, tween(motionDuration), label = "settingsReveal")
                    SideEffect {
                        backdrop(1f - (drawerWidth + horizontalEdge) / maxWidth.coerceAtLeast(1.dp), reveal)
                    }
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(
                        Color.Black.copy(alpha = .14f * reveal), Color.Black.copy(alpha = .42f * reveal))))
                        .pointerInput(Unit) { detectTapGestures { close() } })
                    AnimatedVisibility(visibleState = visible, modifier = Modifier.align(Alignment.TopEnd)
                        .padding(horizontal = horizontalEdge, vertical = verticalEdge),
                        enter = slideInHorizontally(tween(motionDuration)) { it + slideEdge },
                        exit = slideOutHorizontally(tween(motionDuration)) { it + slideEdge }) {
                        val shape = TorrFrameShapes.panel
                        val pageEntrance = contentEntrance(category to engineOpen)
                        Column(Modifier.heightIn(max = drawerHeight).width(drawerWidth).testTag("settings:drawer")
                            .onFocusChanged { panelHasFocus = it.hasFocus }.focusGroup()
                            .shadow(8.dp, shape, clip = false).clip(shape).background(Surface)
                            .padding(TorrFrameSpacing.medium),
                            verticalArrangement = Arrangement.spacedBy(TorrFrameSpacing.medium)) {
                            if (engineOpen) {
                                EngineSettingsScreen(torrState, torrVm, modifier = pageEntrance) { engineOpen = false; restoreEngineFocus = true }
                            } else {
                                val showBack = category != null || !layout.television
                                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp)) {
                                    if (showBack) TvBackAction(
                                        modifier = Modifier.align(Alignment.CenterStart).focusRequester(backFocus)
                                            .testTag("settings:back"), action = ::back)
                                    Text(stringResource(category?.title ?: R.string.settings_title),
                                        modifier = Modifier.align(Alignment.Center).padding(horizontal = if (showBack) 48.dp else 8.dp),
                                        style = MaterialTheme.typography.titleLarge.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
                                }
                                if (category == null) {
                                    LazyColumn(Modifier.weight(1f, fill = false).then(pageEntrance).testTag("settings:categories"), state = categoriesState,
                                        verticalArrangement = Arrangement.spacedBy(TorrFrameSpacing.segmentGap),
                                        contentPadding = PaddingValues(TorrFrameSpacing.xs)) {
                                        itemsIndexed(categories, key = { _, value -> value.name }) { index, value ->
                                            SettingsLink(stringResource(value.title), status = null, modifier = Modifier
                                                .focusRequester(categoryFocus.getValue(value)).testTag("settings:category:${value.name}"),
                                                shape = settingsRowShape(index, categories.size)) {
                                                category = value
                                            }
                                        }
                                        item("exit") {
                                            Spacer(Modifier.height(TorrFrameSpacing.small))
                                            TvAction(stringResource(if (exiting) R.string.exit_app_working else R.string.exit_app),
                                                enabled = !exiting, destructive = true, modifier = Modifier.fillMaxWidth()
                                                    .testTag("settings:exit")) { confirmExit = true }
                                        }
                                    }
                                } else key(category) {
                                    val s = state.draft
                                    val page = category!!
                                    val children = SettingsCategory.entries.filter { it.parent == page }
                                    val pageState = rememberLazyListState()
                                    LazyColumn(Modifier.weight(1f, fill = false).then(pageEntrance).testTag("settings:detail:${page.name}"), state = pageState,
                                        verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(4.dp)) {
                                        item("message") { Message(state.message) }
                                        if (localNetworkPermission != null && page in setOf(
                                                SettingsCategory.PhoneRemote, SettingsCategory.TorrServer)) {
                                            item("permission:local-network") {
                                                TvAction(stringResource(R.string.settings_local_network_access),
                                                    action = localNetworkPermission)
                                            }
                                        }
                                        when (page) {
                                            SettingsCategory.PhoneRemote -> item { SettingsGroup(content = phoneRemote) }
                                            SettingsCategory.TorrServer -> item {
                                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                    ServerOperationStatus(torrState)
                                                    TorrServerConnectionPanel(torrState, connection, server, torrVm, engineFocus) { engineOpen = true }
                                                }
                                            }
                                            SettingsCategory.Search -> {
                                                item("search-settings") {
                                                    Text(stringResource(R.string.search_sources_title), color = Muted)
                                                }
                                                children.forEachIndexed { index, child ->
                                                    item(child.name) {
                                                        val status = when {
                                                            child == SettingsCategory.TorrentSearch -> {
                                                                val providers = vm.torrentProviders
                                                                val active = providers.count { (id, _) -> s.torrentSearch.enabledProviders?.contains(id) != false }
                                                                stringResource(R.string.search_builtin_status, active, providers.size)
                                                            }
                                                            child.source != null -> {
                                                                val source = child.source
                                                                val config = s.searchSource(source)
                                                                val configured = config.configuredFor(source, s.torrServerUrl)
                                                                listOfNotNull(
                                                                    stringResource(if (config.enabled) R.string.search_source_on else R.string.search_source_off),
                                                                    stringResource(if (configured) R.string.search_source_configured else R.string.search_source_not_configured),
                                                                    sourceStatuses[source]?.let { stringResource(it) },
                                                                ).joinToString(" · ")
                                                            }
                                                            else -> null
                                                        }
                                                        SettingsLink(stringResource(child.title), status, Modifier
                                                            .focusRequester(categoryFocus.getValue(child)).testTag("settings:category:${child.name}"),
                                                            shape = settingsRowShape(index, children.size)) {
                                                            returnCategory = null
                                                            category = child
                                                        }
                                                    }
                                                }
                                            }
                                            SettingsCategory.SearchGeneral -> torrentSearchSettingsItems(s.torrentSearch, vm::torrentSearch)
                                            SettingsCategory.TorrentSearch -> builtInSearchSettingsItems(s.torrentSearch, vm.torrentProviders, vm::torrentSearch)
                                            SettingsCategory.Jackett, SettingsCategory.Prowlarr, SettingsCategory.JacRed,
                                            SettingsCategory.TorrServerSearch, SettingsCategory.Torznab -> item {
                                                if (page == SettingsCategory.Jackett && "jackettKey" in credentialRecovery)
                                                    Message(stringResource(R.string.settings_jackett_key_recover))
                                                val source = checkNotNull(page.source)
                                                ExternalSearchSettings(s, vm, source, sourceStatuses[source])
                                            }
                                            SettingsCategory.Catalog -> {
                                                if ("cubToken" in credentialRecovery) item {
                                                    Message(stringResource(R.string.settings_cub_token_recover))
                                                }
                                                item { CatalogNetworkSettingsPanel(s.catalogNetwork, vm::catalogNetwork) }
                                            }
                                            SettingsCategory.Metadata -> item {
                                                SettingsGroup {
                                                    MetadataPriorityControls(s.metadataOrder, vm::reorderProvider)
                                                    TvToggle(stringResource(R.string.settings_anilist), s.aniListEnabled, Modifier.testTag("metadata:anilist")) { value -> vm.edit { it.copy(aniListEnabled = value) } }
                                                    Text(stringResource(R.string.settings_anilist_hint), color = Muted)
                                                    Text(stringResource(R.string.settings_metadata_language), color = Muted)
                                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                        ChoiceRow(listOf("en-US", "ru-RU"), s.language) { value -> vm.edit { it.copy(language = value) } }
                                                        TvAction(stringResource(R.string.settings_clear_metadata), action = vm::clearCache)
                                                    }
                                                }
                                            }
                                            SettingsCategory.Playback -> item {
                                                SettingsGroup {
                                                    PlaybackSettings(s, vm)
                                                    TvToggle(stringResource(R.string.settings_resume), s.resume) { value -> vm.edit { it.copy(resume = value) } }
                                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                        EditField(stringResource(R.string.settings_audio), s.audioLanguage, modifier = Modifier.fillMaxWidth(), russian = true) { value -> vm.edit { it.copy(audioLanguage = value.trim()) } }
                                                        EditField(stringResource(R.string.settings_subtitles), s.subtitleLanguage, modifier = Modifier.fillMaxWidth(), russian = true) { value -> vm.edit { it.copy(subtitleLanguage = value.trim()) } }
                                                    }
                                                }
                                            }
                                            SettingsCategory.Updates -> item { SettingsGroup(stringResource(page.title), content = updates) }
                                            SettingsCategory.App -> {
                                                item("appearance") { SettingsGroup(stringResource(R.string.settings_appearance)) {
                                                    TvToggle(stringResource(R.string.ui_sounds), s.uiSoundsEnabled, Modifier.testTag("appearance:sounds"), vm::sounds)
                                                    TvToggle(stringResource(R.string.ui_animations), s.animationsEnabled, Modifier.testTag("appearance:animations"), vm::animations)
                                                    UiScaleControls(s.uiScalePercent, vm::scale, vm::resetScale)
                                                    Text(stringResource(R.string.ui_language_title), color = Muted)
                                                    ChoiceRow(listOf("en", "ru"), s.uiLanguage, vm::language)
                                                    Text(stringResource(R.string.ui_theme_title), color = Muted)
                                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        TvAction(stringResource(R.string.ui_theme_dark), selected = s.uiTheme == "dark", modifier = Modifier.testTag("appearance:dark")) { vm.theme("dark") }
                                                        TvAction(stringResource(R.string.ui_theme_light), selected = s.uiTheme == "light", modifier = Modifier.testTag("appearance:light")) { vm.theme("light") }
                                                    }
                                                    TvToggle(stringResource(R.string.ui_navigation_hints), s.showNavigationHints, Modifier.testTag("appearance:hints"), vm::hints)
                                                    Text(stringResource(R.string.ui_accent_title), color = Muted)
                                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        UiAccent.colors.keys.forEach { key ->
                                                            val label = stringResource(when (key) {
                                                                "white" -> R.string.ui_accent_white
                                                                "orange" -> R.string.ui_accent_orange
                                                                "pink" -> R.string.ui_accent_pink
                                                                "blue" -> R.string.ui_accent_blue
                                                                else -> R.string.ui_accent_green
                                                            })
                                                            TvAction(label, selected = s.uiAccent == key, modifier = Modifier.testTag("appearance:accent:$key")) { vm.accent(key) }
                                                        }
                                                    }
                                                } }
                                                performanceItems(s, policy, vm::edit)
                                            }
                                            SettingsCategory.Developer -> item {
                                                if(developerEnabled)SettingsGroup(stringResource(R.string.settings_developer)) {
                                                    tv.torrframe.features.developer.DeveloperSettings(vm.developer, onSetup)
                                                }
                                            }
                                            SettingsCategory.About -> {
                                                item {
                                                    SettingsGroup {
                                                        Text(stringResource(R.string.settings_about_text, BuildConfig.VERSION_NAME), color = Muted)
                                                        Text(stringResource(R.string.settings_build_date, BuildConfig.BUILD_DATE), color = Muted,
                                                            modifier = Modifier.testTag("about:build-date"))
                                                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.tmdb_logo),
                                                            contentDescription = "TMDB", modifier = Modifier.width(164.dp).height(24.dp))
                                                        Text("This product uses the TMDB API but is not endorsed or certified by TMDB.", color = Muted, translate = false)
                                                        TvAction(stringResource(R.string.setup_reopen), modifier = Modifier.testTag("settings:setup"), action = onSetup)
                                                        TvAction(stringResource(R.string.settings_licenses)) { licenses = true }
                                                        AboutLinks()
                                                    }
                                                }
                                                item("telemetry") { TelemetrySettings(vm.telemetry) }
                                            }
                                        }
                                    }
                                    LaunchedEffect(returnCategory, page) {
                                        val target = returnCategory?.takeIf { it.parent == page } ?: return@LaunchedEffect
                                        val lazyIndex = children.indexOf(target) + if (page == SettingsCategory.Search) 2 else 1
                                        pageState.scrollToItem(lazyIndex)
                                        withFrameNanos { }
                                        categoryFocus.getValue(target).requestFocus()
                                        returnCategory = null
                                    }
                                }
                            }
                        }
                    }
                }
                val windowFocused = LocalWindowInfo.current.isWindowFocused
                LaunchedEffect(category, engineOpen, windowFocused) {
                    if (engineOpen) focusedPage = "engine"
                    if (!engineOpen && windowFocused) {
                        withFrameNanos { }
                        val page = category?.name ?: "categories"
                        if (focusedPage == page && panelHasFocus && !restoreEngineFocus) return@LaunchedEffect
                        focusedPage = page
                        if (layout.television) inputMode.requestInputMode(InputMode.Keyboard)
                        val targetFocus = if (restoreEngineFocus) engineFocus else if (category == null)
                            categoryFocus.getValue(returnCategory ?: SettingsCategory.PhoneRemote) else backFocus
                        if (restoreEngineFocus) {
                            engineFocus.requestFocus(); restoreEngineFocus = false
                        } else if (category == null) {
                            val target = returnCategory ?: SettingsCategory.PhoneRemote
                            if (layout.television) categoriesState.scrollToItem(categories.indexOf(target).coerceAtLeast(0))
                            withFrameNanos { }
                            categoryFocus.getValue(target).requestFocus()
                            returnCategory = null
                        } else if (returnCategory?.parent != category) backFocus.requestFocus()
                        kotlinx.coroutines.delay(260)
                        if (!panelHasFocus) {
                            if (layout.television) inputMode.requestInputMode(InputMode.Keyboard)
                            targetFocus.requestFocus()
                        }
                    }
                }
                if (licenses) LicensesDialog { licenses = false }
            }
        }
    }
    if (confirmExit) Confirm(stringResource(R.string.exit_app_title), stringResource(R.string.exit_app_description),
        dismiss = { confirmExit = false }, confirmLabel = stringResource(R.string.exit_app), destructive = true) {
        confirmExit = false
        onExit()
    }
}

@Composable internal fun SettingsGroup(title: String? = null, trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().focusGroup().background(SurfaceContainer, TorrFrameShapes.panel)
        .padding(LocalTvLayout.current.panelPadding), verticalArrangement = Arrangement.spacedBy(TorrFrameSpacing.medium)) {
        if (title != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TorrFrameSpacing.medium)) {
                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                trailing?.invoke()
            }
            Spacer(Modifier.fillMaxWidth().height(TorrFrameSpacing.outline).background(OutlineVariant))
        }
        content()
    }
}
