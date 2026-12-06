package tv.torrframe.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.ContentValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray
import tv.torrframe.core.models.*

interface MetadataCache {
    suspend fun cached(key: String): LibraryStore.Cached
    suspend fun cache(key: String, value: Metadata?)
    suspend fun removeCache(key: String)
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryStore(context: Context, databaseName: String = "library.sqlite") : SQLiteOpenHelper(context, databaseName, null, 5), MetadataCache {
    private val metadataLock = Mutex()
    private val manualMetadata = mutableSetOf<String>()
    private val metadataEpochs = mutableMapOf<String, Long>()
    private var metadataSequence = 0L
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    private val structural = MutableStateFlow(0L)
    val structureChanges = structural.asStateFlow()
    data class Progress(val hash: String, val fileId: Int, val position: Long, val duration: Long, val updatedAt: Long)
    private val mutableProgress = MutableSharedFlow<Progress>()
    val progressEvents = mutableProgress.asSharedFlow()
    val library = revision.mapLatest { list() }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true); db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE library(hash TEXT PRIMARY KEY, source_title TEXT NOT NULL, added_at INTEGER NOT NULL, metadata TEXT, files TEXT NOT NULL DEFAULT '[]', group_by_seasons INTEGER NOT NULL DEFAULT 0, metadata_binding TEXT NOT NULL DEFAULT 'Automatic')")
        db.execSQL("CREATE TABLE playback(hash TEXT NOT NULL REFERENCES library(hash) ON DELETE CASCADE, file_id INTEGER NOT NULL, position INTEGER NOT NULL, duration INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(hash,file_id))")
        db.execSQL("CREATE TABLE library_origin(hash TEXT PRIMARY KEY REFERENCES library(hash) ON DELETE CASCADE, source TEXT NOT NULL)")
        db.execSQL("CREATE TABLE metadata_cache(cache_key TEXT PRIMARY KEY, payload TEXT, expires_at INTEGER NOT NULL)")
        createServerEntries(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE library_origin(hash TEXT PRIMARY KEY REFERENCES library(hash) ON DELETE CASCADE, source TEXT NOT NULL)")
        if (oldVersion < 3) createServerEntries(db)
        if (oldVersion < 4) db.execSQL("ALTER TABLE library ADD COLUMN group_by_seasons INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 5) db.execSQL("ALTER TABLE library ADD COLUMN metadata_binding TEXT NOT NULL DEFAULT 'Automatic'")
    }
    private fun createServerEntries(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE server_torrents(server TEXT NOT NULL, hash TEXT NOT NULL REFERENCES library(hash) ON DELETE CASCADE, PRIMARY KEY(server,hash))")
    }
    private fun changed() {
        revision.update { it + 1 }
        structural.update { it + 1 }
    }
    suspend fun item(hash: String): LibraryItem? = withContext(Dispatchers.IO) { readItems(hash).singleOrNull() }
    suspend fun list(): List<LibraryItem> = withContext(Dispatchers.IO) { readItems() }
    suspend fun listOn(server: String): List<LibraryItem> = withContext(Dispatchers.IO) { readItems(server = server) }
    suspend fun isBound(server: String, hash: String): Boolean = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT 1 FROM server_torrents WHERE server=? AND hash=?", arrayOf(server, hash))
            .use { it.moveToFirst() }
    }
    private fun readItems(hash: String? = null, server: String? = null): List<LibraryItem> {
        val filter = when {
            hash != null -> " WHERE hash=?"
            server != null -> " WHERE hash IN (SELECT hash FROM server_torrents WHERE server=?)"
            else -> ""
        }
        val args = (hash ?: server)?.let { arrayOf(it) }
        val origins = readableDatabase.rawQuery("SELECT hash, source FROM library_origin" + filter, args).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }
        val progress = readableDatabase.rawQuery("SELECT hash,file_id,position,duration,updated_at FROM playback" + filter, args).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0) to c.getInt(1), Triple(c.getLong(2), c.getLong(3), c.getLong(4))) }
        }
        val latest = progress.entries.groupBy { it.key.first }.mapValues { (_, rows) -> rows.maxBy { it.value.third } }
        return readableDatabase.rawQuery("SELECT * FROM library" + filter + " ORDER BY added_at DESC", args).use { c ->
            buildList { while (c.moveToNext()) {
                val identity = c.getString(0)
                val files = JSONArray(c.getString(4)).files().map { file ->
                    val saved = progress[identity to file.id]
                    file.copy(hash = identity, source = origins[identity] ?: "Unknown",
                        position = saved?.first ?: 0, duration = saved?.second ?: 0, updatedAt = saved?.third ?: 0)
                }
                val recent = latest[identity]
                add(LibraryItem(identity, c.getString(1), c.getLong(2),
                    c.getString(3)?.let { Metadata.from(JSONObject(it)) }, files,
                    recent?.value?.first ?: 0, recent?.value?.second ?: 0, recent?.key?.second ?: 0,
                    metadataBinding = MetadataBinding.valueOf(c.getString(c.getColumnIndexOrThrow("metadata_binding")))))
            } }
        }
    }
    suspend fun origin(hash: String, source: String) = withContext(Dispatchers.IO) {
        require(source in setOf("Manual", "Jackett", "TorrentSearch"))
        writableDatabase.insertWithOnConflict("library_origin", null, ContentValues().apply {
            put("hash", hash); put("source", source)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        changed()
    }
    suspend fun put(t: Torrent, sourceTitle: String = t.title, server: String? = null,
        catalogMetadata: Metadata? = null) = withContext(Dispatchers.IO) {
        metadataLock.withLock {
            val db = writableDatabase
            db.beginTransaction()
            try {
                put(db, t, sourceTitle)
                if (server != null) bindServer(db, server, t.hash)
                if (catalogMetadata != null && t.hash !in manualMetadata) {
                    val updated = db.update("library", metadataValues(catalogMetadata, MetadataBinding.Catalog),
                        "hash=? AND metadata_binding=?", arrayOf(t.hash, MetadataBinding.Automatic.name))
                    if (updated > 0) metadataEpochs.remove(t.hash)
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            changed()
        }
    }
    /** A server snapshot is one atomic update and one invalidation of the library projection. */
    suspend fun reconcileServer(server: String, torrents: List<Torrent>) = withContext(Dispatchers.IO) {
        val db = writableDatabase; db.beginTransaction()
        try {
            db.delete("server_torrents", "server=?", arrayOf(server))
            for (torrent in torrents) {
                currentCoroutineContext().ensureActive()
                put(db, torrent, torrent.title)
                bindServer(db, server, torrent.hash)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }
    private fun bindServer(db: SQLiteDatabase, server: String, hash: String) {
        db.execSQL("INSERT OR IGNORE INTO server_torrents(server,hash) VALUES(?,?)", arrayOf(server, hash))
    }
    suspend fun unbindServer(server: String, hash: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("server_torrents", "server=? AND hash=?", arrayOf(server, hash))
        changed()
    }
    private fun put(db: SQLiteDatabase, t: Torrent, sourceTitle: String) {
        db.insertWithOnConflict("library", null, ContentValues().apply {
            put("hash", t.hash); put("source_title", sourceTitle); put("added_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_IGNORE)
        if (t.files.isNotEmpty()) db.update("library", ContentValues().apply {
            put("files", JSONArray(t.files.map { it.json() }).toString())
        }, "hash=?", arrayOf(t.hash))
        if(sourceTitle.isNotBlank() && sourceTitle != "Torrent") db.update("library", ContentValues().apply {
            put("source_title",sourceTitle)
        }, "hash=? AND (source_title='' OR source_title='Torrent')", arrayOf(t.hash))
    }
    private fun exists(hash: String) = readableDatabase.rawQuery("SELECT 1 FROM library WHERE hash=?", arrayOf(hash)).use { it.moveToFirst() }
    private fun metadataBinding(hash: String): MetadataBinding? =
        readableDatabase.rawQuery("SELECT metadata_binding FROM library WHERE hash=?", arrayOf(hash)).use { cursor ->
            if (cursor.moveToFirst()) MetadataBinding.valueOf(cursor.getString(0)) else null
        }
    private fun metadataValues(value: Metadata?, binding: MetadataBinding) = ContentValues().apply {
        put("metadata", value?.json()?.toString())
        put("metadata_binding", binding.name)
    }
    suspend fun metadataTicket(hash: String, automatic: Boolean = false,
        expectedBinding: MetadataBinding = MetadataBinding.Automatic): Long? = withContext(Dispatchers.IO) { metadataLock.withLock {
        val binding = metadataBinding(hash) ?: return@withLock null
        if (automatic && (hash in manualMetadata || binding != expectedBinding)) return@withLock null
        if (!automatic) manualMetadata.add(hash)
        val next = ++metadataSequence; metadataEpochs[hash] = next; next
    } }
    suspend fun metadata(hash: String, value: Metadata, ticket: Long? = null,
        binding: MetadataBinding = MetadataBinding.Manual): Boolean = withContext(Dispatchers.IO) { metadataLock.withLock {
        if (!exists(hash)) { metadataEpochs.remove(hash); manualMetadata.remove(hash); return@withLock false }
        if (ticket != null && metadataEpochs[hash] != ticket) return@withLock false
        val count = writableDatabase.update("library", metadataValues(value, binding), "hash=?", arrayOf(hash))
        metadataEpochs.remove(hash)
        manualMetadata.remove(hash)
        changed(); count > 0
    } }
    suspend fun clearMetadata(hash: String) = withContext(Dispatchers.IO) { metadataLock.withLock {
        if (!exists(hash)) return@withLock
        manualMetadata.remove(hash); metadataEpochs.remove(hash)
        writableDatabase.update("library", metadataValues(null, MetadataBinding.Automatic), "hash=?", arrayOf(hash)); changed()
    } }
    suspend fun rename(hash: String, title: String) = withContext(Dispatchers.IO) { metadataLock.withLock {
        require(title.isNotBlank() && title.length <= 250)
        require(exists(hash))
        manualMetadata.remove(hash); metadataEpochs.remove(hash)
        val db = writableDatabase; db.beginTransaction()
        try {
            val metadata = db.rawQuery("SELECT metadata FROM library WHERE hash=?", arrayOf(hash)).use { c ->
                check(c.moveToFirst()); c.getString(0)?.let { Metadata.from(JSONObject(it)).copy(title = title.trim()) }
            }
            db.update("library", metadataValues(metadata, MetadataBinding.Manual).apply { put("source_title", title.trim()) }, "hash=?", arrayOf(hash))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    } }
    suspend fun remove(hash: String) = withContext(Dispatchers.IO) { metadataLock.withLock {
        metadataEpochs.remove(hash); manualMetadata.remove(hash)
        writableDatabase.delete("library", "hash=?", arrayOf(hash)); changed()
    } }
    suspend fun checkpoint(hash: String, file: Int, position: Long, duration: Long) = withContext(Dispatchers.IO) {
        // A title may be removed while playback is stopping. Check its existence
        // in the same SQL statement, so a late checkpoint cannot create an orphan.
        val saved = Progress(hash, file, position.coerceAtLeast(0), duration.coerceAtLeast(0), System.currentTimeMillis())
        writableDatabase.execSQL("INSERT OR REPLACE INTO playback(hash,file_id,position,duration,updated_at) " +
            "SELECT ?,?,?,?,? WHERE EXISTS (SELECT 1 FROM library WHERE hash=?)",
            arrayOf<Any>(hash, file, saved.position, saved.duration, saved.updatedAt, hash))
        revision.update { it + 1 }
        mutableProgress.emit(saved)
    }
    suspend fun progress(hash: String, file: Int): Long = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT position FROM playback WHERE hash=? AND file_id=?", arrayOf(hash, file.toString())).use {
            if (it.moveToFirst()) it.getLong(0) else 0
        }
    }
    suspend fun resumePosition(hash: String, file: Int): Long = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT position,duration FROM playback WHERE hash=? AND file_id=?",
            arrayOf(hash, file.toString())).use {
            if (!it.moveToFirst()) return@use 0L
            val position = it.getLong(0)
            val duration = it.getLong(1)
            if (duration > 0 && position >= duration * .95) 0L else position
        }
    }
    data class Cached(val present: Boolean, val value: Metadata?)
    override suspend fun cached(key: String): Cached = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT payload FROM metadata_cache WHERE cache_key=? AND expires_at>?", arrayOf(key, System.currentTimeMillis().toString())).use {
            if (it.moveToFirst()) Cached(true, it.getString(0)?.let { s -> Metadata.from(JSONObject(s)) }) else Cached(false, null)
        }
    }
    override suspend fun cache(key: String, value: Metadata?) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.delete("metadata_cache", "expires_at<?", arrayOf(System.currentTimeMillis().toString()))
        db.insertWithOnConflict("metadata_cache", null, ContentValues().apply {
            put("cache_key", key); put("payload", value?.json()?.toString())
            put("expires_at", System.currentTimeMillis() + (if (value == null) 1 else 30) * 86_400_000L)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        db.execSQL("DELETE FROM metadata_cache WHERE cache_key IN (SELECT cache_key FROM metadata_cache ORDER BY expires_at DESC LIMIT -1 OFFSET 1000)")
    }
    suspend fun clearCache() = withContext(Dispatchers.IO) { writableDatabase.delete("metadata_cache", null, null); Unit }
    override suspend fun removeCache(key: String) = withContext(Dispatchers.IO) { writableDatabase.delete("metadata_cache", "cache_key=?", arrayOf(key)); Unit }
}
