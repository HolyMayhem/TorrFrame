package tv.torrframe.features.updates

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONException
import tv.torrframe.core.network.Http
import tv.torrframe.core.network.ServiceFailure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppReleasesTest {
    private val digest = "a".repeat(64)

    @Test fun comparesVersionComponentsAsNumbers() {
        assertTrue(AppReleases.isNewer("v1.9.5", "1.3.4"))
        assertTrue(AppReleases.isNewer("1.10.0", "1.9.5"))
        assertFalse(AppReleases.isNewer("1.0", "1.0.0"))
        assertFalse(AppReleases.isNewer("1.10.0-rc", "1.9.5"))
        assertFalse(AppReleases.isNewer("1.0", "1.3.4"))
        assertFalse(AppReleases.isNewer("1.9223372036854775808", "1.3.4"))
    }

    @Test fun ignoresDraftsAndPrereleasesEvenWhenTheirTagIsNumeric() {
        assertNull(selectUpdate(release().put("draft", true), "1.3.4"))
        assertNull(selectUpdate(release().put("prerelease", true), "1.3.4"))
        assertNull(selectUpdate(release(), "1.9.5"))
    }

    @Test fun onlySelectsAnUnambiguousProductionAsset() {
        val universal = asset("TorrFrame-1.9.5-universal.apk")
        val response = release(asset("TorrFrame-1.9.5-preview.apk"), asset("app-debug.apk"), universal)
        val chosen = selectUpdate(response, "1.3.4")!!
        assertEquals(universal.getString("browser_download_url"), chosen.url)
        assertEquals(digest, chosen.digest)
        assertEquals(1234L, chosen.size)
        assertEquals("<script>alert(1)</script>", chosen.notes)
        invalid(ReleaseIssue.MissingApk, release(asset("TorrFrame-1.9.5-arm64.apk")))
        invalid(ReleaseIssue.MissingApk, release(universal, asset("TorrFrame-universal-1.9.5.apk")))
    }

    @Test fun requiresGithubDigestAndOfficialAssetAddress() {
        invalid(ReleaseIssue.MissingDigest, release(asset().put("digest", "")))
        invalid(ReleaseIssue.MissingDigest, release(asset().put("digest", digest)))
        invalid(ReleaseIssue.Invalid, release(asset().put("browser_download_url", "https://example.test/TorrFrame.apk")))
        invalid(ReleaseIssue.TooLarge, release(asset().put("size", MAX_UPDATE_BYTES + 1)))
    }

    @Test fun schedulesAutomaticChecksAfterSuccessAndAfterFailure() {
        val hour = 3_600_000L
        val attempt = 50 * hour
        assertTrue(autoCheckDue(attempt, 0, 0, 0))
        assertFalse(autoCheckDue(attempt + hour - 1, attempt, attempt, 0))
        assertTrue(autoCheckDue(attempt + hour, attempt, attempt, 0))
        assertFalse(autoCheckDue(attempt + 100, attempt, attempt - hour, attempt + hour / 2))
        assertTrue(autoCheckDue(attempt + hour / 2, attempt, attempt - hour, attempt + hour / 2))
        assertTrue(autoCheckDue(attempt - 1, attempt, attempt, 0))
    }

    @Test fun restoresTheSameArchiveAndAppliesProductionValidationAgain() {
        val selected = selectUpdate(release(asset()), "1.3.4")!!
        assertEquals(selected, selectUpdate(JSONObject(selected.savedRelease()), "1.3.4"))
        assertNull(selectUpdate(JSONObject(selected.savedRelease()), "1.9.5"))
        assertTrue(selected.sameArchive(selected.copy(notes = "Updated notes")))
        assertFalse(selected.sameArchive(selected.copy(digest = "b".repeat(64))))
        val fixture = selected.copy(url = selected.url.replace(AppReleases.URL, UPDATE_FIXTURE_ORIGIN))
        invalid(ReleaseIssue.Invalid, JSONObject(fixture.savedRelease()))
        assertEquals(fixture, selectUpdate(JSONObject(fixture.savedRelease()), "1.3.4", fixture = true))
    }

    @Test fun handlesGitHubResponsesThroughTheNetworkClient() = runBlocking {
        MockWebServer().use { server ->
            val http = Http(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                assertEquals("api.github.com", request.url.host)
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build())
            server.enqueue(MockResponse().setBody(release(asset()).toString()))
            val available = fetchLatestRelease(http)
            assertNotNull(selectUpdate(available, "1.3.4"))
            assertEquals("/repos/HolyMayhem/TorrFrame/releases/latest", server.takeRequest().path)
            for (status in listOf(403, 404, 429, 503)) {
                server.enqueue(MockResponse().setResponseCode(status).addHeader("Retry-After", "90"))
                val error = runCatching { fetchLatestRelease(http) }.exceptionOrNull()
                assertEquals(status, (error as ServiceFailure).status)
                assertEquals(90_000L, error.retryAfterMillis)
            }
            server.enqueue(MockResponse().setBody("not JSON"))
            assertTrue(runCatching { fetchLatestRelease(http) }.exceptionOrNull() is JSONException)
        }
    }

    @Test fun installedNotesMatchTheInstalledVersionIndependentlyOfAssets() {
        val saved = release().put("body", "## Changes\n- Updated settings")
        assertEquals("## Changes\n- Updated settings", saved.notesFor("1.9.5")?.body)
        assertNull(saved.notesFor("2.0.0"))
        assertNull(saved.put("prerelease", true).notesFor("1.9.5"))
        assertNull(saved.put("prerelease", false).put("body", "   ").notesFor("1.9.5"))
    }

    @Test fun requestsTheInstalledTagAndFallsBackToAnUnprefixedTag() = runBlocking {
        MockWebServer().use { server ->
            val http = Http(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build())
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody(release().put("tag_name", "1.9.5").put("body", "Installed notes").toString()))
            assertEquals("Installed notes", fetchInstalledNotes(http, "1.9.5", fixture = false)?.body)
            assertEquals("/repos/HolyMayhem/TorrFrame/releases/tags/v1.9.5", server.takeRequest().path)
            assertEquals("/repos/HolyMayhem/TorrFrame/releases/tags/1.9.5", server.takeRequest().path)
        }
    }

    @Test fun releaseNoteHeadingsAndListsRemainReadable() {
        val body = "## Added\n- **New menu** and [details](https://example.test/notes)\n\n## Fixed\n- `APK` download"
        assertEquals(listOf(ReleaseNoteLine("Added", true), ReleaseNoteLine("• New menu and details"),
            ReleaseNoteLine("Fixed", true), ReleaseNoteLine("• APK download")), formatReleaseNotes(body))
    }

    private fun invalid(issue: ReleaseIssue, release: JSONObject) {
        assertEquals(issue, assertThrows(InvalidRelease::class.java) {
            selectUpdate(release, "1.3.4")
        }.issue)
    }

    private fun asset(name: String = "TorrFrame-1.9.5.apk") = JSONObject()
        .put("name", name).put("state", "uploaded").put("digest", "sha256:$digest")
        .put("browser_download_url", "${AppReleases.URL}/download/v1.9.5/$name").put("size", 1234)

    private fun release(vararg assets: JSONObject) = JSONObject()
        .put("tag_name", "v1.9.5").put("name", "TorrFrame 1.9.5")
        .put("published_at", "2026-12-07T10:00:00Z").put("body", "<script>alert(1)</script>")
        .put("assets", JSONArray(assets.toList()))
}
