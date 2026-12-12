package tv.torrframe.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.torrframe.R
import tv.torrframe.core.storage.UiTheme

@Composable
internal fun ThemeChoices(current: String, tag: String, enabled: Boolean = true, change: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UiTheme.entries.forEach { theme ->
            val label = when (theme) {
                UiTheme.Dark -> R.string.ui_theme_dark
                UiTheme.Light -> R.string.ui_theme_light
                UiTheme.Amoled -> R.string.ui_theme_amoled
            }
            TvAction(stringResource(label), enabled = enabled, selected = current == theme.id,
                modifier = Modifier.testTag("$tag:${theme.id}")) { change(theme.id) }
        }
    }
}
