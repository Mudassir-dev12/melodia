package com.maxrave.simpmusic.importer

import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.ktorext.getEngine
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs

data class SpotifyTrackItem(
    val title: String,
    val artist: String,
    val durationMs: Long = 0L,
) {
    val primaryArtist: String
        get() = artist.substringBefore(",").trim()
}

data class SpotifyPlaylistData(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val tracks: List<SpotifyTrackItem>,
)

/**
 * Fetches public Spotify playlists from share links (without requiring Spotify login)
 * via Spotify's public embed page (`open.spotify.com/embed/playlist/{id}`) and matches
 * tracks against YouTube Music via [SearchRepository].
 */
class SpotifyPlaylistImporter(
    private val httpClient: HttpClient = defaultHttpClient(),
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    suspend fun fetchPlaylist(rawLink: String): Result<SpotifyPlaylistData> =
        runCatching {
            val trimmed = rawLink.trim()
            require(trimmed.isNotBlank()) { "Please paste a Spotify playlist link." }

            val resolvedLink =
                if (isShortSpotifyLink(trimmed)) {
                    resolveShortLink(trimmed)
                } else {
                    trimmed
                }

            val playlistId =
                extractSpotifyPlaylistId(resolvedLink)
                    ?: error("Invalid Spotify playlist link. Use a link like https://open.spotify.com/playlist/...")

            val embedUrl = "https://open.spotify.com/embed/playlist/$playlistId"
            val html =
                withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                    val response =
                        httpClient.get(embedUrl) {
                            header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                            header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
                        }
                    if (!response.status.isSuccess()) {
                        error("Could not load Spotify playlist (HTTP ${response.status.value}). Make sure the playlist is public.")
                    }
                    response.bodyAsText()
                } ?: error("Timed out while loading the Spotify playlist.")

            parseEmbedHtml(playlistId = playlistId, html = html)
        }

    private suspend fun resolveShortLink(shortUrl: String): String {
        val normalized =
            if (shortUrl.startsWith("http://", ignoreCase = true) || shortUrl.startsWith("https://", ignoreCase = true)) {
                shortUrl
            } else {
                "https://$shortUrl"
            }
        return withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            val response =
                httpClient.get(normalized) {
                    header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                }
            response.request.url.toString()
        } ?: normalized
    }

    internal fun parseEmbedHtml(
        playlistId: String,
        html: String,
    ): SpotifyPlaylistData {
        val jsonText =
            extractNextDataJson(html)
                ?: error("Could not read tracks from this Spotify playlist. Make sure the playlist is public.")
        val root = json.parseToJsonElement(jsonText).jsonObject
        val entity =
            findEntityObject(root)
                ?: error("Playlist data not found. Make sure the link points to a public Spotify playlist.")

        val title =
            entity["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: entity["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "Spotify Playlist"

        val thumbnailUrl = extractBestCoverUrl(entity)
        val rawTracks =
            entity["trackList"] as? JsonArray
                ?: error("No tracks found in this Spotify playlist.")

        val tracks =
            rawTracks.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val trackTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (trackTitle.isBlank()) return@mapNotNull null
                val artist =
                    obj["subtitle"]?.jsonPrimitive?.contentOrNull
                        ?.replace('\u00A0', ' ')
                        ?.trim()
                        .orEmpty()
                val durationMs = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                SpotifyTrackItem(
                    title = trackTitle,
                    artist = artist,
                    durationMs = durationMs,
                )
            }

        require(tracks.isNotEmpty()) {
            "This Spotify playlist has no playable tracks."
        }

        return SpotifyPlaylistData(
            id = playlistId,
            title = title,
            thumbnailUrl = thumbnailUrl,
            tracks = tracks,
        )
    }

    private fun extractNextDataJson(html: String): String? {
        val match = NEXT_DATA_REGEX.find(html) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun findEntityObject(root: JsonObject): JsonObject? {
        val props = root["props"]?.jsonObject ?: return null
        val pageProps = props["pageProps"]?.jsonObject ?: return null
        val state = pageProps["state"]?.jsonObject ?: return null
        val data = state["data"]?.jsonObject ?: return null
        return data["entity"]?.jsonObject
            ?: data["defaultState"]?.jsonObject?.get("entity")?.jsonObject
    }

    private fun extractBestCoverUrl(entity: JsonObject): String? {
        val sources =
            entity["coverArt"]?.jsonObject?.get("sources") as? JsonArray
                ?: entity["images"] as? JsonArray
                ?: return null
        return sources
            .mapNotNull { it as? JsonObject }
            .maxByOrNull { it["width"]?.jsonPrimitive?.intOrNull ?: 0 }
            ?.get("url")
            ?.jsonPrimitive
            ?.contentOrNull
    }

    companion object {
        private const val FETCH_TIMEOUT_MS = 15_000L
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        private val NEXT_DATA_REGEX =
            Regex("""<script\s+id="__NEXT_DATA__"\s+type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        private val PLAYLIST_URL_REGEX =
            Regex("""(?:https?://)?open\.spotify\.com/(?:intl-[a-zA-Z-]+/)?playlist/([a-zA-Z0-9]+)""")

        private val PLAYLIST_URI_REGEX =
            Regex("""spotify:playlist:([a-zA-Z0-9]+)""")

        private val SHORT_LINK_REGEX =
            Regex("""^(?:https?://)?(?:spotify\.link|spoti\.fi)/[a-zA-Z0-9]+""", RegexOption.IGNORE_CASE)

        fun isShortSpotifyLink(input: String): Boolean = SHORT_LINK_REGEX.containsMatchIn(input.trim())

        fun extractSpotifyPlaylistId(input: String): String? {
            val trimmed = input.trim()
            PLAYLIST_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            PLAYLIST_URI_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            return null
        }

        private fun defaultHttpClient(): HttpClient =
            HttpClient(getEngine()) {
                followRedirects = true
                expectSuccess = false
            }
    }
}

suspend fun matchSpotifyTrackOnYouTube(
    track: SpotifyTrackItem,
    searchRepository: SearchRepository,
): SongsResult? {
    val primaryQuery =
        if (track.primaryArtist.isNotBlank()) {
            "${track.title} ${track.primaryArtist}"
        } else {
            track.title
        }

    val candidates =
        searchSongs(primaryQuery, searchRepository).ifEmpty {
            if (primaryQuery != track.title) searchSongs(track.title, searchRepository) else emptyList()
        }

    if (candidates.isEmpty()) return null
    return pickBestSongCandidate(track, candidates)
}

private suspend fun searchSongs(
    query: String,
    searchRepository: SearchRepository,
): List<SongsResult> {
    val res =
        withTimeoutOrNull(10_000L) {
            searchRepository
                .getSearchDataSong(query)
                .firstOrNull()
        }
    return (res as? Resource.Success)?.data ?: emptyList()
}

internal fun pickBestSongCandidate(
    track: SpotifyTrackItem,
    candidates: List<SongsResult>,
): SongsResult? {
    if (candidates.isEmpty()) return null
    val targetTitle = normalizeForMatch(track.title)
    val targetArtist = normalizeForMatch(track.primaryArtist)
    val targetSec = (track.durationMs / 1000L).toInt()

    return candidates.maxByOrNull { candidate ->
        var score = 0
        val candTitle = normalizeForMatch(candidate.title.orEmpty())
        val candArtists =
            candidate.artists
                ?.joinToString(" ") { normalizeForMatch(it.name.orEmpty()) }
                .orEmpty()

        if (candTitle == targetTitle) {
            score += 60
        } else if (candTitle.contains(targetTitle) || targetTitle.contains(candTitle)) {
            score += 35
        }

        if (targetArtist.isNotBlank()) {
            if (candArtists.contains(targetArtist)) {
                score += 40
            } else {
                val artistWords = targetArtist.split(' ').filter { it.length > 2 }
                val matchedWords = artistWords.count { candArtists.contains(it) }
                score += matchedWords * 12
            }
        }

        val candSec = candidate.durationSeconds ?: 0
        if (targetSec > 0 && candSec > 0) {
            val diff = abs(targetSec - candSec)
            when {
                diff <= 3 -> score += 20
                diff <= 8 -> score += 10
                diff > 45 -> score -= 25
            }
        }

        score
    }
}

private fun normalizeForMatch(value: String): String =
    value
        .lowercase()
        .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
        .replace(Regex("""[^a-z0-9\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
