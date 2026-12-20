package com.maxrave.simpmusic.feed

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.data.model.blocked.withoutBlocked
import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.Album
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.logger.Logger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object FeedPreferenceCatalog {
    val genres: List<String> =
        listOf(
            "Pop",
            "Hip-Hop & Rap",
            "Lo-Fi & Chill",
            "Bollywood / Hindi",
            "Punjabi",
            "Urdu / Sufi & Ghazals",
            "Rock & Indie",
            "R&B & Soul",
            "EDM & Electronic",
            "K-Pop",
            "Acoustic",
            "Classical & Instrumental",
            "Jazz",
            "Workout",
        )

    val moods: List<String> =
        listOf(
            "Chill",
            "Energetic",
            "Focus",
            "Romantic",
            "Sad",
            "Party",
        )
}

@Serializable
data class LocalFeedPreferences(
    val selectedGenres: List<String> = emptyList(),
    val selectedMoods: List<String> = emptyList(),
    val customQueries: List<String> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
) {
    fun isEmpty(): Boolean = selectedGenres.isEmpty() && selectedMoods.isEmpty() && customQueries.isEmpty()

    fun allTokens(): List<String> =
        (customQueries + selectedGenres + selectedMoods)
            .flatMap { it.split('/', '&', ',') }
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 }
            .distinct()
}

@Serializable
private data class CachedFeedItem(
    val title: String,
    val subtitle: String = "",
    val videoId: String? = null,
    val playlistId: String? = null,
    val browseId: String? = null,
    val thumbnailUrl: String = "",
    val artistNames: List<String> = emptyList(),
    val durationSeconds: Int? = null,
    val isExplicit: Boolean? = null,
    val views: String? = null,
)

@Serializable
private data class CachedFeedShelf(
    val title: String,
    val subtitle: String? = null,
    val items: List<CachedFeedItem>,
)

@Serializable
private data class CachedLocalFeed(
    val generatedAtEpochMs: Long = 0L,
    val shelves: List<CachedFeedShelf> = emptyList(),
)

/**
 * On-device personalized feed engine for Melodia.
 *
 * Stores user-selected song/artist/genre/mood preferences and the generated feed locally via
 * [DataStoreManager], combines explicit picks with local listening history ([SongRepository]),
 * fetches and scores candidates through [SearchRepository], and caches shelves locally for instant
 * startup and offline availability.
 */
