package tv.torrframe.features.library

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.torrframe.core.database.LibraryStore
import tv.torrframe.core.models.*
import tv.torrframe.core.server.*
import tv.torrframe.core.storage.SettingsStore
import tv.torrframe.features.search.*
import tv.torrframe.features.metadata.MetadataResolver
import tv.torrframe.core.performance.Diagnostics

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryRepository(val store: LibraryStore, private val api: TorrServerApi,
    private val server: ServerController, private val jackett: JackettClient,
    private val metadata: MetadataResolver, private val settings: SettingsStore, private val scope: CoroutineScope,
    private val serverOperations: Mutex = Mutex()) {
    private val address get() = settings.state.value.torrServerUrl
    val items = settings.state.map { it.torrServerUrl }.distinctUntilChanged().flatMapLatest { target ->
        store.changes.mapLatest { store.listOn(target) }
    }
    suspend fun visibleItems() = store.listOn(address)
    fun playbackUri(hash: String, file: TorrentFile): String {
        val target = address
        require(file.serverAddress == target) { "The TorrServer connection changed. Open the file again." }
        return api.at(target).stream(hash, file)
    }
    private data class Sync(val task: Deferred<Unit>, var users: Int = 1)
    private val syncing = Mutex()
    private val syncRequests = mutableMapOf<Pair<String, Boolean>, Sync>()
    suspend fun sync() {
        val settings = settings.state.value
        val key = settings.torrServerUrl to settings.useLocalServer
        val request = syncing.withLock {
            syncRequests[key]?.takeUnless { it.task.isCompleted }?.also { it.users++ }
                ?: Sync(scope.async(start = CoroutineStart.LAZY) {
                    serverOperations.withLock {
                        if (this@LibraryRepository.address != key.first) return@withLock
                        server.requireRunning()
                        Diagnostics.timed("library_load") {
                            store.reconcileServer(key.first, api.at(key.first, recordInteractions = true).list())
                        }
                    }
                }).also { syncRequests[key] = it }
        }
        try { request.task.await() }
        finally { withContext(NonCancellable) { syncing.withLock {
            if (--request.users == 0) {
                if (syncRequests[key] === request) syncRequests.remove(key)
                if (!request.task.isCompleted) request.task.cancel()
            }
        } } }
    }
    suspend fun add(result: SearchResult): String = import(result.title, result.hash, "Jackett") { jackett.download(result) }
    suspend fun add(payload: TorrentPayload, title: String, hash: String = "", source: String = "Manual"): String = import(title, hash, source) { payload }
    private suspend fun import(title: String, hash: String, source: String, payload: suspend () -> TorrentPayload): String = serverOperations.withLock {
        server.requireRunning()
        val target = address
        val api = api.at(target, recordInteractions = true)
        val existing = hash.takeIf { it.isNotBlank() }?.let { store.item(it) }
        // A local row can survive a server failure before TorrServer persists its metadata.
        // Re-add the search payload when the server no longer has that hash.
        if (existing != null) api.list().firstOrNull { it.hash == existing.hash }?.let {
            store.put(it, server = target)
            return@withLock it.hash
        }
        val torrent = when(val value = payload()) {
            is TorrentPayload.Magnet -> api.addMagnet(value.value, title)
            is TorrentPayload.File -> api.upload(value.value, title)
        }
        store.put(torrent, title, server = target); store.origin(torrent.hash, source); enrich(torrent.hash); torrent.hash
    }
    suspend fun addMagnet(value: String): String = serverOperations.withLock {
        server.requireRunning()
        val target = address
        val torrent = api.at(target, recordInteractions = true).addMagnet(value, "")
        store.put(torrent, server = target); store.origin(torrent.hash, "Manual"); enrich(torrent.hash); torrent.hash
    }
    fun enrich(hash: String) = scope.launch { refreshMetadata(hash) }
    suspend fun refreshMetadata(hash: String, force: Boolean = false): Boolean {
        val item = store.item(hash) ?: return false
        if(!force && item.metadata != null) return true
        val sources = listOfNotNull(item.sourceTitle.takeIf { it.isNotBlank() && it != "Torrent" }) + item.files.filter { it.isVideo }.take(3).map { it.path.substringAfterLast('/') }
        if(sources.isEmpty()) return false
        val ticket = store.metadataTicket(hash, automatic = !force) ?: return false
        val value = metadata.resolve(sources, settings.state.value, force) ?: return false
        return store.metadata(hash, value, ticket)
    }
    suspend fun files(hash: String, expectedAddress: String = address): List<TorrentFile> = serverOperations.withLock {
        check(address == expectedAddress) { "The TorrServer connection changed. Open the file again." }
        server.requireRunning()
        val target = address
        val api = api.at(target, recordInteractions = true)
        val torrent = withTimeout(60_000) {
            var t = api.get(hash)
            while (t.files.isEmpty()) { delay(1000); t = api.get(hash) }
            t
        }
        store.put(torrent, server = target)
        enrich(hash)
        store.item(hash)?.files.orEmpty().filter { it.isVideo }.map { it.copy(serverAddress = target) }
    }
    private suspend fun groupOn(target: String, hash: String): LibraryItem? =
        store.listOn(target).groupedLibrary().find { hash in it.torrentHashes }
    suspend fun group(hash: String): LibraryItem? = groupOn(address, hash)
    suspend fun groupFiles(hash: String): List<TorrentFile> {
        val target = address
        val item = groupOn(target, hash) ?: error("Title is no longer in the library.")
        var failure: Exception? = null
        for (member in item.torrentHashes) {
            if (store.item(member)?.files?.any { it.isVideo } != true) try { files(member, target) }
            catch (e: Exception) { if (e is CancellationException) throw e; failure = e }
        }
        check(target == address) { "The TorrServer connection changed. Open the file again." }
        val result = groupOn(target, hash)?.files.orEmpty().filter { it.isVideo }
            .map { it.copy(serverAddress = target) }
        if (result.isEmpty()) failure?.let { throw it }
        return result
    }
    suspend fun removeGroup(hash: String) = serverOperations.withLock {
        server.requireRunning()
        val target = address
        val api = api.at(target, recordInteractions = true)
        val members = groupOn(target, hash)?.torrentHashes.orEmpty()
        if (members.isEmpty()) return@withLock
        val present = api.list().map { it.hash }.toSet()
        for (member in members) {
            if (member in present) api.remove(member)
            store.unbindServer(target, member)
        }
    }
    suspend fun clear() = serverOperations.withLock {
        server.requireRunning()
        val target = address
        val api = api.at(target, recordInteractions = true)
        for (torrent in api.list()) {
            api.remove(torrent.hash)
            store.unbindServer(target, torrent.hash)
        }
        store.reconcileServer(target, api.list())
    }
    suspend fun remove(hash: String) = serverOperations.withLock {
        server.requireRunning()
        val target = address
        api.at(target, recordInteractions = true).remove(hash)
        store.unbindServer(target, hash)
    }
}
