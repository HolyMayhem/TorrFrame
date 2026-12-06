package tv.torrframe.features.torrentsearch.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import tv.torrframe.AppGraph
import tv.torrframe.features.catalog.domain.CatalogItem
import tv.torrframe.features.catalog.domain.CatalogRef
import tv.torrframe.features.catalog.domain.CatalogType
import tv.torrserve.torrentsearch.model.*

/** Reuse TMDB's existing language cache only when a Russian query was requested. */
class TorrentSearchConfiguration(private val graph: AppGraph) {
    private val russianScript = Regex("\\p{IsCyrillic}")
    suspend fun options(): TorrentSearchOptions { graph.ready.await();return graph.settings.state.value.torrentSearch }
    suspend fun prepare(target: SearchTarget, options: TorrentSearchOptions): SearchTarget {
        val id = target.tmdbId ?: return target
        val ref = CatalogRef(id, if (target.type == MediaType.Movie) CatalogType.Movie else CatalogType.Tv)
        val language = if (graph.settings.state.value.uiLanguage == "ru") "ru-RU" else "en-US"
        val current = graph.catalog.cachedItem(ref, language)
        val russianAvailable = if (language == "ru-RU") current else graph.catalog.cachedItem(ref, "ru-RU")
        val original = target.originalTitle.ifBlank { current?.originalTitle.orEmpty().ifBlank { target.title } }
        fun aliases(vararg items: CatalogItem?) =
            (target.aliases + items.filterNotNull().flatMap { item -> item.aliases.map { SearchAlias(it.title, it.language) } })
                .distinctBy { it.title.lowercase(java.util.Locale.ROOT) }.take(48)
        val knownAliases = aliases(current, russianAvailable)
        val localized = when {
            options.titleMode == SearchTitleMode.Original -> null
            russianAvailable?.title?.let(russianScript::containsMatchIn) == true -> russianAvailable
            russianScript.containsMatchIn(target.title) || knownAliases.any { it.language == "ru" } -> null
            else -> try {
                withTimeoutOrNull(5_000) {
                    graph.catalog.details(ref, "ru-RU").mapNotNull { it.data?.item }.first()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            }
        }
        val localizedTitle = localized?.title?.takeIf(russianScript::containsMatchIn)
        return target.copy(
            title = localizedTitle ?: target.title, originalTitle = original,
            aliases = aliases(current, russianAvailable, localized),
            seriesEndYear = target.seriesEndYear ?: current?.seriesEndYear ?: localized?.seriesEndYear,
        )
    }
}
