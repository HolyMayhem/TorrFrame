package tv.torrframe.features.search

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import tv.torrframe.core.network.ServiceFailure
import tv.torrserve.torrentsearch.model.RussianRelease
import tv.torrserve.torrentsearch.model.ReleaseMetadata
import tv.torrserve.torrentsearch.model.ReleaseMetadataParser

data class SearchResult(val id: String, val title: String, val link: String, val hash: String,
    val size: Long, val seeds: Int, val peers: Int, val tracker: String, val date: Long,
    val categories: Set<Int>, val russianRelease: RussianRelease = RussianRelease.fromTitle(title),
    val knownSeeds: Boolean = true, val knownPeers: Boolean = true,
    val metadata: ReleaseMetadata = ReleaseMetadata()) {
    val kind get() = when { categories.any { it in 2000..2999 } -> "Movies"; categories.any { it in 5000..5999 } -> "TV Shows"; else -> "Other" }
}
data class SearchPage(val results: List<SearchResult>, val partial: Boolean = false)
data class Capabilities(val search: Boolean, val movie: Boolean, val tv: Boolean)

object TorznabParser {
    private val audioFields = setOf("audio", "audiolanguage", "audio_language")
    private val subtitleFields = setOf("subs", "subtitles", "subtitlelanguage", "subtitle_language")
    private val repeatableFields = audioFields + subtitleFields + setOf("language", "category")

    private fun russianRelease(title: String, fields: Map<String, String>): RussianRelease {
        fun languages(keys: Set<String>) = keys.joinToString(",") { fields[it].orEmpty() }
        return maxOf(RussianRelease.fromTitle(title),
            RussianRelease.fromLanguages(languages(audioFields), languages(subtitleFields), fields["language"].orEmpty()))
    }

