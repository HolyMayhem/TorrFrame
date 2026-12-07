package tv.torrframe.features.settings

import tv.torrframe.core.localization.uiString
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import tv.torrframe.AppGraph
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.UiScale

data class SettingsUi(val draft: Settings = Settings(), val message: String = "", val busy: Boolean = false, val connection: Int = tv.torrframe.R.string.settings_disconnected)
class SettingsViewModel(private val graph: AppGraph): ViewModel() {
    internal val performance get() = graph.performance.state
    val credentialRecovery = graph.settings.credentialRecovery
    private val mutable = MutableStateFlow(SettingsUi())
    val state = mutable.asStateFlow()
    private var baseline = Settings()
    init { viewModelScope.launch {
        try {
        graph.ready.await()
        baseline = graph.settings.state.value
        mutable.update { it.copy(draft = baseline) }
        graph.settings.state.collect { s ->
            mutable.update { it.copy(draft = tv.torrframe.core.storage.SettingsMerge.rebase(it.draft, baseline, s),
                message = if(s.uiLanguage != baseline.uiLanguage) "" else it.message) }
            baseline = s
        }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            mutable.update { it.copy(message = graph.app.uiString(tv.torrframe.R.string.settings_load_failed)) }
        }
    } }
    fun edit(block: (Settings) -> Settings) {
        if (block(state.value.draft) == state.value.draft) return
        mutable.update {
            val s = block(it.draft)
            it.copy(draft = s, message = "", connection = if (s.jackettEnabled != it.draft.jackettEnabled || s.jackettUrl != it.draft.jackettUrl || s.jackettKey != it.draft.jackettKey)
                tv.torrframe.R.string.settings_disconnected else it.connection)
        }
        // Preserve writes when the Activity closes; the store serializes field updates.
        graph.scope.launch {
            try {
                graph.ready.await()
                graph.settings.update { current ->
                    val next = block(current)
                    if (next.jackettEnabled && next.jackettUrl != current.jackettUrl && next.jackettUrl.isNotBlank() && next.jackettKey.isNotBlank()) graph.jackett.endpoint(next, "caps")
                    next
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mutable.update { it.copy(message = graph.app.uiString(tv.torrframe.R.string.settings_operation_failed)) }
            }
        }
    }
    val telemetry get() = graph.telemetry
    fun restartSetup() = graph.setup.restart()
    val developer get() = graph.developer
    val externalPlayers get() = graph.externalPlayers
    private val sourceStatuses = kotlinx.coroutines.flow.MutableStateFlow<Map<tv.torrframe.core.storage.ExternalSearchSource, Int>>(emptyMap())
    internal val sourceConnection = sourceStatuses.asStateFlow()
    internal fun testSource(source: tv.torrframe.core.storage.ExternalSearchSource) {
        if (sourceStatuses.value[source] == tv.torrframe.R.string.server_busy) return
        sourceStatuses.update { it + (source to tv.torrframe.R.string.server_busy) }
        viewModelScope.launch {
            val result = try {
                graph.externalSources.first { it.source == source }.test()
                tv.torrframe.R.string.search_source_ready
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if ((e as? tv.torrserve.torrentsearch.provider.SearchFailure)?.phase == tv.torrserve.torrentsearch.model.SourcePhase.Unsupported)
                    tv.torrframe.R.string.search_source_unsupported else tv.torrframe.R.string.search_source_failed
            }
            sourceStatuses.update { it + (source to result) }
        }
    }
    val torrentProviders get() = graph.torrentSearch.providers.map { it.id to it.name }
    fun catalogNetwork(change: (tv.torrframe.core.network.CatalogNetworkSettings) -> tv.torrframe.core.network.CatalogNetworkSettings) =
        edit { it.copy(catalogNetwork = change(it.catalogNetwork).validated()) }
    fun torrentSearch(change: (tv.torrserve.torrentsearch.model.TorrentSearchOptions) -> tv.torrserve.torrentsearch.model.TorrentSearchOptions) =
        edit { it.copy(torrentSearch = change(it.torrentSearch).normalized()) }
    fun reorderProvider(provider: String, destination: Int) {
        edit { it.copy(metadataOrder = tv.torrframe.core.storage.MetadataPriority.reorder(it.metadataOrder, provider, destination)) }
    }
    fun scale(direction: Int) = appearance { it.copy(uiScalePercent = UiScale.adjust(it.uiScalePercent, direction)) }
    fun resetScale() = appearance { it.copy(uiScalePercent = UiScale.DEFAULT) }
    fun theme(value: String) = appearance { it.copy(uiTheme = value) }
    fun sounds(value: Boolean) = appearance { it.copy(uiSoundsEnabled = value) }
    fun animations(value: Boolean) = appearance {
        val preferences = it.performance
        val motion = if (value && preferences.motion == tv.torrframe.core.performance.MotionLevel.Off)
            tv.torrframe.core.performance.MotionLevel.Full else preferences.motion
        it.copy(animationsEnabled = value, performance = preferences.copy(motion = motion))
    }
    fun hints(value: Boolean) = appearance { it.copy(showNavigationHints = value) }
    fun language(value: String) = appearance { it.copy(uiLanguage = value) }
    fun accent(value: String) = appearance { it.copy(uiAccent = value) }
    private fun appearance(change: (Settings) -> Settings) = edit(change)
    private fun action(block: suspend () -> String) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try { graph.ready.await(); val message = block(); graph.uiSounds.play(tv.torrframe.ui.sound.UiSound.Success); mutable.update { it.copy(message = message) } }
            catch (e: Exception) { if (e is CancellationException) throw e; graph.uiSounds.play(tv.torrframe.ui.sound.UiSound.Unavailable); mutable.update {
                val failure = e as? tv.torrframe.core.network.ServiceFailure
                val status = if(failure?.service == "Jackett") when(failure.status) { 401,403 -> tv.torrframe.R.string.settings_invalid_key; 408 -> tv.torrframe.R.string.server_timeout; else -> tv.torrframe.R.string.server_connection_error } else it.connection
                it.copy(message = graph.app.uiString(tv.torrframe.R.string.settings_operation_failed), connection = status)
            } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun test() = action { graph.jackett.test(state.value.draft); mutable.update { it.copy(connection = tv.torrframe.R.string.server_connected) }; graph.app.uiString(tv.torrframe.R.string.settings_jackett_connected) }
    fun clearCache() = action { graph.store.clearCache(); graph.app.uiString(tv.torrframe.R.string.settings_metadata_cleared) }
}
