package tv.torrframe.features.library

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.selects.select
import tv.torrframe.core.database.LibraryStore
import tv.torrframe.core.models.*
import tv.torrframe.core.network.ServiceFailure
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
    private val seasonGrouping = SeasonGroupingCache()
    internal suspend fun seasons(hash: String, files: List<TorrentFile>) = seasonGrouping.group(hash, files)

    internal suspend fun nextEpisode(hash: String, id: Int): Pair<LibraryItem, TorrentFile>? {
        val expected = target()
        val item = groupOn(expected.address, hash) ?: return null
        val current = item.files.firstOrNull { it.hash == hash && it.id == id } ?: return null
        val next = seasons(item.hash, item.files).nextAfter(current, item.metadata?.kind == MediaKind.Tv) ?: return null
        checkTarget(expected)
        return item to next.copy(serverAddress = expected.address)
    }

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
    private data class Request<T>(val task: Deferred<T>, var users: Int = 1)
    private data class Target(val address: String, val generation: Long)
    private data class FilesKey(val target: Target, val hash: String)
    private val syncing = Mutex()
    private val syncRequests = mutableMapOf<Target, Request<Unit>>()
    private val filesLock = Mutex()
    private val fileRequests = mutableMapOf<FilesKey, Request<List<TorrentFile>>>()
    private val fileSlots = Semaphore(3)
    private fun target() = Target(address, server.connectionGeneration.value)
    private fun checkTarget(expected: Target) {
        check(target() == expected) { "The TorrServer connection changed. Open the file again." }
    }

    private suspend fun <T> mutate(block: suspend (String) -> T): T {
        val target = target()
        server.requireRunning()
        return serverOperations.withLock {
            checkTarget(target)
            block(target.address)
        }
    }

    suspend fun sync() {
        val key = target()
        val request = syncing.withLock {
            syncRequests[key]?.takeUnless { it.task.isCompleted }?.also { it.users++ }
                ?: Request(scope.async(start = CoroutineStart.LAZY) {
                    if (target() != key) return@async
                    server.requireRunning()
                    serverOperations.withLock {
                        if (target() != key) return@withLock
                        Diagnostics.timed("library_load") {
                            val torrents = api.at(key.address, recordInteractions = true).list()
                            val present = torrents.mapTo(hashSetOf()) { it.hash }
                            invalidateFiles(key.address) { it !in present }
                            store.reconcileServer(key.address, torrents)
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
    suspend fun add(result: SearchResult, catalogMetadata: Metadata? = null): String =
        import(result.title, result.hash, "Jackett", catalogMetadata) { jackett.download(result) }
    suspend fun add(payload: TorrentPayload, title: String, hash: String = "", source: String = "Manual",
        catalogMetadata: Metadata? = null): String = import(title, hash, source, catalogMetadata) { payload }
    private suspend fun import(title: String, hash: String, source: String, catalogMetadata: Metadata?,
        payload: suspend () -> TorrentPayload): String = mutate { target ->
        val api = api.at(target, recordInteractions = true)
        val existing = hash.takeIf { it.isNotBlank() }?.let { store.item(it) }
        // A local row can survive a server failure before TorrServer persists its metadata.
        // Re-add the search payload when the server no longer has that hash.
        if (existing != null) api.list().firstOrNull { it.hash == existing.hash }?.let {
            store.put(it, server = target, catalogMetadata = catalogMetadata)
            return@mutate it.hash
        }
        val torrent = when(val value = payload()) {
            is TorrentPayload.Magnet -> api.addMagnet(value.value, title)
            is TorrentPayload.File -> api.upload(value.value, title)
        }
        store.put(torrent, title, server = target, catalogMetadata = catalogMetadata)
        store.origin(torrent.hash, source)
        if (catalogMetadata == null) enrich(torrent.hash)
        torrent.hash
    }
    suspend fun addMagnet(value: String): String = mutate { target ->
        val torrent = api.at(target, recordInteractions = true).addMagnet(value, "")
        store.put(torrent, server = target); store.origin(torrent.hash, "Manual"); enrich(torrent.hash); torrent.hash
    }
    fun enrich(hash: String) = scope.launch { refreshMetadata(hash) }
    suspend fun refreshMetadata(hash: String, force: Boolean = false): Boolean {
        val item = store.item(hash) ?: return false
        if (!force && item.metadata != null) return true
        val binding = item.metadataBinding
        if (binding != MetadataBinding.Automatic && !force) return false
        val ticket = store.metadataTicket(hash, automatic = true, expectedBinding = binding) ?: return false
        if (binding != MetadataBinding.Automatic) {
            val current = item.metadata ?: return false
            val refreshed = metadata.refreshIdentity(current, settings.state.value) ?: return false
            val value = if (binding == MetadataBinding.Manual) refreshed.copy(title = current.title) else refreshed
            return store.metadata(hash, value, ticket, binding)
        }
        val sources = listOfNotNull(item.sourceTitle.takeIf { it.isNotBlank() && it != "Torrent" }) + item.files.filter { it.isVideo }.take(3).map { it.path.substringAfterLast('/') }
        if(sources.isEmpty()) return false
        val value = metadata.resolve(sources, settings.state.value, force) ?: return false
        return store.metadata(hash, value, ticket, binding)
    }
    suspend fun files(hash: String): List<TorrentFile> {
        val inventory = fileInventory(hash, target())
        return inventory.filter { it.isVideo }.ifEmpty { throw noVideoFiles(inventory) }
    }

    private suspend fun fileInventory(hash: String, expected: Target): List<TorrentFile> {
        val key = FilesKey(expected, hash)
        val request = serverOperations.withLock {
            checkTarget(expected)
            if (!store.isBound(expected.address, hash)) throw TorrentFilesFailure(TorrentFilesIssue.Missing)
            filesLock.withLock {
                fileRequests[key]?.takeUnless { it.task.isCompleted }?.also { it.users++ }
                    ?: run {
                        check(fileRequests.size < 32) { "Too many pending torrent requests." }
                        Request(scope.async(start = CoroutineStart.LAZY) { loadFiles(key) }).also { fileRequests[key] = it }
                    }
            }
        }
        try {
            return request.task.await()
        } finally {
            withContext(NonCancellable) {
                filesLock.withLock {
                    if (--request.users == 0) {
                        if (fileRequests[key] === request) fileRequests.remove(key)
                        request.task.cancel()
                    }
                }
            }
        }
    }

    private suspend fun loadFiles(key: FilesKey): List<TorrentFile> = coroutineScope {
        val (target, hash) = key
        val changed = async { server.connectionGeneration.first { it != target.generation } }
        val poll = async {
            withTimeoutOrNull(60_000) {
                fileSlots.withPermit {
                    checkTarget(target)
                    server.requireRunning()
                    val endpoint = api.at(target.address, recordInteractions = true)
                    try {
                        var torrent = endpoint.get(hash)
                        while (torrent.files.isEmpty()) { delay(1_000); torrent = endpoint.get(hash) }
                        torrent
                    } catch (failure: ServiceFailure) {
                        if (failure.status == 404) throw TorrentFilesFailure(TorrentFilesIssue.Missing)
                        throw failure
                    }
                }
            } ?: throw TorrentFilesFailure(TorrentFilesIssue.Unavailable)
        }
        val torrent = try {
            select {
                changed.onAwait { error("The TorrServer connection changed. Open the file again.") }
                poll.onAwait { it }
            }
        } finally {
            changed.cancel()
            poll.cancel()
        }
        serverOperations.withLock {
            checkTarget(target)
            check(store.isBound(target.address, hash) && torrent.hash == hash) { "Torrent is no longer in the library." }
            store.put(torrent, server = target.address)
            enrich(hash)
            store.item(hash)?.files.orEmpty().map { it.copy(serverAddress = target.address) }
        }
    }

    private suspend fun invalidateFiles(target: String, matches: (String) -> Boolean) = filesLock.withLock {
        val iterator = fileRequests.iterator()
        while (iterator.hasNext()) {
            val (key, request) = iterator.next()
            if (key.target.address != target || !matches(key.hash)) continue
            iterator.remove()
            request.task.cancel()
        }
    }
    private suspend fun groupOn(target: String, hash: String): LibraryItem? =
        store.listOn(target).groupedLibrary().find { hash in it.torrentHashes }
    suspend fun group(hash: String): LibraryItem? = groupOn(address, hash)
    suspend fun groupFiles(hash: String): List<TorrentFile> {
        val target = target()
        val item = groupOn(target.address, hash) ?: throw TorrentFilesFailure(TorrentFilesIssue.Missing)
        var failure: Exception? = null
        for (member in item.torrentHashes) {
            if (store.item(member)?.files.isNullOrEmpty()) try { fileInventory(member, target) }
            catch (e: Exception) { if (e is CancellationException) throw e; failure = e }
        }
        checkTarget(target)
        val inventory = groupOn(target.address, hash)?.files.orEmpty()
        val result = inventory.filter { it.isVideo }.map { it.copy(serverAddress = target.address) }
        checkTarget(target)
        if (result.isEmpty()) throw (failure ?: noVideoFiles(inventory))
        return result
    }
    suspend fun removeGroup(hash: String) = mutate { target ->
        val api = api.at(target, recordInteractions = true)
        val members = groupOn(target, hash)?.torrentHashes.orEmpty()
        if (members.isEmpty()) return@mutate
        val present = api.list().map { it.hash }.toSet()
        for (member in members) {
            if (member in present) api.remove(member)
            invalidateFiles(target) { it == member }
            store.unbindServer(target, member)
        }
    }
    suspend fun clear() = mutate { target ->
        val api = api.at(target, recordInteractions = true)
        invalidateFiles(target) { true }
        for (torrent in api.list()) {
            api.remove(torrent.hash)
            store.unbindServer(target, torrent.hash)
        }
        store.reconcileServer(target, api.list())
    }
    suspend fun remove(hash: String) = mutate { target ->
        api.at(target, recordInteractions = true).remove(hash)
        invalidateFiles(target) { it == hash }
        store.unbindServer(target, hash)
    }
}
