package tv.torrframe.features.catalog.domain

import kotlinx.coroutines.flow.Flow

interface CatalogRepository {
    fun season(ref: CatalogRef, number: Int, language: String): Flow<CatalogLoad<CatalogSeason>> =
        kotlinx.coroutines.flow.emptyFlow()
    suspend fun cachedSeason(ref: CatalogRef, number: Int, language: String): CatalogSeason? = null
    suspend fun cachedItem(ref: CatalogRef, language: String): CatalogItem? = null
    fun section(section: CatalogSection, language: String, page: Int = 1, force: Boolean = false): Flow<CatalogLoad<CatalogPage>>
    fun search(query: String, language: String, page: Int = 1, force: Boolean = false): Flow<CatalogLoad<CatalogPage>>
    fun details(ref: CatalogRef, language: String, force: Boolean = false): Flow<CatalogLoad<CatalogDetails>>
    fun related(ref: CatalogRef, source: CatalogRelatedSource, language: String, page: Int = 1, force: Boolean = false): Flow<CatalogLoad<CatalogPage>>
    fun discover(filter: CatalogFilter, type: CatalogType, language: String, page: Int = 1, force: Boolean = false): Flow<CatalogLoad<CatalogPage>>
}
