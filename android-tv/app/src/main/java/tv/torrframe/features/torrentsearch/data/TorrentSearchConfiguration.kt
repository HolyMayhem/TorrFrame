package tv.torrframe.features.torrentsearch.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import tv.torrframe.AppGraph
import tv.torrframe.features.catalog.domain.CatalogItem
import tv.torrframe.features.catalog.domain.CatalogRef
import tv.torrframe.features.catalog.domain.CatalogType
import tv.torrserve.torrentsearch.model.*
import java.util.Locale

class TorrentSearchConfiguration(private val graph: AppGraph) {
    private val russianScript = Regex("\\p{IsCyrillic}")
    suspend fun options(): TorrentSearchOptions {
        graph.ready.await()
        return graph.settings.state.value.torrentSearch
    }

    suspend fun prepare(target: SearchTarget, options: TorrentSearchOptions): SearchTarget = coroutineScope {
        val id = target.tmdbId ?: return@coroutineScope target
        val ref = CatalogRef(id, if (target.type == MediaType.Movie) CatalogType.Movie else CatalogType.Tv)
        val language = graph.settings.state.value.language
        val current = graph.catalog.cachedItem(ref, language)
        val ruCached = if (language == "ru-RU") current else graph.catalog.cachedItem(ref, "ru-RU")
        val enCached = if (language == "en-US") current else graph.catalog.cachedItem(ref, "en-US")
        fun aliases(vararg items: CatalogItem?) = target.aliases + items.filterNotNull().flatMap { item ->
            item.aliases.map { SearchAlias(it.title, it.language, it.transliteration) }
        }
        val known = aliases(current, ruCached, enCached)
        val original = target.originalTitle.ifBlank { current?.originalTitle.orEmpty().ifBlank { target.title } }
        val ru = listOf(target.russianTitle, ruCached?.title.orEmpty(), target.title,
            original.takeIf { current?.originalLanguage == "ru" }.orEmpty(),
            known.firstOrNull { it.language == "ru" }?.title.orEmpty()).firstOrNull(russianScript::containsMatchIn)
        val en = target.englishTitle.ifBlank { enCached?.title.orEmpty() }
            .ifBlank { original.takeIf { current?.originalLanguage == "en" }.orEmpty() }.ifBlank {
            known.firstOrNull { it.language == "en" }?.title.orEmpty()
        }.takeIf(String::isNotBlank)
        val languages = when (options.titleMode) {
            SearchTitleMode.Original -> emptySet()
            SearchTitleMode.Russian -> setOf("ru")
            SearchTitleMode.Both -> options.preferredTitleLanguages.ifEmpty { setOf("ru", "en") }
        }
        suspend fun localized(locale: String): CatalogItem? = try {
            withTimeoutOrNull(4_000) {
                graph.catalog.details(ref, locale).first { it.data != null || !it.loading }.data?.item
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        val russian = if (ru == null && "ru" in languages) async { localized("ru-RU") } else null
        val english = if (en == null && "en" in languages) async { localized("en-US") } else null
        val remoteRu = russian?.await()
        val remoteEn = english?.await()
        target.copy(
            originalTitle = original,
            russianTitle = ru ?: remoteRu?.title?.takeIf(russianScript::containsMatchIn).orEmpty(),
            englishTitle = en ?: remoteEn?.title.orEmpty(),
            aliases = aliases(current, ruCached, enCached, remoteRu, remoteEn)
                .distinctBy { it.title.lowercase(Locale.ROOT) to it.language }.take(48),
            imdbId = target.imdbId ?: current?.imdbId ?: remoteEn?.imdbId ?: remoteRu?.imdbId,
            seriesEndYear = target.seriesEndYear ?: current?.seriesEndYear ?: remoteRu?.seriesEndYear ?: remoteEn?.seriesEndYear,
        )
    }
}