class LocalFeedEngine(
    private val dataStoreManager: DataStoreManager,
    private val searchRepository: SearchRepository,
    private val songRepository: SongRepository,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    suspend fun loadPreferences(): LocalFeedPreferences? {
        val raw = dataStoreManager.getString(FEED_PREFS_KEY).first() ?: return null
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<LocalFeedPreferences>(raw) }.getOrNull()
    }

    suspend fun savePreferences(prefs: LocalFeedPreferences) {
        dataStoreManager.putString(FEED_PREFS_KEY, json.encodeToString(prefs))
        dataStoreManager.putString(FEED_ONBOARDING_DONE_KEY, "true")
    }

    suspend fun isOnboardingDone(): Boolean = dataStoreManager.getString(FEED_ONBOARDING_DONE_KEY).first() == "true"

    suspend fun markOnboardingSkipped() {
        dataStoreManager.putString(FEED_ONBOARDING_DONE_KEY, "true")
    }

    suspend fun loadCachedShelves(blocked: BlockedContent): List<HomeItem> {
        val raw = dataStoreManager.getString(FEED_CACHE_KEY).first() ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        val cached = runCatching { json.decodeFromString<CachedLocalFeed>(raw) }.getOrNull() ?: return emptyList()
        return cached.shelves.mapNotNull { shelf ->
            val contents = shelf.items.map { it.toHomeContent() }
            if (contents.isEmpty()) {
                null
            } else {
                HomeItem(
                    contents = contents,
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    itemsPerColumn = 1,
                )
            }
        }.withoutBlocked(blocked)
    }

    /**
     * Generates personalized [HomeItem] shelves from [prefs] and local listening signals, then
     * stores them locally on device.
     */
    suspend fun generateAndCacheFeed(
        prefs: LocalFeedPreferences,
        blocked: BlockedContent,
        nowMillis: Long,
    ): List<HomeItem> =
        coroutineScope {
            val likedSongs = runCatching { songRepository.getLikedSongs().first() }.getOrDefault(emptyList())
            val mostPlayed = runCatching { songRepository.getMostPlayedSongs().first() }.getOrDefault(emptyList())

            val affinityArtists =
                (likedSongs + mostPlayed)
                    .flatMap { it.artistName.orEmpty() }
                    .mapNotNull { it.trim().takeIf(String::isNotBlank) }
                    .groupingBy { it.lowercase() }
                    .eachCount()

            val seeds = buildSeedQueries(prefs, mostPlayed, likedSongs)
            if (seeds.isEmpty()) return@coroutineScope emptyList()

            val songRequests =
                seeds.map { seed ->
                    async {
                        val songs =
                            withTimeoutOrNull(8_000L) {
                                runCatching {
                                    searchRepository
                                        .getSearchDataSong(seed.query)
                                        .first { it is Resource.Success || it is Resource.Error }
                                        .data
                                        ?.toList()
                                        .orEmpty()
                                }.getOrDefault(emptyList())
                            }.orEmpty()
                        seed to songs
                    }
                }

            val playlistSeedQueries =
                (prefs.selectedGenres.take(2) + prefs.selectedMoods.take(1) + prefs.customQueries.take(1))
                    .map { "$it playlist" }
                    .ifEmpty { listOf("${seeds.first().query} playlist") }
                    .distinct()
                    .take(2)

            val playlistRequests =
                playlistSeedQueries.map { query ->
                    async {
                        withTimeoutOrNull(8_000L) {
                            runCatching {
                                searchRepository
                                    .getSearchDataPlaylist(query)
                                    .first { it is Resource.Success || it is Resource.Error }
                                    .data
                                    ?.toList()
                                    .orEmpty()
                            }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                }

            val songResultsBySeed = songRequests.awaitAll()
            val playlistCandidates = playlistRequests.awaitAll().flatten()

            val prefTokens = prefs.allTokens()
            val customLower = prefs.customQueries.map { it.lowercase() }

            // Score and rank songs with diversity cap per artist so no single artist dominates.
            val scoredSongs =
                songResultsBySeed
                    .flatMap { (seed, list) ->
                        list.mapIndexed { index, song ->
                            val titleLower = song.title.orEmpty().lowercase()
                            val artistsLower = song.artists.orEmpty().map { it.name.lowercase() }
                            var score = seed.weight + (1.5 / (1.0 + 0.15 * index))
                            customLower.forEach { custom ->
                                if (titleLower.contains(custom) || artistsLower.any { it.contains(custom) }) {
                                    score += 3.0
                                }
                            }
                            prefTokens.forEach { tok ->
                                if (titleLower.contains(tok) || artistsLower.any { it.contains(tok) }) {
                                    score += 1.5
                                }
                            }
                            artistsLower.forEach { art ->
                                val count = affinityArtists[art] ?: 0
                                if (count > 0) score += (count.coerceAtMost(5) * 0.45)
                            }
                            Triple(song, score, seed)
                        }
                    }
                    .sortedByDescending { it.second }

            val pickedSongs = mutableListOf<SongsResult>()
            val seenVideoIds = HashSet<String>()
            val artistCounts = HashMap<String, Int>()
            for ((song, _, _) in scoredSongs) {
                if (!seenVideoIds.add(song.videoId)) continue
                val primaryArtist = song.artists?.firstOrNull()?.name?.lowercase().orEmpty()
                if (primaryArtist.isNotEmpty()) {
                    val count = artistCounts[primaryArtist] ?: 0
                    if (count >= MAX_SONGS_PER_ARTIST) continue
                    artistCounts[primaryArtist] = count + 1
                }
                pickedSongs.add(song)
                if (pickedSongs.size >= 16) break
            }

            // Build top-seed focused shelf for variety.
            val spotlightSeed = songResultsBySeed.firstOrNull { it.second.isNotEmpty() }
            val spotlightSongs =
                spotlightSeed
                    ?.second
                    ?.filter { it.videoId !in pickedSongs.take(4).map { p -> p.videoId }.toSet() }
                    ?.distinctBy { it.videoId }
                    ?.take(12)
                    .orEmpty()

            // Deduplicate and filter online playlists (exclude podcasts).
            val pickedPlaylists =
                playlistCandidates
                    .filter { it.resultType != "Podcast" && it.browseId.isNotBlank() }
                    .distinctBy { it.browseId }
                    .take(12)

            val shelves = mutableListOf<HomeItem>()
            if (pickedSongs.isNotEmpty()) {
                shelves.add(
                    HomeItem(
                        contents = pickedSongs.map { it.toHomeContent() },
                        title = "Picked for You",
                        subtitle = buildSubtitle(prefs),
                        itemsPerColumn = 1,
                    ),
                )
            }
            if (pickedPlaylists.isNotEmpty()) {
                shelves.add(
                    HomeItem(
                        contents = pickedPlaylists.map { it.toHomeContent() },
                        title = "Playlists for Your Vibe",
                        subtitle = "Tailored on device",
                        itemsPerColumn = 1,
                    ),
                )
            }
            if (spotlightSeed != null && spotlightSongs.size >= 4) {
                shelves.add(
                    HomeItem(
                        contents = spotlightSongs.map { it.toHomeContent() },
                        title = "Because You Chose ${spotlightSeed.first.label}",
                        subtitle = "Melodia Feed",
                        itemsPerColumn = 1,
                    ),
                )
            }

            val filtered = shelves.withoutBlocked(blocked)
            persistCache(filtered, nowMillis)
            Logger.d("LocalFeedEngine", "Generated ${filtered.size} personalized shelves from ${seeds.size} seeds")
            filtered
        }

    /**
     * Re-ranks YouTube Home shelves so shelves matching [prefs] float higher while preserving
     * "Quick picks" at the top of the standard YouTube section.
     */
    fun rankYouTubeShelves(
        shelves: List<HomeItem>,
        prefs: LocalFeedPreferences?,
        quickPicksTitle: String,
    ): List<HomeItem> = rankShelvesForTest(shelves, prefs, quickPicksTitle)

    private suspend fun persistCache(
        shelves: List<HomeItem>,
        nowMillis: Long,
    ) {
        val cache =
            CachedLocalFeed(
                generatedAtEpochMs = nowMillis,
                shelves =
                    shelves.map { shelf ->
                        CachedFeedShelf(
                            title = shelf.title,
                            subtitle = shelf.subtitle,
                            items =
                                shelf.contents.mapNotNull { c ->
                                    c?.let {
                                        CachedFeedItem(
                                            title = it.title,
                                            subtitle = it.description.orEmpty(),
                                            videoId = it.videoId,
                                            playlistId = it.playlistId,
                                            browseId = it.browseId,
                                            thumbnailUrl = it.thumbnails.lastOrNull()?.url.orEmpty(),
                                            artistNames = it.artists?.map { a -> a.name }.orEmpty(),
                                            durationSeconds = it.durationSeconds,
                                            isExplicit = it.isExplicit,
                                            views = it.views,
                                        )
                                    }
                                },
                        )
                    },
            )
        runCatching {
            dataStoreManager.putString(FEED_CACHE_KEY, json.encodeToString(cache))
        }
    }

    private data class SeedQuery(
        val label: String,
        val query: String,
        val weight: Double,
    )

    private fun buildSeedQueries(
        prefs: LocalFeedPreferences,
        mostPlayed: List<SongEntity>,
        likedSongs: List<SongEntity>,
    ): List<SeedQuery> {
        val seeds = mutableListOf<SeedQuery>()
        prefs.customQueries.take(2).forEach { custom ->
            seeds.add(SeedQuery(label = custom, query = custom, weight = 3.0))
        }
        prefs.selectedGenres.take(2).forEach { genre ->
            val q = genre.replace("/", " ").replace("&", " ") + " songs"
            seeds.add(SeedQuery(label = genre, query = q, weight = 2.2))
        }
        prefs.selectedMoods.take(1).forEach { mood ->
            seeds.add(SeedQuery(label = mood, query = "$mood music hits", weight = 1.8))
        }
        val topLocalArtist =
            (mostPlayed + likedSongs)
                .flatMap { it.artistName.orEmpty() }
                .mapNotNull { it.trim().takeIf(String::isNotBlank) }
                .firstOrNull()
        if (topLocalArtist != null && seeds.size < 4 && seeds.none { it.label.equals(topLocalArtist, ignoreCase = true) }) {
            seeds.add(SeedQuery(label = topLocalArtist, query = topLocalArtist, weight = 1.5))
        }
        return seeds.distinctBy { it.query.lowercase() }.take(4)
    }

    private fun buildSubtitle(prefs: LocalFeedPreferences): String {
        val picks = (prefs.customQueries + prefs.selectedGenres + prefs.selectedMoods).take(3)
        return if (picks.isEmpty()) "Saved locally on this device" else picks.joinToString(" · ")
    }

    private fun SongsResult.toHomeContent(): Content =
        Content(
            album = album?.let { Album(id = it.id, name = it.name) },
            artists = artists?.map { Artist(id = it.id, name = it.name) },
            description = null,
            isExplicit = isExplicit,
            playlistId = null,
            browseId = null,
            thumbnails =
                thumbnails?.map {
                    // Normalize square thumbnail metadata so HomeContentCard draws square song cards.
                    if (it.width == 0 || it.height == 0) Thumbnail(height = 226, url = it.url, width = 226) else it
                } ?: emptyList(),
            title = title.orEmpty(),
            videoId = videoId,
            views = null,
            durationSeconds = durationSeconds,
            videoType = videoType,
        )

    private fun PlaylistsResult.toHomeContent(): Content =
        Content(
            album = null,
            artists = null,
            description = listOf(author, itemCount).filter { it.isNotBlank() }.joinToString(" • "),
            isExplicit = null,
            playlistId = browseId,
            browseId = browseId,
            thumbnails =
                thumbnails.map {
                    if (it.width == 0 || it.height == 0) Thumbnail(height = 226, url = it.url, width = 226) else it
                },
            title = title,
            videoId = null,
            views = null,
        )

    private fun CachedFeedItem.toHomeContent(): Content =
        Content(
            album = null,
            artists = artistNames.takeIf { it.isNotEmpty() }?.map { Artist(id = null, name = it) },
            description = subtitle.takeIf { it.isNotBlank() },
            isExplicit = isExplicit,
            playlistId = playlistId,
            browseId = browseId,
            thumbnails =
                if (thumbnailUrl.isNotBlank()) {
                    listOf(Thumbnail(height = 226, url = thumbnailUrl, width = 226))
                } else {
                    emptyList()
                },
            title = title,
            videoId = videoId,
            views = views,
            durationSeconds = durationSeconds,
        )

    companion object {
        const val FEED_PREFS_KEY = "melodia_local_feed_prefs_v1"
        const val FEED_ONBOARDING_DONE_KEY = "melodia_feed_onboarding_done"
        const val FEED_CACHE_KEY = "melodia_local_feed_cache_v1"
        private const val MAX_SONGS_PER_ARTIST = 2

        internal fun rankShelvesForTest(
            shelves: List<HomeItem>,
            prefs: LocalFeedPreferences?,
            quickPicksTitle: String,
        ): List<HomeItem> {
            if (prefs == null || prefs.isEmpty() || shelves.size <= 1) return shelves
            val tokens = prefs.allTokens()
            if (tokens.isEmpty()) return shelves
            val quickPicks = shelves.firstOrNull { it.title.equals(quickPicksTitle, ignoreCase = true) }
            val others =
                shelves
                    .filter { it !== quickPicks }
                    .sortedByDescending { shelf ->
                        var score = 0
                        val headerText = "${shelf.title} ${shelf.subtitle.orEmpty()}".lowercase()
                        tokens.forEach { tok -> if (headerText.contains(tok)) score += 4 }
                        shelf.contents.forEach { item ->
                            if (item != null) {
                                val itemText =
                                    buildString {
                                        append(item.title)
                                        append(' ')
                                        append(item.description.orEmpty())
                                        item.artists?.forEach {
                                            append(' ')
                                            append(it.name)
                                        }
                                    }.lowercase()
                                tokens.forEach { tok -> if (itemText.contains(tok)) score += 2 }
                            }
                        }
                        score
                    }
            return if (quickPicks != null) listOf(quickPicks) + others else others
        }
    }
}
