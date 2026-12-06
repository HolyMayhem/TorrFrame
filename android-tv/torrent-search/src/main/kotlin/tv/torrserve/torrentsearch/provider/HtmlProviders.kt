/* Search URL construction and selectors adapted from prajwalch/TorrentSearch,
 * commit 661c5adf3493add41ed2a6bda422b22d8aa73533. MIT, Copyright (c) 2026 Prajwal Chapagain.
 * Only search and lazy magnet resolution are retained; no upstream UI, browser or challenge solver. */
package tv.torrserve.torrentsearch.provider

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tv.torrserve.torrentsearch.model.*
import kotlinx.coroutines.CancellationException
import java.net.URLEncoder

private val challengeTitle = Regex("(?iu)just a moment|attention required|access denied|request blocked|forbidden|verify you are human")
private val loginTitle = Regex("(?iu)\\b(?:sign[ -]?in|log[ -]?in|вход|авторизация)\\b")
private val loginMessage = Regex("(?iu)(?:you must (?:log|sign) in|(?:войдите|авторизуйтесь),? чтобы|(?:войдите|авторизуйтесь) для)")
private val noMatches = Regex("(?iu)no (?:search )?(?:results?|torrents?) (?:were )?found|nothing found|не найдено|нет результатов|результатов поиска\\s*:?\\s*0\\b")

internal fun html(data: ByteArray, url: String): Document {
    val doc = Jsoup.parse(data.inputStream(), null, url)
    if (challengeTitle.containsMatchIn(doc.title()) || doc.selectFirst("#challenge-form, #cf-challenge-running") != null)
        throw SearchFailure(SourcePhase.AccessRestricted)
    val loginForm = doc.selectFirst("form:has(input[type=password])")
    val searchForm = doc.selectFirst("input[name=q], input[name=nm], #inputtext_id")
    if (loginTitle.containsMatchIn(doc.title().trim()) ||
        (loginForm != null && (loginMessage.containsMatchIn(doc.body().text()) ||
            (searchForm == null && loginForm.attr("action").contains("login", ignoreCase = true)))))
        throw SearchFailure(SourcePhase.AuthenticationRequired)
    return doc
}
private fun Document.checked(rows: List<TorrentResult>): List<TorrentResult> {
    if (rows.isEmpty() && !noMatches.containsMatchIn(body().text())) throw SearchFailure(SourcePhase.InvalidResponse)
    return rows
}
internal fun json(data: ByteArray): String = data.toString(Charsets.UTF_8).trimStart('\uFEFF').also {
    if (it.trimStart().startsWith("<")) {
        html(data, "")
        throw SearchFailure(SourcePhase.InvalidResponse)
    }
}
internal fun Element.value(selector: String) = selectFirst(selector)?.text()?.trim().orEmpty()
internal fun Element.count(selector: String) = value(selector).replace(",", "").replace(" ", "").toLongOrNull()?.takeIf { it >= 0 }
internal fun Element.url(selector: String) = selectFirst(selector)?.attr("abs:href")?.let(TorrentIdentity::web)
internal fun Element.magnet(selector: String) = selectFirst(selector)?.attr("href")?.takeIf { TorrentIdentity.hash(it) != null }

