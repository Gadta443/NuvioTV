package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTabTest {

    @Test
    fun `half-watched movies get a 180-day window, never shorter than the shows' window`() {
        val day = 24L * 60L * 60L * 1_000L
        val now = 400L * day
        assertEquals(now - 180L * day, movieContinueWatchingCutoffEpochMs(now - 60L * day, now))
        assertEquals(now - 365L * day, movieContinueWatchingCutoffEpochMs(now - 365L * day, now))
        assertEquals(null, movieContinueWatchingCutoffEpochMs(null, now))
    }

    @Test
    fun `catalogs go to the tab of their type, anime by type or name, For You always on Home`() {
        assertEquals(HomeTab.Movies, homeTabForCatalog("com.nuvio.tmdb.catalogs", "movie", listOf("trending-movies")))
        assertEquals(HomeTab.TvShows, homeTabForCatalog("com.nuvio.tmdb.catalogs", "series", listOf("popular-series")))
        assertEquals(HomeTab.Anime, homeTabForCatalog("community.anime.kitsu", "series", listOf("kitsu-anime-trending")))
        assertEquals(HomeTab.Anime, homeTabForCatalog("community.nuvioplus", "movie", listOf("anime-movies", "Anime Movies")))
        assertEquals(HomeTab.Home, homeTabForCatalog(PersonalRecommendationsAddonId, "series", listOf("foryou-anime")))
        assertEquals(HomeTab.Home, homeTabForCatalog("live.channels", "tv", listOf("channels")))
        assertEquals(HomeTab.Live, homeTabForCatalog("community.iptv", "channel", listOf("iptv-channels")))
        assertEquals(HomeTab.Live, homeTabForCatalog("community.iptv", "channel", listOf("anime-live", "Anime Channels")))
    }

    @Test
    fun `watched items are placed by type, anime by its database id`() {
        assertEquals(HomeTab.Movies, homeTabForContent("movie", "tt0111161"))
        assertEquals(HomeTab.TvShows, homeTabForContent("series", "tt0903747"))
        assertEquals(HomeTab.Anime, homeTabForContent("series", "kitsu:1376"))
        assertEquals(HomeTab.Live, homeTabForContent("channel", "iptv:101"))
        assertEquals(HomeTab.Live, homeTabForContent("channel", "kitsu:1376"))
    }

    @Test
    fun `a browse tab shows only its rows, its own banner and its own continue watching`() {
        val movies = row("com.nuvio.tmdb.catalogs", "movie", "trending-movies", "tt1", "tt2")
        val shows = row("com.nuvio.tmdb.catalogs", "series", "popular-series", "tt3")
        val topPicks = row(PersonalRecommendationsAddonId, "movie", "foryou-top", "tt9")
        val week = row(PersonalRecommendationsAddonId, "movie", "foryou-week", "tt8")
        val channels = row("community.iptv", "channel", "live-channels", "ch1", "ch2")
        val state = HomeUiState(
            catalogRows = listOf(topPicks, week, movies, shows, channels),
            homeRows = listOf(week, movies, shows, channels).map { HomeRow.Catalog(it) }, // Top Picks' row is off
            heroItems = listOf(item("tt5")),
            continueWatchingItems = listOf(watching("movie", "tt1"), watching("series", "kitsu:7"), watching("channel", "ch1")),
        )

        val home = state.forTab(HomeTab.Home)
        assertEquals(listOf("foryou-week"), home.catalogRows.map { it.catalogId })
        assertEquals(listOf("tt9"), home.heroItems.map { it.id })
        assertEquals(2, home.continueWatchingItems.size)

        val movieTab = state.forTab(HomeTab.Movies)
        assertEquals(listOf("trending-movies"), movieTab.homeRows.map { (it as HomeRow.Catalog).row.catalogId })
        assertEquals(listOf("tt1", "tt2"), movieTab.heroItems.map { it.id })
        assertEquals(1, movieTab.continueWatchingItems.size)

        assertEquals(1, state.forTab(HomeTab.Anime).continueWatchingItems.size)
        assertEquals(emptyList<MetaPreview>(), state.forTab(HomeTab.Anime).heroItems)

        val liveTab = state.forTab(HomeTab.Live)
        assertEquals(listOf("live-channels"), liveTab.homeRows.map { (it as HomeRow.Catalog).row.catalogId })
        assertEquals(emptyList<MetaPreview>(), liveTab.heroItems)
        assertEquals(emptyList<ContinueWatchingItem>(), liveTab.continueWatchingItems)
    }

    @Test
    fun `a channel progress entry never becomes a continue watching item`() {
        val channelProgress = WatchProgress(
            contentId = "ch1",
            contentType = "channel",
            name = "Channel 1",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "ch1",
            season = null,
            episode = null,
            episodeTitle = null,
            position = 1_000,
            duration = 10_000,
            lastWatched = 1,
        )
        val movieProgress = WatchProgress(
            contentId = "tt1",
            contentType = "movie",
            name = "Movie 1",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "tt1",
            season = null,
            episode = null,
            episodeTitle = null,
            position = 1_000,
            duration = 10_000,
            lastWatched = 1,
        )
        assertEquals(false, isContinueWatchingEligible(channelProgress.contentType))
        assertEquals(false, isContinueWatchingEligible("channel"))
        assertEquals(false, isContinueWatchingEligible("CHANNEL"))
        assertEquals(true, isContinueWatchingEligible(movieProgress.contentType))
        assertEquals(true, isContinueWatchingEligible("movie"))
        assertEquals(true, isContinueWatchingEligible("series"))

        val state = HomeUiState(
            continueWatchingItems = listOf(
                ContinueWatchingItem.InProgress(channelProgress),
                ContinueWatchingItem.InProgress(movieProgress),
            ),
        )
        for (tab in HomeTab.values()) {
            val tabCw = state.forTab(tab).continueWatchingItems
            assertEquals(
                false,
                tabCw.any { item ->
                    when (item) {
                        is ContinueWatchingItem.InProgress -> item.progress.contentType.equals("channel", ignoreCase = true)
                        is ContinueWatchingItem.NextUp -> item.info.contentType.equals("channel", ignoreCase = true)
                    }
                }
            )
        }
    }

    private fun row(addonId: String, type: String, catalogId: String, vararg ids: String) = CatalogRow(
        addonId = addonId,
        addonName = addonId,
        addonBaseUrl = "https://example.com/$addonId",
        catalogId = catalogId,
        catalogName = catalogId,
        type = ContentType.fromString(type),
        items = ids.map(::item),
    )

    private fun item(id: String) = MetaPreview(
        id = id,
        type = ContentType.MOVIE,
        name = id,
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList(),
    )

    private fun watching(type: String, id: String) = ContinueWatchingItem.InProgress(
        WatchProgress(
            contentId = id,
            contentType = type,
            name = id,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = id,
            season = null,
            episode = null,
            episodeTitle = null,
            position = 1_000,
            duration = 10_000,
            lastWatched = 1,
        )
    )
}
