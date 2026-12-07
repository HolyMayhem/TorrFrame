package tv.torrframe.phoneRemote.api

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.phoneRemote.security.RemoteSession
import tv.torrserve.torrentsearch.model.ReleaseFacet
import tv.torrserve.torrentsearch.model.ReleaseSort
import tv.torrserve.torrentsearch.model.TorrentResult
import tv.torrserve.torrentsearch.model.ReleaseFilters

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSearchFiltersTest {
    @Test fun decodesSharedFacetsAndRejectsOutOfRangeInput() {
        val (filter, sort) = releaseFilters(JSONObject("""{"facets":{"Season":["2"],"Source":["jackett"]},"sort":"SizeSmall","minSeeds":5}"""))
        assertEquals(setOf("2"), filter.values[ReleaseFacet.Season])
        assertEquals(setOf("jackett"), filter.values[ReleaseFacet.Source])
        assertEquals(5L, filter.minSeeds)
        assertEquals(ReleaseSort.SizeSmall, sort)
        assertThrows(IllegalArgumentException::class.java) {
            releaseFilters(JSONObject("""{"minBytes":10,"maxBytes":5}"""))
        }
        assertThrows(IllegalArgumentException::class.java) { releaseFilters(JSONObject("""{"facets":{"Unknown":["x"]}}""")) }
        val facets = ReleaseFilters.facets(listOf(TorrentResult("jackett", "Jackett", "Series S02E04")), true)
        assertEquals("2", facets.facetsJson().getJSONArray("Season").getString(0))
    }

    @Test fun partialResultsAndCancellationBelongToTheirSearchSession() = runTest {
        val gate = CompletableDeferred<Unit>()
        val publisher = RemoteOperations(backgroundScope, { _, _, _, progress ->
            progress(JSONObject().put("found", 2))
            gate.await()
            JSONObject()
        }, { _, _ -> "failed" })
        fun session(id: String) = RemoteSession(id, "hash", "csrf", "fixture", 0, System.currentTimeMillis() + 60_000)
        fun request(type: String, args: JSONObject = JSONObject()) =
            JSONObject().put("type", type).put("args", args).put("requestId", "test-request-0000")
        val owner = session("owner")
        val other = session("other")
        val id = publisher.submit(owner, request("search")).getString("operationId")
        yield()
        assertEquals(2, publisher.find(owner, id)?.getJSONObject("result")?.getInt("found"))
        assertNull(publisher.find(other, id))
        publisher.submit(other, request("search.cancel", JSONObject().put("operationId", id)).put("requestId", "test-request-0001"))
        assertEquals("running", publisher.find(owner, id)?.getString("status"))
        publisher.submit(owner, request("search.cancel", JSONObject().put("operationId", id)).put("requestId", "test-request-0002"))
        yield()
        assertEquals("cancelled", publisher.find(owner, id)?.getString("status"))
    }
}
