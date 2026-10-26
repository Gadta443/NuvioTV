package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview

/**
 * Ray's browse tabs (as on their Mac): Home shows the banner, Continue Watching and its own rows (For You, live
 * channels, collections); Movies, TV Shows and Anime each show only their catalog rows, their own banner (from their
 * first rows) and their own Continue Watching. Row order and on/off still come from Homescreen settings.
 */
enum class HomeTab {
    Home,
    Movies,
    TvShows,
    Anime,
    Live,
}

/** Ray's personal recommendations addon (served by Nuvio Plus): its rows belong on Home, whatever their type. */
internal const val PersonalRecommendationsAddonId = "community.nuvioplus.foryou"

/** Its Top Picks fill Home's banner, whether or not their own row is switched on (see [withBannerCatalog]). */
internal const val PersonalBannerCatalogKey = "${PersonalRecommendationsAddonId}_movie_foryou-top"

/** Ray's build: the days window is there to stop imported shows piling up, so half-watched movies stay longer. */
internal const val MovieContinueWatchingDays = 180L

internal fun movieContinueWatchingCutoffEpochMs(cutoffEpochMs: Long?, nowEpochMs: Long): Long? =
    cutoffEpochMs?.let { minOf(it, nowEpochMs - MovieContinueWatchingDays * 24L * 60L * 60L * 1_000L) }

/** Ray's build: live TV channels have no resume position and never appear in Continue Watching. */
internal fun isContinueWatchingEligible(contentType: String?): Boolean =
    !contentType.equals("channel", ignoreCase = true)

private const val BrowseBannerRows = 2
private const val BannerItemLimit = 10

internal fun homeTabForCatalog(addonId: String, type: String, labels: List<String>): HomeTab {
    if (addonId == PersonalRecommendationsAddonId) return HomeTab.Home
    val normalizedType = type.trim().lowercase()
    if (normalizedType == "channel") return HomeTab.Live
    // Anime addons (Kitsu, MAL, AniList, ...) often publish plain movie / series catalogs, so names count too.
    val isAnime = normalizedType == "anime" ||
        (labels + addonId).any { label -> AnimeCatalogKeywords.any { label.contains(it, ignoreCase = true) } }
    return when {
        isAnime -> HomeTab.Anime
        normalizedType == "movie" -> HomeTab.Movies
        normalizedType == "series" -> HomeTab.TvShows
        else -> HomeTab.Home
    }
}

/** Watched items carry no catalog, so anime is recognised by the anime-database ids (kitsu:, mal:, ...) instead. */
internal fun homeTabForContent(type: String, contentId: String): HomeTab = when {
    type.equals("channel", ignoreCase = true) -> HomeTab.Live
    type.equals("anime", ignoreCase = true) ||
        AnimeContentIdPrefixes.any { contentId.startsWith(it, ignoreCase = true) } -> HomeTab.Anime
    type.equals("movie", ignoreCase = true) -> HomeTab.Movies
    type.equals("series", ignoreCase = true) -> HomeTab.TvShows
    else -> HomeTab.Home
}

internal val CatalogRow.homeTab: HomeTab
    get() = homeTabForCatalog(addonId, apiType, listOf(catalogId, catalogName, addonName))

private val HomeRow.homeTab: HomeTab
    get() = when (this) {
        is HomeRow.Catalog -> row.homeTab
        is HomeRow.PlaceholderCatalog -> homeTabForCatalog(addonId, apiType, listOf(catalogId, catalogName, addonName))
        is HomeRow.CollectionRow -> HomeTab.Home // hand-picked folders of mixed content
    }

private val ContinueWatchingItem.homeTab: HomeTab
    get() = when (this) {
        is ContinueWatchingItem.InProgress -> homeTabForContent(progress.contentType, progress.contentId)
        is ContinueWatchingItem.NextUp -> homeTabForContent(info.contentType, info.contentId)
    }

private fun CatalogRow.isBannerCatalog() =
    addonId == PersonalRecommendationsAddonId && catalogId == "foryou-top"

/** Hero sources for the TV: Home's banner is always For You's Top Picks, loaded even when its row is off. */
internal fun List<String>.withBannerCatalog(): List<String> =
    if (PersonalBannerCatalogKey in this) this else listOf(PersonalBannerCatalogKey) + this

/** Home as [tab] sees it: that tab's rows, banner and Continue Watching. */
internal fun HomeUiState.forTab(tab: HomeTab): HomeUiState {
    val homeRows = homeRows.filter { it.homeTab == tab }
    val catalogRows = catalogRows.filter { it.homeTab == tab && !(tab == HomeTab.Home && it.isBannerCatalog() && !it.shownOnHome(this)) }
    val banner = when (tab) {
        HomeTab.Home -> this.catalogRows.firstOrNull { it.isBannerCatalog() }?.items.orEmpty()
            .ifEmpty { catalogRows.firstOrNull { it.items.isNotEmpty() }?.items.orEmpty() }
        HomeTab.Live -> emptyList()
        else -> homeRows.filterIsInstance<HomeRow.Catalog>()
            .map { it.row.items }
            .filter { it.isNotEmpty() }
            .take(BrowseBannerRows)
            .interleaved()
    }.distinctBy { "${it.apiType}:${it.id}" }.take(BannerItemLimit)
    return copy(
        homeRows = homeRows,
        catalogRows = catalogRows,
        heroItems = if (tab == HomeTab.Live) emptyList() else banner.ifEmpty { if (tab == HomeTab.Home) heroItems else emptyList() },
        continueWatchingItems = if (tab == HomeTab.Live) emptyList() else continueWatchingItems.filter { it.homeTab != HomeTab.Live && (tab == HomeTab.Home || it.homeTab == tab) },
        upcomingItems = if (tab == HomeTab.Live) emptyList() else upcomingItems.filter { it.homeTab != HomeTab.Live && (tab == HomeTab.Home || it.homeTab == tab) },
    )
}

/** Top Picks may be loaded only for the banner; its row shows only when Homescreen settings have it on. */
private fun CatalogRow.shownOnHome(state: HomeUiState) =
    state.homeRows.any { it is HomeRow.Catalog && it.row.addonId == addonId && it.row.catalogId == catalogId }

private fun List<List<MetaPreview>>.interleaved(): List<MetaPreview> =
    (0 until (maxOfOrNull { it.size } ?: 0)).flatMap { index -> mapNotNull { it.getOrNull(index) } }

private val AnimeCatalogKeywords = listOf("anime", "kitsu", "anilist", "myanimelist", "crunchyroll")
private val AnimeContentIdPrefixes = listOf("kitsu:", "mal:", "anilist:", "anidb:")
