package com.maxrave.simpmusic.importer

import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifyPlaylistImporterTest {
    @Test
    fun extractsPlaylistIdFromShareLinksAndUris() {
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistImporter.extractSpotifyPlaylistId("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"),
        )
        assertEquals(
            "5ABHKGoOzxkaa28ttQV9sE",
            SpotifyPlaylistImporter.extractSpotifyPlaylistId("https://open.spotify.com/intl-en/playlist/5ABHKGoOzxkaa28ttQV9sE"),
        )
        assertEquals(
            "37i9dQZF1DX0XUsuxWHRQd",
            SpotifyPlaylistImporter.extractSpotifyPlaylistId("spotify:playlist:37i9dQZF1DX0XUsuxWHRQd"),
        )
        assertTrue(SpotifyPlaylistImporter.isShortSpotifyLink("https://spotify.link/abcDEF123"))
        assertNull(SpotifyPlaylistImporter.extractSpotifyPlaylistId("https://open.spotify.com/track/12345"))
        assertNull(SpotifyPlaylistImporter.extractSpotifyPlaylistId("https://example.com/playlist/12345"))
    }

    @Test
    fun parsesSpotifyEmbedNextDataHtml() {
        val html =
            """
            <html>
              <head><title>Spotify</title></head>
              <body>
                <script id="__NEXT_DATA__" type="application/json">
                {
                  "props": {
                    "pageProps": {
                      "state": {
                        "data": {
                          "entity": {
                            "name": "Late Night Chill",
                            "coverArt": {
                              "sources": [
                                {"url": "https://i.scdn.co/small.jpg", "width": 64},
                                {"url": "https://i.scdn.co/large.jpg", "width": 640}
                              ]
                            },
                            "trackList": [
                              {"title": "Tu Hai Kahan", "subtitle": "AUR", "duration": 263000},
                              {"title": "Jhol", "subtitle": "Maanu,\u00A0Annural Khalid", "duration": 265000}
                            ]
                          }
                        }
                      }
                    }
                  }
                }
                </script>
              </body>
            </html>
            """.trimIndent()

        val parsed = SpotifyPlaylistImporter().parseEmbedHtml("37i9dQZF1DXcBWIGoYBM5M", html)
        assertEquals("Late Night Chill", parsed.title)
        assertEquals("https://i.scdn.co/large.jpg", parsed.thumbnailUrl)
        assertEquals(2, parsed.tracks.size)
        assertEquals("Tu Hai Kahan", parsed.tracks[0].title)
        assertEquals("AUR", parsed.tracks[0].primaryArtist)
        assertEquals("Maanu", parsed.tracks[1].primaryArtist)
        assertEquals(263000L, parsed.tracks[0].durationMs)
    }

    @Test
    fun picksBestMatchingYouTubeCandidate() {
        val track = SpotifyTrackItem(title = "Tu Hai Kahan", artist = "AUR", durationMs = 263_000L)
        val wrongCover =
            SongsResult(
                album = null,
                artists = listOf(Artist(id = "a1", name = "Random Remix")),
                category = null,
                duration = null,
                durationSeconds = 320,
                feedbackTokens = null,
                isExplicit = false,
                resultType = "song",
                thumbnails = null,
                title = "Tu Hai Kahan (Slowed + Reverb)",
                videoId = "wrong1",
                videoType = null,
                year = "",
            )
        val exactMatch =
            SongsResult(
                album = null,
                artists = listOf(Artist(id = "a2", name = "AUR")),
                category = null,
                duration = null,
                durationSeconds = 263,
                feedbackTokens = null,
                isExplicit = false,
                resultType = "song",
                thumbnails = null,
                title = "Tu Hai Kahan",
                videoId = "exact1",
                videoType = null,
                year = "",
            )

        val picked = pickBestSongCandidate(track, listOf(wrongCover, exactMatch))
        assertEquals("exact1", picked?.videoId)
    }
}
