package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong

@Serializable
enum class TrimMode {
    KEEP_SEGMENT,
    CUT_MIDDLE,
}

@Serializable
data class TrimRange(
    val startMs: Long,
    val endMs: Long,
    val mode: TrimMode = TrimMode.KEEP_SEGMENT,
)

/**
 * Stores per-playlist song trim ranges so a song can be trimmed/cut
 * inside a specific playlist without affecting the full song elsewhere.
 */
object PlaylistTrimManager {
    private val trimJson = Json { ignoreUnknownKeys = true }
    private val _trims = MutableStateFlow<Map<String, TrimRange>>(emptyMap())
    val trims: StateFlow<Map<String, TrimRange>> = _trims.asStateFlow()

    val activePlaylistId = MutableStateFlow<Long?>(null)

    private var boundDataStore: DataStoreManager? = null
    private var boundScope: CoroutineScope? = null

    fun bind(
        dataStoreManager: DataStoreManager,
        scope: CoroutineScope,
    ) {
        boundDataStore = dataStoreManager
        boundScope = scope
        scope.launch {
            val raw = dataStoreManager.playlistTrimsJson.first()
            if (raw.isNotBlank()) {
                runCatching { trimJson.decodeFromString<Map<String, TrimRange>>(raw) }
                    .onSuccess { loaded ->
                        _trims.update { current -> loaded + current }
                    }
            }
        }
    }

    private fun persist(map: Map<String, TrimRange>) {
        val ds = boundDataStore ?: return
        val scope = boundScope ?: return
        val encoded = runCatching { trimJson.encodeToString(map) }.getOrNull() ?: return
        scope.launch { ds.setPlaylistTrimsJson(encoded) }
    }

    private fun key(playlistId: Long, videoId: String): String = "$playlistId::$videoId"

    fun getTrim(playlistId: Long, videoId: String): TrimRange? = _trims.value[key(playlistId, videoId)]

    fun setTrim(playlistId: Long, videoId: String, range: TrimRange) {
        var snapshot: Map<String, TrimRange> = emptyMap()
        _trims.update { current ->
            (current + (key(playlistId, videoId) to range)).also { snapshot = it }
        }
        persist(snapshot)
    }

    fun clearTrim(playlistId: Long, videoId: String) {
        var snapshot: Map<String, TrimRange> = emptyMap()
        _trims.update { current ->
            (current - key(playlistId, videoId)).also { snapshot = it }
        }
        persist(snapshot)
    }

    fun trimsForPlaylist(playlistId: Long): Map<String, TrimRange> {
        val prefix = "$playlistId::"
        return _trims.value
            .filterKeys { it.startsWith(prefix) }
            .mapKeys { (k, _) -> k.removePrefix(prefix) }
    }

    fun replacePlaylistTrims(playlistId: Long, incoming: Map<String, TrimRange>) {
        val prefix = "$playlistId::"
        var snapshot: Map<String, TrimRange> = emptyMap()
        _trims.update { current ->
            val updated = current.filterKeys { !it.startsWith(prefix) }.toMutableMap()
            incoming.forEach { (videoId, range) ->
                updated[key(playlistId, videoId)] = range
            }
            updated.toMap().also { snapshot = it }
        }
        persist(snapshot)
    }

    fun mergePlaylistTrims(playlistId: Long, incoming: Map<String, TrimRange>) {
        if (incoming.isEmpty()) return
        var snapshot: Map<String, TrimRange> = emptyMap()
        _trims.update { current ->
            val updated = current.toMutableMap()
            incoming.forEach { (videoId, range) ->
                val k = key(playlistId, videoId)
                if (!updated.containsKey(k)) {
                    updated[k] = range
                }
            }
            updated.toMap().also { snapshot = it }
        }
        persist(snapshot)
    }

    fun getActiveTrim(videoId: String): TrimRange? {
        val pid = activePlaylistId.value ?: return null
        return getTrim(pid, videoId)
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "${min.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}"
}

@Composable
fun PlaylistSongTrimDialog(
    song: SongEntity,
    playlistId: Long,
    onDismiss: () -> Unit,
) {
    val totalMs = remember(song.videoId, song.durationSeconds) {
        ((song.durationSeconds ?: 180) * 1000L).coerceAtLeast(5_000L)
    }
    val existing = remember(playlistId, song.videoId) {
        PlaylistTrimManager.getTrim(playlistId, song.videoId)
    }
    var range by remember(playlistId, song.videoId) {
        val start = (existing?.startMs ?: 0L).coerceIn(0L, totalMs - 1000L)
        val end = (existing?.endMs ?: totalMs).coerceIn(start + 1000L, totalMs)
        mutableStateOf(start.toFloat()..end.toFloat())
    }

    var mode by remember(playlistId, song.videoId) {
        mutableStateOf(existing?.mode ?: TrimMode.KEEP_SEGMENT)
    }

    val startMs = range.start.roundToLong()
    val endMs = range.endInclusive.roundToLong()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = "Trim / Cut in Playlist",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = mode == TrimMode.KEEP_SEGMENT,
                        onClick = { mode = TrimMode.KEEP_SEGMENT },
                        label = { Text("Keep Segment") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    )
                    FilterChip(
                        selected = mode == TrimMode.CUT_MIDDLE,
                        onClick = { mode = TrimMode.CUT_MIDDLE },
                        label = { Text("Cut Middle") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Start: ${formatMs(startMs)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "End: ${formatMs(endMs)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                RangeSlider(
                    value = range,
                    onValueChange = { newRange ->
                        if (newRange.endInclusive - newRange.start >= 1000f) {
                            range = newRange
                        }
                    },
                    valueRange = 0f..totalMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = {
                                val next = (startMs - 1000L).coerceAtLeast(0L)
                                range = next.toFloat()..range.endInclusive
                            },
                        ) { Text("-1s") }
                        OutlinedButton(
                            onClick = {
                                val next = (startMs + 1000L).coerceAtMost(endMs - 1000L)
                                range = next.toFloat()..range.endInclusive
                            },
                        ) { Text("+1s") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = {
                                val next = (endMs - 1000L).coerceAtLeast(startMs + 1000L)
                                range = range.start..next.toFloat()
                            },
                        ) { Text("-1s") }
                        OutlinedButton(
                            onClick = {
                                val next = (endMs + 1000L).coerceAtMost(totalMs)
                                range = range.start..next.toFloat()
                            },
                        ) { Text("+1s") }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Only applies when playing from this playlist.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    PlaylistTrimManager.setTrim(playlistId, song.videoId, TrimRange(startMs, endMs, mode))
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF01238),
                    contentColor = Color.White,
                ),
            ) {
                Text("Save to Playlist", color = Color.White)
            }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(
                        onClick = {
                            PlaylistTrimManager.clearTrim(playlistId, song.videoId)
                            onDismiss()
                        },
                    ) {
                        Text("Reset")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
    )
}