class RutorProvider(private val network: SearchTransport, private val base: String = "https://rutor.info") : SearchProvider {
    override val id = "rutorinfo"; override val name = "Rutor"
    override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
        val url = "$base/search/0/${if(type==MediaType.Movie)0 else 4}/010/2/${TorrentIdentity.encode(query)}"
        return parse(network.get(url),url)
    }
    fun parse(data: ByteArray, url: String): List<TorrentResult> {
        val doc = html(data, url)
        return doc.checked(doc.select("div#index > table > tbody > tr").mapNotNull { row ->
            val title = row.value("td:nth-child(2) > a:nth-child(3)")
            val magnet = row.magnet("td:nth-child(2) > a:nth-child(2)")
            val torrent = row.url("td:nth-child(2) > a:nth-child(1)")
            if (title.isBlank() || (magnet == null && torrent == null)) return@mapNotNull null
            TorrentResult(id,name,title,row.count("td:nth-last-child(1) > span:nth-child(1)"),
                row.count("td:nth-last-child(1) > span:nth-child(3)"),sizeText=row.value("td:nth-last-child(2)"),magnet=magnet,
                torrentUrl=torrent,detailsUrl=row.url("td:nth-child(2) > a:nth-child(3)"))
        })
    }
}
class NyaaProvider(private val network: SearchTransport, private val base: String = "https://nyaa.si") : SearchProvider {
    override val id = "nyaasi"; override val name = "Nyaa"
    override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
        val url = "$base/?f=0&c=1_0&q=${TorrentIdentity.encode(query)}&s=seeders&o=desc"
        return parse(network.get(url),url)
    }
    fun parse(data: ByteArray, url: String): List<TorrentResult> {
        val doc = html(data, url)
        return doc.checked(doc.select("table.torrent-list > tbody > tr").mapNotNull { row ->
            row.magnet("td:nth-child(3) > a:nth-child(2)")?.let { magnet ->
                TorrentResult(id,name,row.value("td:nth-child(2) > a:not(.comments)"),row.count("td:nth-child(6)"),row.count("td:nth-child(7)"),
                    sizeText=row.value("td:nth-child(4)"),magnet=magnet,torrentUrl=row.url("td:nth-child(3) > a:nth-child(1)"),
                    detailsUrl=row.url("td:nth-child(2) > a:not(.comments)"))
            }
        })
    }
}
class EztvProvider(private val network: SearchTransport, private val base: String = "https://eztvx.to") : SearchProvider {
    override val id = "eztvx"; override val name = "EZTV"
    override val types = setOf(MediaType.Series)
    override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
        val url = "$base/search/${TorrentIdentity.encode(query)}"
        return parse(network.get(url,mapOf("Cookie" to "layout=def_wlinks")),url)
    }
    fun parse(data: ByteArray, url: String): List<TorrentResult> {
        val doc = html(data, url)
        return doc.checked(doc.select("table:last-of-type > tbody > tr").drop(2).mapNotNull { row ->
            row.magnet("td:nth-child(3) > a.magnet")?.let { magnet ->
                TorrentResult(id,name,row.value("td:nth-child(2) > a.epinfo"),row.count("td:nth-child(6)"),null,
                    sizeText=row.value("td:nth-child(4)"),magnet=magnet,torrentUrl=row.url("td:nth-child(3) > a:nth-child(2)"),
                    detailsUrl=row.url("td:nth-child(2) > a.epinfo"))
            }
        })
    }
}
class X1337Provider(private val network: SearchTransport, private val base: String = "https://1337x.to") : SearchProvider {
    override val id = "1337x"; override val name = "1337x"
    override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
        val url = "$base/category-search/${TorrentIdentity.encode(query)}/${if(type==MediaType.Movie)"Movies" else "TV"}/1/"
        return parse(network.get(url),url)
    }
    fun parse(data: ByteArray, url: String): List<TorrentResult> {
        val doc = html(data, url)
        return doc.checked(doc.select("table.table-list > tbody > tr").mapNotNull { row ->
            row.url("td.name > a:nth-child(2)")?.let { details ->
                TorrentResult(id,name,row.value("td.name > a:nth-child(2)"),row.count("td.seeds"),row.count("td.leeches"),
                    sizeText=row.selectFirst("td.size")?.ownText()?.trim(),detailsUrl=details)
            }
        })
    }
    override suspend fun resolve(result: TorrentResult): TorrentLink {
        val url = requireNotNull(result.detailsUrl)
        require(java.net.URI(url).host == java.net.URI(base).host)
        val magnet = html(network.get(url),url).selectFirst("a[href^=magnet:]")?.attr("href")
        require(magnet != null && TorrentIdentity.hash(magnet) != null) { "Magnet unavailable" }
        return TorrentLink.Magnet(magnet)
    }
}
class NoNameClubProvider(private val network: SearchTransport, private val base: String = "https://nnmclub.to") : SearchProvider {
    override val id = "nonameclub"; override val name = "NoNameClub"
    override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
        val fields = mapOf("f[]" to "-1","o" to "10","s" to "2","tm" to "-1",
            "shf" to "1","ta" to "-1","sns" to "-1","sds" to "4","nm" to query,"submit" to "Поиск")
        fun encode(value: String) = URLEncoder.encode(value, "windows-1251").replace("+", "%20")
        val body = fields.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
        val url = "$base/forum/tracker.php"
        return parse(network.post(url,body,"application/x-www-form-urlencoded; charset=windows-1251"),url)
    }
    fun parse(data: ByteArray, url: String): List<TorrentResult> {
        val doc = html(data, url)
        return doc.checked(doc.select("table.forumline.tablesorter > tbody > tr:has(a[href^=viewtopic.php?t=]):has(a[href^=download.php?id=])").mapNotNull { row ->
            row.url("a[href^=viewtopic.php?t=]")?.let { details ->
                val category = row.value("a[href^=tracker.php?f=]").lowercase(java.util.Locale.ROOT)
                val movie = "фильм" in category
                val series = "сериал" in category
                TorrentResult(id,name,row.value("a[href^=viewtopic.php?t=] > b"),row.count("td.seedmed > b"),row.count("td.leechmed > b"),
                    sizeBytes=row.value("td:nth-child(6) > u").toLongOrNull(),torrentUrl=row.url("a[href^=download.php?id=]"),detailsUrl=details,
                    mediaType = when {
                        movie && !series -> MediaType.Movie
                        series && !movie -> MediaType.Series
                        else -> null
                    })
            }
        })
    }
    override suspend fun resolve(result: TorrentResult): TorrentLink {
        val url = requireNotNull(result.detailsUrl)
        require(java.net.URI(url).host == java.net.URI(base).host)
        val magnet = try {
            html(network.get(url),url).selectFirst("a[href^=magnet:]")?.attr("href")
        } catch (e: Exception) {
            if (e is CancellationException || TorrentIdentity.web(result.torrentUrl) == null) throw e
            null
        }
        if (magnet != null && TorrentIdentity.hash(magnet) != null) return TorrentLink.Magnet(magnet)
        return super.resolve(result)
    }
}

fun builtinProviders(network: SearchTransport): List<SearchProvider> = listOf(
    RutorProvider(network),NoNameClubProvider(network),TorrentsCsvProvider(network),KnabenProvider(network),
    PirateBayProvider(network),YtsProvider(network),NyaaProvider(network),X1337Provider(network),EztvProvider(network))
