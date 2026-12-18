package com.maxrave.simpmusic.feed

import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.searchResult.songs.Artist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalFeedEngineTest {
    @Test
    fun preferencesTokenizeGenresMoodsAndCustomQueries() {
        val prefs =
            LocalFeedPreferences(
                selectedGenres = listOf("Lo-Fi & Chill", "Urdu / Sufi & Ghazals"),
                selectedMoods = listOf("Focus"),
                customQueries = listOf("Atif Aslam"),
            )
        assertFalse(prefs.isEmpty())
        val tokens = prefs.allTokens()
        assertTrue("lo-fi" in tokens)
        assertTrue("chill" in tokens)
        assertTrue("urdu" in tokens)
        assertTrue("sufi" in tokens)
        assertTrue("ghazals" in tokens)
        assertTrue("focus" in tokens)
        assertTrue("atif aslam" in tokens)
    }

    @Test
    fun rankYouTubeShelvesKeepsQuickPicksFirstAndPromotesMatches() {
        val quickPicks =
            HomeItem(
                contents = listOf(sampleSong("Random Track", "Someone")),
                title = "Quick picks",
            )
        val jazzShelf =
            HomeItem(
                contents = listOf(sampleSong("Blue Note", "Miles")),
                title = "Jazz Classics",
            )
        val loFiShelf =
            HomeItem(
                contents = listOf(sampleSong("Midnight Lo-Fi Study", "Chill Beats")),
                title = "Lo-Fi Focus",
            )

        val prefs =
            LocalFeedPreferences(
                selectedGenres = listOf("Lo-Fi & Chill"),
                selectedMoods = listOf("Focus"),
            )

        val ranked =
            LocalFeedEngine.rankShelvesForTest(
                shelves = listOf(quickPicks, jazzShelf, loFiShelf),
                prefs = prefs,
                quickPicksTitle = "Quick picks",
            )

        assertEquals(listOf("Quick picks", "Lo-Fi Focus", "Jazz Classics"), ranked.map { it.title })
    }

    private fun sampleSong(
        title: String,
        artist: String,
    ): Content =
        Content(
            album = null,
            artists = listOf(Artist(id = null, name = artist)),
            description = null,
            isExplicit = false,
            playlistId = null,
            browseId = null,
            thumbnails = emptyList(),
            title = title,
            videoId = "vid_$title",
            views = null,
        )
}
