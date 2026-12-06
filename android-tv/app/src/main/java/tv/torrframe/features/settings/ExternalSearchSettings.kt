package tv.torrframe.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tv.torrframe.R
import tv.torrframe.core.storage.*
import tv.torrframe.ui.components.*

@Composable internal fun ExternalSearchSettings(settings: Settings, vm: SettingsViewModel) {
    var selected by remember { mutableStateOf(ExternalSearchSource.Jackett) }
    val config = settings.searchSource(selected)
    val status by vm.sourceConnection.collectAsState()
    fun edit(block: SearchSourceSettings.() -> SearchSourceSettings) {
        val source = selected
        vm.edit { it.withSearchSource(source, it.searchSource(source).block()) }
    }
    SettingsGroup(stringResource(R.string.search_sources_title)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExternalSearchSource.entries.forEach { source ->
                TvAction(source.title, selected = selected == source, translate = false) { selected = source }
            }
        }
        key(selected) {
            if (selected != ExternalSearchSource.Jackett) {
                TvToggle(stringResource(R.string.search_source_enabled), config.enabled) { edit { copy(enabled = it) } }
                if (!selected.selectedServer) {
                    EditField(stringResource(R.string.search_source_url), config.url, keyboardType = KeyboardType.Uri) { edit { copy(url = it) } }
                    EditField(stringResource(R.string.search_source_key), config.key, secret = true) { edit { copy(key = it) } }
                }
            }
            EditField(stringResource(R.string.search_source_backup_url), config.backupUrl, keyboardType = KeyboardType.Uri) { edit { copy(backupUrl = it) } }
            if (!selected.selectedServer)
                EditField(stringResource(R.string.search_source_backup_key), config.backupKey, secret = true) { edit { copy(backupKey = it) } }
            EditField(stringResource(R.string.search_source_timeout), (config.timeoutMs / 1000).toString(), keyboardType = KeyboardType.Number) { value ->
                value.toLongOrNull()?.takeIf { it in 5..60 }?.let { edit { copy(timeoutMs = it * 1000) } }
            }
            status[selected]?.let { TvText(stringResource(it)) }
            TvAction(stringResource(R.string.settings_test_connection), enabled = config.enabled && (selected.selectedServer || config.url.isNotBlank())) {
                vm.testSource(selected)
            }
        }
    }
}
