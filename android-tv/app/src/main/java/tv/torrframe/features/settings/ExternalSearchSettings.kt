package tv.torrframe.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.testTag
import tv.torrframe.R
import tv.torrframe.core.storage.*
import tv.torrframe.ui.components.*

@Composable internal fun ExternalSearchSettings(settings: Settings, vm: SettingsViewModel, source: ExternalSearchSource, status: Int?) {
    val config = settings.searchSource(source)
    fun edit(block: SearchSourceSettings.() -> SearchSourceSettings) {
        vm.edit { it.withSearchSource(source, it.searchSource(source).block()) }
    }
    SettingsGroup(source.title) {
        TvToggle(stringResource(R.string.search_source_enabled), config.enabled,
            Modifier.testTag("search:enabled:${source.id}")) { edit { copy(enabled = it) } }
        if (!source.selectedServer) {
            EditField(stringResource(R.string.search_source_url), config.url, keyboardType = KeyboardType.Uri) { edit { copy(url = it) } }
            EditField(stringResource(R.string.search_source_key), config.key, secret = true) { edit { copy(key = it) } }
        }
        EditField(stringResource(R.string.search_source_backup_url), config.backupUrl, keyboardType = KeyboardType.Uri) { edit { copy(backupUrl = it) } }
        if (!source.selectedServer)
            EditField(stringResource(R.string.search_source_backup_key), config.backupKey, secret = true) { edit { copy(backupKey = it) } }
        EditField(stringResource(R.string.search_source_timeout), (config.timeoutMs / 1000).toString(), keyboardType = KeyboardType.Number) { value ->
            value.toLongOrNull()?.takeIf { it in 5..60 }?.let { edit { copy(timeoutMs = it * 1000) } }
        }
        status?.let { TvText(stringResource(it)) }
        TvAction(stringResource(R.string.settings_test_connection),
            enabled = status != R.string.server_busy && config.enabled && config.configuredFor(source, settings.torrServerUrl)) {
            vm.testSource(source)
        }
    }
}
