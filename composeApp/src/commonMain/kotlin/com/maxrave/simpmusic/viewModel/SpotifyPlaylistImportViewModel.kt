package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.extension.now
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.toTrack
import com.maxrave.simpmusic.importer.SpotifyPlaylistImporter
import com.maxrave.simpmusic.importer.matchSpotifyTrackOnYouTube
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SpotifyPlaylistImportState {
    data object Idle : SpotifyPlaylistImportState

    data object FetchingPlaylist : SpotifyPlaylistImportState

    data class Importing(
        val playlistTitle: String,
        val thumbnailUrl: String?,
        val current: Int,
        val total: Int,
        val matchedCount: Int,
    ) : SpotifyPlaylistImportState

    data class Success(
        val playlistId: Long,
        val playlistTitle: String,
        val matchedCount: Int,
        val totalTracks: Int,
        val unmatchedTracks: List<String>,
    ) : SpotifyPlaylistImportState

    data class Error(
        val message: String,
    ) : SpotifyPlaylistImportState
}

class SpotifyPlaylistImportViewModel(
    private val searchRepository: SearchRepository,
    private val localPlaylistRepository: LocalPlaylistRepository,
    private val importer: SpotifyPlaylistImporter = SpotifyPlaylistImporter(),
) : BaseViewModel() {
    private val _state: MutableStateFlow<SpotifyPlaylistImportState> =
        MutableStateFlow(SpotifyPlaylistImportState.Idle)
    val state: StateFlow<SpotifyPlaylistImportState> = _state.asStateFlow()

    private var importJob: Job? = null

    fun importFromLink(
        link: String,
        customTitle: String = "",
    ) {
        importJob?.cancel()
        importJob =
            viewModelScope.launch {
                _state.value = SpotifyPlaylistImportState.FetchingPlaylist

                val playlistResult =
                    withContext(Dispatchers.IO) {
                        importer.fetchPlaylist(link)
                    }

                val playlist =
                    playlistResult.getOrElse { error ->
                        _state.value =
                            SpotifyPlaylistImportState.Error(
                                error.message ?: "Failed to load Spotify playlist.",
                            )
                        return@launch
                    }

                val finalTitle = customTitle.trim().ifBlank { playlist.title }
                val total = playlist.tracks.size
                _state.value =
                    SpotifyPlaylistImportState.Importing(
                        playlistTitle = finalTitle,
                        thumbnailUrl = playlist.thumbnailUrl,
                        current = 0,
                        total = total,
                        matchedCount = 0,
                    )

                val newPlaylist =
                    LocalPlaylistEntity(
                        title = finalTitle,
                        thumbnail = playlist.thumbnailUrl,
                        inLibrary = now(),
                    )
                localPlaylistRepository
                    .insertLocalPlaylist(newPlaylist, successMessage = "Created")
                    .first { it !is LocalResource.Loading }

                val createdPlaylistId =
                    localPlaylistRepository
                        .getAllLocalPlaylists()
                        .first()
                        .filter { it.title == finalTitle }
                        .maxByOrNull { it.id }
                        ?.id

                if (createdPlaylistId == null) {
                    _state.value =
                        SpotifyPlaylistImportState.Error("Could not create local playlist in Melodia.")
                    return@launch
                }

                val addedVideoIds = mutableSetOf<String>()
                val unmatched = mutableListOf<String>()
                var matchedCount = 0

                playlist.tracks.forEachIndexed { index, track ->
                    val match =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                matchSpotifyTrackOnYouTube(track, searchRepository)
                            }.getOrNull()
                        }

                    if (match != null && addedVideoIds.add(match.videoId)) {
                        val songEntity = match.toTrack().toSongEntity()
                        localPlaylistRepository
                            .addTrackToLocalPlaylist(
                                id = createdPlaylistId,
                                song = songEntity,
                                successMessage = "Added",
                                updatedYtMessage = "Updated",
                                errorMessage = "Error",
                            ).first { it !is LocalResource.Loading }
                        matchedCount++
                    } else if (match == null) {
                        val label =
                            if (track.primaryArtist.isNotBlank()) {
                                "${track.title} - ${track.primaryArtist}"
                            } else {
                                track.title
                            }
                        unmatched.add(label)
                    }

                    _state.value =
                        SpotifyPlaylistImportState.Importing(
                            playlistTitle = finalTitle,
                            thumbnailUrl = playlist.thumbnailUrl,
                            current = index + 1,
                            total = total,
                            matchedCount = matchedCount,
                        )
                }

                _state.value =
                    SpotifyPlaylistImportState.Success(
                        playlistId = createdPlaylistId,
                        playlistTitle = finalTitle,
                        matchedCount = matchedCount,
                        totalTracks = total,
                        unmatchedTracks = unmatched,
                    )
            }
    }

    fun reset() {
        importJob?.cancel()
        importJob = null
        _state.value = SpotifyPlaylistImportState.Idle
    }
}