    private fun parser(xml: String, factory: () -> XmlPullParser): XmlPullParser {
        if (xml.length > 4 * 1024 * 1024 || xml.contains("<!DOCTYPE", true) || xml.contains("<!ENTITY", true)) throw ServiceFailure("Jackett", -2)
        return factory().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(StringReader(xml))
        }
    }
    private fun error(p: XmlPullParser): Nothing = throw ServiceFailure("Jackett",
        if (p.getAttributeValue(null, "code") in setOf("100", "101", "102")) 401 else -2)
    private fun defaultParser() = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
    fun caps(xml: String, factory: () -> XmlPullParser = ::defaultParser): Capabilities = try {
        val p = parser(xml, factory); var caps = false; var search = false; var movie = false; var tv = false
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) when(p.name) {
                "error" -> error(p)
                "caps" -> caps = true
                "search" -> search = p.getAttributeValue(null, "available") == "yes"
                "movie-search" -> movie = p.getAttributeValue(null, "available") == "yes"
                "tv-search" -> tv = p.getAttributeValue(null, "available") == "yes"
            }; p.next()
        }
        if (!caps) throw ServiceFailure("Jackett", -2)
        Capabilities(search, movie, tv)
    } catch (e: ServiceFailure) { throw e } catch (e: Exception) { throw ServiceFailure("Jackett", -2) }
    fun results(xml: String, factory: () -> XmlPullParser = ::defaultParser): SearchPage {
        val p = parser(xml, factory); val items = mutableListOf<SearchResult>(); var fields: MutableMap<String, String>? = null
        var rss = false; var closed = false; var partial = false; var field: String? = null; var text = StringBuilder()
        try {
            while (p.eventType != XmlPullParser.END_DOCUMENT) {
                when(p.eventType) {
                    XmlPullParser.START_TAG -> {
                        val name = p.name
                        when(name) {
                            "rss" -> rss = true
                            "error" -> { if (items.isEmpty()) error(p) else partial = true }
                            "item" -> { fields = mutableMapOf(); field = null }
                            "enclosure" -> fields?.let {
                                it["enclosure"] = p.getAttributeValue(null, "url") ?: ""
                                it["size"] = p.getAttributeValue(null, "length") ?: "0"
                            }
                            "attr" -> fields?.let {
                                val attr = p.getAttributeValue(null, "name")?.lowercase() ?: ""
                                val value = p.getAttributeValue(null, "value") ?: ""
                                it[attr] = if (attr in repeatableFields) it[attr].orEmpty() + "," + value else value
                            }
                            else -> { field = name; text = StringBuilder() }
                        }
                    }
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> text.append(p.text)
                    XmlPullParser.END_TAG -> {
                        if(p.name == "rss") closed = true
                        if (p.name == field) { fields?.let {
                            val value = text.toString().trim()
                            it[p.name] = if (p.name in repeatableFields) it[p.name].orEmpty() + "," + value else value
                        }; field = null }
                        if (p.name == "item") {
                            fields?.let { f ->
                                val link = f["magneturl"].orEmpty().ifBlank { f["enclosure"].orEmpty().ifBlank { f["link"].orEmpty() } }
                                if (link.startsWith("magnet:?", true) || link.startsWith("https://", true) || link.startsWith("http://", true)) {
                                    val hash = tv.torrserve.torrentsearch.model.TorrentIdentity.normalizeHash(f["infohash"]) ?: magnetHash(link)
                                    val id = hash.ifBlank {
                                        val identity = f["guid"].orEmpty().takeIf { it.isNotBlank() }?.let { f["jackettindexer"].orEmpty() + "|" + it } ?: link
                                        java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
                                    }
                                    val title = f["title"].orEmpty().ifBlank { "Torrent" }
                                    if (items.size < 200) items += SearchResult(id, title, link, hash,
                                        f["size"]?.toLongOrNull() ?: 0, f["seeders"]?.toIntOrNull() ?: 0,
                                        f["peers"]?.toIntOrNull() ?: 0, f["jackettindexer"].orEmpty(), parseDate(f["pubDate"].orEmpty()),
                                        f["category"].orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet(), russianRelease(title, f),
                                        f["seeders"]?.toIntOrNull()?.let { it >= 0 } == true,
                                        f["peers"]?.toIntOrNull()?.let { it >= 0 } == true,
                                        ReleaseMetadata(
                                            audioLanguages = ReleaseMetadataParser.reportedLanguages(audioFields.joinToString(",") { f[it].orEmpty() }),
                                            subtitleLanguages = ReleaseMetadataParser.reportedLanguages(subtitleFields.joinToString(",") { f[it].orEmpty() }),
                                            hasSubtitles = true.takeIf { subtitleFields.any { key ->
                                                ReleaseMetadataParser.reportedLanguages(f[key].orEmpty()).isNotEmpty()
                                            } },
                                        ))
                                }
                            }; fields = null
                        }
                    }
                }; p.next()
            }
        } catch (e: ServiceFailure) { throw e } catch (e: Exception) {
            if (items.isEmpty()) throw ServiceFailure("Jackett", -2) else partial = true
        }
        if (!rss) throw ServiceFailure("Jackett", -2)
        if(!closed) { if(items.isEmpty()) throw ServiceFailure("Jackett", -2); partial = true }
        val unique = linkedMapOf<String, SearchResult>()
        items.sortedByDescending { it.seeds }.forEach { row ->
            val existing = unique[row.id]
            if (existing == null) unique[row.id] = row
            else unique[row.id] = existing.copy(russianRelease = maxOf(existing.russianRelease, row.russianRelease),
                metadata = existing.metadata.merge(row.metadata))
        }
        return SearchPage(unique.values.toList(), partial)
    }
    fun magnetHash(link: String): String = tv.torrserve.torrentsearch.model.TorrentIdentity.hash(link).orEmpty()
    private fun parseDate(value: String) = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).parse(value)?.time ?: 0
    }.getOrDefault(0)
}
