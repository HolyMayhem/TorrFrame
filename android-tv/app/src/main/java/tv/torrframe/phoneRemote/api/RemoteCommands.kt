package tv.torrframe.phoneRemote.api

import tv.torrframe.core.localization.withUiLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import tv.torrframe.features.torrentsearch.data.*
import tv.torrserve.torrentsearch.model.*
import org.json.JSONArray
import org.json.JSONObject
import tv.torrframe.AppGraph
import tv.torrframe.R
import tv.torrframe.core.models.MediaKind
import tv.torrframe.core.models.Metadata
import tv.torrframe.core.storage.ExternalSearchSource
import tv.torrframe.features.catalog.domain.CatalogRef
import tv.torrframe.features.catalog.domain.CatalogType
import tv.torrframe.features.catalog.domain.libraryMetadata
import tv.torrframe.features.metadata.MediaNameParser
import tv.torrframe.features.library.episodeSeries
import tv.torrframe.features.library.episodeSeriesRef
import tv.torrframe.core.server.*
import tv.torrframe.features.metadata.MetadataMatch
import tv.torrserve.torrentsearch.provider.SearchFailure
import tv.torrframe.phoneRemote.security.RemoteSession
import tv.torrframe.ui.components.licenseDocuments
import java.util.UUID

/** Session-scoped handles refer to actual provider responses, not client-supplied download URLs. */
class RemoteCommands(private val graph: AppGraph) {
    private data class Handle<T>(val owner: String, val value: T, val expires: Long)
    private data class TorrentHandle(val value: TorrentResult, val catalogMetadata: Metadata?)
    private class SearchPage(val series: Boolean, val metadata: Metadata?, val saved: Map<String, Metadata>) {
        @Volatile var state = 0 to SearchSnapshot()
        var snapshot: SearchSnapshot
            get() = state.second
            set(value) { state = state.first + 1 to value }
        val handles = linkedMapOf<String, String>()
    }
    private val searches = LinkedHashMap<String, Handle<SearchPage>>()
    private val torrents = LinkedHashMap<String, Handle<TorrentHandle>>()
    private val catalog = RemoteCatalog(graph)
    private val matches = LinkedHashMap<String, Handle<MetadataMatch>>()
    @Synchronized private fun <T> register(map: LinkedHashMap<String, Handle<T>>, session: RemoteSession, value: T, limit: Int = 400): String {
        map.entries.removeAll { it.value.expires < System.currentTimeMillis() }
        while (map.size >= limit) map.remove(map.keys.first())
        val id = UUID.randomUUID().toString(); map[id] = Handle(session.id, value, System.currentTimeMillis() + 600_000); return id
    }
    @Synchronized private fun <T> get(map: LinkedHashMap<String, Handle<T>>, session: RemoteSession, id: String): T {
        return map[id]?.takeIf { it.owner == session.id && it.expires > System.currentTimeMillis() }?.value ?: throw ApplicationActionFailure(R.string.phone_result_expired)
    }
    private fun hash(args: JSONObject) = args.getString("hash").also { require(it.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))) }
    private fun confirmed(args: JSONObject) { require(args.optBoolean("confirmed")) }
    private fun value(args: JSONObject, key: String, limit: Int = 250) = args.getString(key).also { require(it.length <= limit) }
    suspend fun execute(session: RemoteSession, type: String, args: JSONObject, progress: (JSONObject) -> Unit = {}): JSONObject {
        graph.ready.await()
        val context = graph.app.withUiLanguage(args.optString("_language", graph.settings.state.value.uiLanguage))
        return when (type) {
            "search.view" -> {
                val id = value(args, "viewId", 36)
                val page = get(searches, session, id)
                val (filters, sort) = releaseFilters(args)
                val preferRussian = if (args.isNull("preferRussian")) null else args.get("preferRussian").let {
                    require(it is Boolean)
                    it
                }
                searchView(session, id, page, filters, sort, args.optInt("offset"), args.optInt("version", -1), preferRussian)
            }
            "search" -> {
                val query = value(args, "query"); require(query.isNotBlank())
                val filter = args.optString("filter", "All"); require(filter in listOf("All", "Movies", "TV Shows"))
                val existing = graph.store.list().associateBy { it.hash }
                val id = args.optInt("tmdbId").takeIf { it > 0 }
                val catalogMetadata = id?.let {
                    val ref = CatalogRef(it, if (filter == "TV Shows") CatalogType.Tv else CatalogType.Movie)
                    val title = MediaNameParser.normalized(query)
                    graph.catalog.cachedItem(ref, graph.settings.state.value.language)?.takeIf { item ->
                        listOf(item.title, item.originalTitle).any { MediaNameParser.normalized(it) == title }
                    }?.libraryMetadata()
                }
                val source = args.optString("source", "builtin")
                if (source == "jackett" && filter == "All") {
                    val provider = graph.externalSources.first { it.source == ExternalSearchSource.Jackett }
                    val page = SearchPage(false, catalogMetadata, existing.mapNotNull { (hash, row) ->
                        row.metadata?.let { hash to it }
                    }.toMap())
                    val observed = graph.playback.observedReleases.singleVideoTorrents(existing.values.toList())
                    val snapshot = try {
                        val response = provider.searchJackett(query, filter)
                        val rows = response.rows.map { it.copy(fileMetadata = observed[it.infoHash]) }
                        val policy = graph.settings.state.value.torrentSearch
                        val visible = rows.filter(policy::accepts)
                        SearchSnapshot(visible, listOf(SourceState(provider.id, provider.name,
                            if (response.issue != null) SourcePhase.Partial else if (rows.isEmpty()) SourcePhase.Empty else SourcePhase.Complete,
                            rows.size, response.issue)), hiddenByFilters = rows.size - visible.size)
                    } catch (failure: SearchFailure) {
                        SearchSnapshot(sources = listOf(SourceState(provider.id, provider.name, failure.phase)))
                    }
                    page.snapshot = snapshot
                    graph.telemetry.searchCompleted(source, snapshot)
                    searchView(session, register(searches, session, page, limit = 16), page)
                } else {
                    val config = TorrentSearchConfiguration(graph)
                    val global = config.options()
                    val engine = when (source) {
                        "builtin" -> graph.torrentSearch
                        "jackett" -> graph.jackettSearch
                        else -> graph.unifiedSearch
                    }
                    val options = when (source) {
                        "builtin" -> global
                        "jackett" -> global.copy(enabledProviders = setOf("jackett"))
                        "all" -> global.copy(enabledProviders = global.enabledProviders?.plus(graph.externalSources.map { it.id }))
                        else -> {
                            require(graph.externalSources.any { it.id == source })
                            global.copy(enabledProviders = setOf(source))
                        }
                    }
                    val target = config.prepare(SearchTarget(query, args.optString("originalTitle"),
                        args.optInt("year").takeIf { it in 1800..2200 }, if (filter == "TV Shows") MediaType.Series else MediaType.Movie,
                        args.optInt("tmdbId").takeIf { it > 0 }), options)
                    val page = SearchPage(target.type == MediaType.Series, catalogMetadata,
                        existing.mapNotNull { (hash, row) -> row.metadata?.let { hash to it } }.toMap())
                    val viewId = register(searches, session, page, limit = 16)
                    var lastPublished = -1L
                    engine.search(target, options, graph.playback.observedReleases.singleVideoTorrents(existing.values.toList())).collect { snapshot ->
                        page.snapshot = snapshot
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (snapshot.searching && (lastPublished < 0 || now - lastPublished >= 350)) {
                            val partial = searchView(session, viewId, page)
                            progress(partial)
                            lastPublished = now
                        }
                    }
                    graph.telemetry.searchCompleted(source, page.snapshot)
                    searchView(session, viewId, page)
                }
            }
            "library.add" -> {
                val row = get(torrents, session, value(args, "handle"))
                if (row.value.providerId == ExternalSearchSource.Jackett.id) require(graph.settings.state.value.jackettEnabled)
                val hash = AppTorrentSearchActions(graph).add(row.value, row.catalogMetadata)
                JSONObject().put("hash", hash)
            }
            "settings.testSearchSource" -> {
                val source = graph.externalSources.firstOrNull { it.id == value(args, "source") }
                    ?: throw IllegalArgumentException("Unknown source")
                val status = try { source.test(); "Complete" }
                catch (cancellation: kotlinx.coroutines.CancellationException) { throw cancellation }
                catch (failure: tv.torrserve.torrentsearch.provider.SearchFailure) { failure.phase.name }
                catch (_: Exception) { "Unavailable" }
                JSONObject().put("status", status)
            }
            "library.magnet" -> {
                val magnet = value(args, "magnet", 8192).trim()
                require(TorrentIdentity.hash(magnet) != null) { "Invalid magnet" }
                JSONObject().put("hash", graph.library.addMagnet(magnet))
            }
            "catalog.browse", "catalog.details", "catalog.related", "catalog.lists", "catalog.toggle" -> catalog.execute(type, args)
            "settings.players" -> JSONObject().put("items", JSONArray(graph.externalPlayers.available().map { JSONObject().put("component", it.component).put("label", it.label) }))
            "library.sync" -> { graph.library.sync(); JSONObject() }
            "library.remove" -> { confirmed(args); graph.library.removeGroup(hash(args)); JSONObject() }
            "library.clear" -> { confirmed(args); graph.library.clear(); JSONObject() }
            "library.files" -> {
                val hash = hash(args)
                val files = graph.library.groupFiles(hash)
                val item = graph.library.group(hash)
                val grouping = graph.library.seasons(hash, files)
                val preferred = if (grouping.hasEpisodes || item?.metadata?.kind == MediaKind.Tv)
                    grouping.continueWatching(item?.metadata?.kind == MediaKind.Tv) ?: files.singleOrNull()
                else tv.torrframe.features.player.preferredVideo(item, files)
                val canGroup = grouping.canGroupBySeasons(item?.metadata?.kind == MediaKind.Tv)
                val result = JSONObject().put("files", JSONArray(files.map { it.json() }))
                    .put("canGroupBySeasons", canGroup)
                    .put("preferredId", preferred?.id ?: JSONObject.NULL)
                    .put("preferredHash", preferred?.hash ?: JSONObject.NULL)
                if (canGroup && graph.settings.state.value.groupSeriesBySeason) {
                    val posters = item?.metadata?.episodeSeriesRef()?.let { ref ->
                        graph.catalog.cachedItem(ref, graph.settings.state.value.language)?.seasonPosters
                    }.orEmpty()
                    result.put("seasons", JSONArray(grouping.groups.map { group ->
                        JSONObject().put("number", group.number ?: JSONObject.NULL).put("episodeCount", group.episodeCount)
                            .put("watchedCount", group.watchedCount).put("progress", group.progress)
                            .put("hasHistory", group.hasHistory).put("poster", posters[group.number].orEmpty())
                            .put("entries", JSONArray(group.entries.map { entry ->
                                JSONObject().put("hash", entry.file.hash).put("id", entry.file.id)
                                    .put("episodes", JSONArray(entry.label.episodes))
                            }))
                    }))
                }
                result
            }
            "library.season" -> {
                val number = args.getInt("number").also { require(it in 0..99) }
                val item = graph.library.group(hash(args))
                val language = graph.settings.state.value.language
                val ref = item?.metadata?.let { graph.catalog.episodeSeries(it, language, allowSearch = true) }
                val season = ref?.let { graph.catalog.season(it, number, language).first { !it.loading }.data }
                JSONObject().put("poster", season?.poster.orEmpty()).put("episodes", JSONObject().apply {
                    season?.episodes?.values?.forEach { episode ->
                        put(episode.number.toString(), JSONObject().put("title", episode.title).put("still", episode.still)
                            .put("runtime", episode.runtime ?: JSONObject.NULL))
                    }
                })
            }
            "library.play" -> {
                if (!graph.server.foreground) throw ApplicationActionFailure(R.string.phone_open_tv)
                val hash = hash(args); val files = graph.library.files(hash)
                val file = files.firstOrNull { it.id == args.getInt("fileId") } ?: error("No such file")
                graph.playback.open(graph.library.playbackUri(hash, file), "$hash:${file.id}", graph.store.item(hash)?.title ?: file.path)
                JSONObject()
            }
            "metadata.refresh" -> JSONObject().put("found", graph.library.refreshMetadata(hash(args), force = true))
            "metadata.reset" -> { confirmed(args); graph.metadataEditor.reset(hash(args)); JSONObject() }
            "metadata.rename" -> { graph.metadataEditor.rename(hash(args), value(args, "title")); JSONObject() }
            "metadata.search" -> {
                val provider = value(args, "provider"); val kind = MediaKind.valueOf(args.optString("kind", "Movie"))
                val options = graph.metadataEditor.search(value(args, "query"), provider, kind)
                JSONObject().put("items", JSONArray(options.map { JSONObject().put("handle", register(matches, session, it)).put("metadata", it.value.json()) }))
            }
            "metadata.select" -> { graph.metadataEditor.select(hash(args), get(matches, session, value(args, "handle"))); JSONObject() }
            "settings.update" -> { updateSettings(args); JSONObject() }
            "settings.testJackett" -> { require(graph.settings.state.value.jackettEnabled) { "Jackett is disabled." }; graph.jackett.test(graph.settings.state.value); JSONObject() }
            "settings.clearMetadataCache" -> { confirmed(args); graph.store.clearCache(); JSONObject() }
            "settings.licenses" -> {
                val name = args.optString("name")
                if (name.isBlank()) JSONObject().put("documents", JSONArray(licenseDocuments))
                else withContext(Dispatchers.IO) {
                    require(name in licenseDocuments)
                    val content = graph.app.assets.open("licenses/$name").bufferedReader().use { it.readText() }
                    JSONObject().put("content", content)
                }
            }
            "privacy.choose" -> withContext(Dispatchers.Main.immediate) {
                require(args.get("enabled") is Boolean)
                check(graph.telemetry.choose(args.getBoolean("enabled")))
                JSONObject()
            }
            "privacy.preview" -> {
                val report = JSONObject(graph.telemetry.preview())
                report.remove("installationID")
                val language = args.optString("language", graph.settings.state.value.uiLanguage)
                val sections = graph.telemetry.privacy(context, language)
                JSONObject().put("report", report).put("sections", JSONArray(sections.map { it.json() }))
            }
            "privacy.reset" -> withContext(Dispatchers.Main.immediate) {
                confirmed(args)
                check(graph.telemetry.reset())
                JSONObject()
            }
            "server.connect" -> {
                val local = args.getBoolean("local"); val port = args.optInt("port", graph.settings.state.value.port)
                val address = if (local) ServerAddress.local(port) else value(args, "address", 4096)
                JSONObject().put("message", context.getString(graph.serverActions.connect(address, local, port, args.getLong("revision"))))
            }
            "server.boot" -> { graph.serverActions.boot(args.getBoolean("enabled"), args.getLong("revision")); JSONObject() }
            "server.lan" -> { confirmed(args); JSONObject().put("message", context.getString(graph.serverActions.lan(args.getBoolean("enabled"), args.getLong("revision")))) }
            "server.start" -> { graph.serverActions.start(); JSONObject() }
            "server.stop" -> { confirmed(args); graph.serverActions.stop(); JSONObject() }
            "server.restart" -> { confirmed(args); graph.serverActions.restart(); JSONObject() }
            "server.check" -> { graph.connection.check(); JSONObject() }
            "server.diagnose" -> {
                val value = graph.connection.diagnose(graph.settings.state.value.torrServerUrl)
                JSONObject().put("latencyMs", value.latencyMs).put("speedMbps", value.megabitsPerSecond ?: JSONObject.NULL)
                    .put("bytes", value.bytes ?: JSONObject.NULL).put("failure", value.bandwidthFailure ?: JSONObject.NULL)
            }
            "engine.get" -> graph.serverActions.loadEngine().let { RemoteJson.engine(graph, it.first, it.second) }
            "engine.save" -> {
                confirmed(args)
                val json = args.getJSONObject("edits"); val edits = json.keys().asSequence().associateWith { json.getString(it) }
                val original = args.getJSONObject("base"); val base = original.keys().asSequence().associateWith { original.getString(it) }
                require(base.keys == edits.keys)
                val result = graph.serverActions.saveEngine(value(args, "address", 4096), edits, base)
                JSONObject().put("message", context.getString(result.message))
            }
            "engine.reset" -> { confirmed(args); graph.serverActions.resetEngine(value(args, "address", 4096)).let { JSONObject().put("message", context.getString(it.message)) } }
            "playback.command" -> {
                val command = value(args, "command")
                if (command == "stop") confirmed(args)
                graph.playback.command(command, if (args.has("position")) args.getLong("position") else null, args.optString("track").takeIf { it.isNotEmpty() }, value(args, "identity", 100)); JSONObject()
            }
            "updates.server" -> RemoteJson.updates(graph)
            "updates.preferences" -> {
                graph.updates.setAutoCheck(args.getBoolean("autoCheck"))
                RemoteJson.updates(graph)
            }
            "updates.check" -> update(graph.updates.check())
            "updates.download" -> {
                check(graph.updates.download() != null)
                RemoteJson.updates(graph)
            }
            "updates.cancel" -> {
                check(graph.updates.cancelDownload())
                RemoteJson.updates(graph)
            }
            "updates.install" -> withContext(Dispatchers.Main.immediate) {
                confirmed(args)
                if (!graph.server.foreground) throw ApplicationActionFailure(R.string.phone_open_tv)
                check(graph.updates.state.value.asset != null && graph.updates.install() != null)
                JSONObject().put("requiresTvConfirmation", true)
            }
            else -> error("Unsupported command")
        }
    }
    private suspend fun update(job: kotlinx.coroutines.Job?): JSONObject {
        check(job != null); job.join(); check(!graph.updates.state.value.failed)
        return RemoteJson.updates(graph)
    }
    private fun searchView(session: RemoteSession, id: String, page: SearchPage,
        filters: ReleaseFilters = ReleaseFilters(), sort: ReleaseSort = ReleaseSort.Recommended,
        offset: Int = 0, expectedVersion: Int = -1, preferRussian: Boolean? = null): JSONObject {
        val (version, snapshot) = page.state
        val filtered = filters.apply(snapshot, page.series, sort, preferRussian)
        val facets = ReleaseFilters.facets(snapshot.results, page.series)
        val range = remoteSearchRange(filtered.results.size, offset, expectedVersion, version)
        val items = synchronized(page.handles) {
            filtered.results.subList(range.start, range.end).map { result ->
                val handle = synchronized(this) {
                    val previous = page.handles[result.key]
                    val stored = torrents[previous]?.takeIf { it.expires > System.currentTimeMillis() }
                    if (previous != null && stored != null) {
                        torrents[previous] = stored.copy(value = TorrentHandle(result, page.metadata))
                        previous
                    } else register(torrents, session, TorrentHandle(result, page.metadata), limit = 3200)
                        .also { page.handles[result.key] = it }
                }
                JSONObject().put("handle", handle).put("title", result.title.take(500))
                    .put("size", (result.sizeBytes ?: TorrentSize.bytes(result.sizeText)) ?: JSONObject.NULL)
                    .put("seeds", result.seeds ?: JSONObject.NULL).put("peers", result.peers ?: JSONObject.NULL)
                    .put("russianRank", result.russianPriority).put("sourceIds", JSONArray(result.sourceIds))
                    .put("sourceNames", JSONArray(result.sourceNames)).put("publishedAt", result.publishedAt ?: JSONObject.NULL)
                    .put("tracker", result.trackers.joinToString(" · ").take(300)).put("quality", result.quality)
                    .put("release", result.release.json()).put("providerRelease", result.providerMetadata.json())
                    .put("fileRelease", result.fileMetadata?.json() ?: JSONObject.NULL)
                    .put("metadata", page.saved[result.infoHash]?.json() ?: JSONObject.NULL)
            }
        }
        return JSONObject().put("viewId", id).put("version", version).put("partial", snapshot.sources.any { it.phase.hasProblem })
            .put("searching", snapshot.searching).put("total", filtered.results.size)
            .put("offset", range.start).put("nextOffset", range.end.takeIf { it < filtered.results.size } ?: JSONObject.NULL)
            .put("hiddenByPolicy", snapshot.hiddenByFilters)
            .put("hiddenByFilters", filtered.hiddenByFilters - snapshot.hiddenByFilters).put("facets", facets.facetsJson())
            .put("sources", JSONArray(snapshot.sources.map {
                JSONObject().put("id", it.id).put("name", it.name).put("phase", it.phase.name).put("count", it.count)
                    .put("issue", it.issue?.name ?: JSONObject.NULL)
            })).put("items", JSONArray(items))
    }
    private suspend fun updateSettings(args: JSONObject) {
        val expected = args.getLong("revision")
        val edits = args.getJSONObject("edits")
        val available = if (edits.has("externalPlayer") || edits.optString("playerMode") == "External") graph.externalPlayers.available() else null
        graph.settings.update(expected) { current ->
            val next = RemoteSettings.edit(current, edits)
            next.torrentSearch.enabledProviders?.let { ids -> require(ids.all { id -> graph.torrentSearch.providers.any { it.id == id } }) }
            if (available != null && next.playerMode == tv.torrframe.features.player.PlayerMode.External)
                require(available.any { it.component == next.externalPlayer })
            if (next.jackettEnabled && next.jackettUrl.isNotBlank() && next.jackettKey.isNotBlank()) graph.jackett.endpoint(next, "caps")
            next
        }
    }
    companion object { val supported = setOf("catalog.browse", "catalog.details", "catalog.related", "catalog.lists", "catalog.toggle", "settings.players", "library.magnet", "server.lan", "search", "search.view", "library.add", "library.sync", "library.clear", "library.remove", "library.files", "library.season", "library.play",
        "metadata.refresh", "metadata.reset", "metadata.rename", "metadata.search", "metadata.select", "settings.update", "settings.testJackett", "settings.testSearchSource", "settings.clearMetadataCache",
        "settings.licenses", "privacy.choose", "privacy.preview", "privacy.reset",
        "server.connect", "server.boot", "server.start", "server.stop", "server.restart", "server.check", "server.diagnose", "engine.get", "engine.save", "engine.reset",
        "playback.command", "updates.server", "updates.check", "updates.download", "updates.install", "updates.cancel", "updates.preferences") }
}
