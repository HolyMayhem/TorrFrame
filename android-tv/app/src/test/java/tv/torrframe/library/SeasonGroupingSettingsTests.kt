package tv.torrframe.library

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.SettingsMerge
import tv.torrframe.phoneRemote.api.RemoteJson
import tv.torrframe.phoneRemote.api.RemoteSettings

class SeasonGroupingSettingsTests {
    @Test fun groupingDefaultsOnAndSharesOneBooleanWithPhoneRemote() {
        val original = Settings()
        assertTrue(original.groupSeriesBySeason)
        val disabled = RemoteSettings.edit(original, JSONObject().put("groupSeriesBySeason", false))
        assertFalse(disabled.groupSeriesBySeason)
        assertFalse(RemoteJson.settings(disabled, 1).getBoolean("groupSeriesBySeason"))
        assertThrows(IllegalArgumentException::class.java) {
            RemoteSettings.edit(disabled, JSONObject().put("groupSeriesBySeason", "true"))
        }
    }

    @Test fun rebasingPreservesLocalEditsAndAdoptsUntouchedRemoteChanges() {
        val original = Settings()
        val remote = original.copy(groupSeriesBySeason = false)
        val editedTheme = original.copy(uiTheme = "light")
        val merged = SettingsMerge.rebase(editedTheme, original, remote)
        assertFalse(merged.groupSeriesBySeason)
        assertEquals("light", merged.uiTheme)

        val local = original.copy(groupSeriesBySeason = false)
        val mergedLocal = SettingsMerge.rebase(local, original, editedTheme)
        assertFalse(mergedLocal.groupSeriesBySeason)
        assertEquals("light", mergedLocal.uiTheme)
    }
}
