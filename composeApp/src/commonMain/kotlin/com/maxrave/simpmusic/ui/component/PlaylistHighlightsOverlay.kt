package com.maxrave.simpmusic.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.KeyboardDoubleArrowDown
import com.maxrave.simpmusic.ui.icon.KeyboardDoubleArrowUp
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.PlaylistAdd
import com.maxrave.simpmusic.ui.icon.Repeat
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.viewModel.UIEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val HIGHLIGHT_SNIPPET_MS = 25_000L
private const val SETTLE_DEBOUNCE_MS = 260L

/**
 * Full-screen vertical swipeable Highlights / Previews player for any local or online playlist.
 * Lets users quickly scroll/scrub through songs, auto-plays a 25s highlight snippet starting near
 * the chorus/hook, and jump straight into full playback or queue any track.
 */
@Composable
fun PlaylistHighlightsOverlay(
    playlistTitle: String,
    tracks: List<Track>,
    sharedViewModel: SharedViewModel,
    onPlayTrackFromStart: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onDismiss: () -> Unit,
    initialIndex: Int = 0,
) {
    if (tracks.isEmpty()) {
        onDismiss()
        return
    }

    val safeInitial = initialIndex.coerceIn(0, tracks.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial) { tracks.size }
    val thumbRowState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val nowPlayingState by sharedViewModel.nowPlayingState.collectAsStateWithLifecycle()
    val timeline by sharedViewModel.timeline.collectAsStateWithLifecycle()
    val controllerState by sharedViewModel.controllerState.collectAsStateWithLifecycle()
    val isPlaying = controllerState.isPlaying

    var loopSnippet by remember { mutableStateOf(false) }
    var lastTriggeredVideoId by remember { mutableStateOf<String?>(null) }
    var seekedVideoId by remember { mutableStateOf<String?>(null) }
    var snippetStartMs by remember { mutableStateOf(0L) }

    val currentTrack = tracks.getOrNull(pagerState.currentPage)

    // Keep bottom quick-jump thumbnail strip synced with the active pager page.
    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage in tracks.indices) {
            thumbRowState.animateScrollToItem(
                index = (pagerState.currentPage - 1).coerceAtLeast(0),
            )
        }
    }

    // Debounced auto-play when landing on a new track page.
    LaunchedEffect(pagerState.currentPage, tracks) {
        val track = tracks.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        delay(SETTLE_DEBOUNCE_MS)
        if (lastTriggeredVideoId != track.videoId) {
            lastTriggeredVideoId = track.videoId
            seekedVideoId = null
            snippetStartMs = 0L
            onPlayTrackFromStart(track)
        }
    }

    // Seek into the highlight hook (~30% of duration, capped at 25s..45s) once track duration is known.
    LaunchedEffect(timeline.total, nowPlayingState?.songEntity?.videoId, currentTrack?.videoId) {
        val track = currentTrack ?: return@LaunchedEffect
        val playingId = nowPlayingState?.songEntity?.videoId ?: return@LaunchedEffect
        if (playingId != track.videoId) return@LaunchedEffect
        if (seekedVideoId == track.videoId) return@LaunchedEffect
        val total = timeline.total
        if (total <= 0L) return@LaunchedEffect

        val targetStart =
            if (total > 50_000L) {
                (total * 30L / 100L).coerceIn(20_000L, (total - HIGHLIGHT_SNIPPET_MS).coerceAtLeast(20_000L))
            } else {
                0L
            }
        seekedVideoId = track.videoId
        snippetStartMs = targetStart
        if (targetStart > 0L) {
            val pct = ((targetStart.toFloat() / total.toFloat()) * 100f).coerceIn(0f, 95f)
            sharedViewModel.onUIEvent(UIEvent.UpdateProgress(pct))
        }
    }

    // Auto-advance or loop after HIGHLIGHT_SNIPPET_MS of preview playback.
    LaunchedEffect(timeline.current, timeline.total, seekedVideoId, loopSnippet, pagerState.currentPage) {
        val track = currentTrack ?: return@LaunchedEffect
        if (seekedVideoId != track.videoId) return@LaunchedEffect
        val total = timeline.total
        if (total <= 0L) return@LaunchedEffect
        val elapsedInSnippet = timeline.current - snippetStartMs
        val snippetLimit = minOf(HIGHLIGHT_SNIPPET_MS, (total - snippetStartMs).coerceAtLeast(5_000L))

        if (elapsedInSnippet >= snippetLimit) {
            if (loopSnippet) {
                val pct = ((snippetStartMs.toFloat() / total.toFloat()) * 100f).coerceIn(0f, 95f)
                sharedViewModel.onUIEvent(UIEvent.UpdateProgress(pct))
            } else if (pagerState.currentPage < tracks.lastIndex) {
                pagerState.animateScrollToPage(pagerState.currentPage + 1)
            } else {
                pagerState.animateScrollToPage(0)
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0B10),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Vertical swipeable song cards
            VerticalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
            ) { page ->
                val track = tracks[page]
                val thumbUrl = track.thumbnails?.lastOrNull()?.url
                val isCurrentTrackPlaying =
                    nowPlayingState?.songEntity?.videoId == track.videoId && isPlaying

                val snippetProgress =
                    if (nowPlayingState?.songEntity?.videoId == track.videoId &&
                        seekedVideoId == track.videoId &&
                        timeline.total > 0L
                    ) {
                        val elapsed = (timeline.current - snippetStartMs).coerceAtLeast(0L)
                        val limit = minOf(HIGHLIGHT_SNIPPET_MS, (timeline.total - snippetStartMs).coerceAtLeast(5_000L))
                        (elapsed.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }

                Box(modifier = Modifier.fillMaxSize()) {
                    // Blurred ambient artwork background
                    if (!thumbUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = thumbUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .blur(48.dp),
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors =
                                            listOf(
                                                Color.Black.copy(alpha = 0.65f),
                                                Color.Black.copy(alpha = 0.45f),
                                                Color.Black.copy(alpha = 0.88f),
                                            ),
                                    ),
                                ),
                    )

                    // Center card content
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.statusBars)
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .padding(horizontal = 24.dp)
                                .padding(top = 64.dp, bottom = 128.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(0.78f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        if (nowPlayingState?.songEntity?.videoId == track.videoId) {
                                            sharedViewModel.onUIEvent(UIEvent.PlayPause)
                                        } else {
                                            lastTriggeredVideoId = track.videoId
                                            seekedVideoId = null
                                            onPlayTrackFromStart(track)
                                        }
                                    },
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = thumbUrl,
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )

                            androidx.compose.animation.AnimatedVisibility(
                                visible = !isCurrentTrackPlaying,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.6f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = SimpIcons.PlayArrow,
                                        contentDescription = "Play preview",
                                        tint = Color.White,
                                        modifier = Modifier.size(36.dp),
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(22.dp))

                        Text(
                            text = track.title,
                            style = typo().titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = track.artists?.joinToString(", ") { it.name }.orEmpty(),
                            style = typo().bodyMedium,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // 25s highlight snippet progress bar
                        Column(
                            modifier = Modifier.fillMaxWidth(0.84f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            LinearProgressIndicator(
                                progress = { snippetProgress },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.White.copy(alpha = 0.22f),
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text =
                                    if (seekedVideoId == track.videoId && timeline.total > 0L) {
                                        "Highlight preview • ${formatMillis(timeline.current)} / ${formatMillis(timeline.total)}"
                                    } else {
                                        "Loading highlight..."
                                    },
                                style = typo().labelSmall,
                                color = Color.White.copy(alpha = 0.7f),
                            )
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        // Action buttons: Play Full, Queue, Loop
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = {
                                    onPlayTrackFromStart(track)
                                    sharedViewModel.onUIEvent(UIEvent.UpdateProgress(0f))
                                    onDismiss()
                                },
                                shape = CircleShape,
                                colors =
                                    ButtonDefaults.buttonColors(
                                        containerColor = Color.White,
                                        contentColor = Color.Black,
                                    ),
                            ) {
                                Icon(
                                    imageVector = SimpIcons.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Play Full", style = typo().labelLarge)
                            }

                            OutlinedButton(
                                onClick = { onAddToQueue(track) },
                                shape = CircleShape,
                                colors =
                                    ButtonDefaults.outlinedButtonColors(
                                        contentColor = Color.White,
                                    ),
                            ) {
                                Icon(
                                    imageVector = SimpIcons.PlaylistAdd,
                                    contentDescription = "Add to queue",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Queue", style = typo().labelMedium)
                            }

                            IconButton(
                                onClick = { loopSnippet = !loopSnippet },
                                modifier =
                                    Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (loopSnippet) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                            } else {
                                                Color.White.copy(alpha = 0.14f)
                                            },
                                        ),
                            ) {
                                Icon(
                                    imageVector = SimpIcons.Repeat,
                                    contentDescription = "Loop highlight",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Top bar: Playlist title + track counter + Close button
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Highlights • ${pagerState.currentPage + 1} / ${tracks.size}",
                        style = typo().labelLarge,
                        color = Color.White,
                    )
                    Text(
                        text = playlistTitle,
                        style = typo().bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        enabled = pagerState.currentPage > 0,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                            }
                        },
                        modifier =
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f)),
                    ) {
                        Icon(
                            imageVector = SimpIcons.KeyboardDoubleArrowUp,
                            contentDescription = "Previous song",
                            tint = Color.White.copy(alpha = if (pagerState.currentPage > 0) 1f else 0.35f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        enabled = pagerState.currentPage < tracks.lastIndex,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(tracks.lastIndex))
                            }
                        },
                        modifier =
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f)),
                    ) {
                        Icon(
                            imageVector = SimpIcons.KeyboardDoubleArrowDown,
                            contentDescription = "Next song",
                            tint = Color.White.copy(alpha = if (pagerState.currentPage < tracks.lastIndex) 1f else 0.35f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            if (isPlaying) {
                                sharedViewModel.onUIEvent(UIEvent.PlayPause)
                            }
                            onDismiss()
                        },
                        modifier =
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f)),
                    ) {
                        Icon(
                            imageVector = SimpIcons.Close,
                            contentDescription = "Close highlights",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Bottom quick-scroll thumbnail scrubber across all songs in the playlist
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Swipe up/down or tap a song below to jump",
                    style = typo().labelSmall,
                    color = Color.White.copy(alpha = 0.65f),
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    state = thumbRowState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(tracks) { index, item ->
                        val selected = index == pagerState.currentPage
                        val thumb = item.thumbnails?.lastOrNull()?.url
                        Column(
                            modifier =
                                Modifier
                                    .width(56.dp)
                                    .clickable {
                                        scope.launch {
                                            pagerState.animateScrollToPage(index)
                                        }
                                    },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(if (selected) 52.dp else 46.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .border(
                                            width = if (selected) 2.dp else 0.dp,
                                            color = if (selected) Color.White else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp),
                                        )
                                        .background(Color.White.copy(alpha = 0.1f)),
                            ) {
                                AsyncImage(
                                    model = thumb,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "${index + 1}",
                                style = typo().labelSmall,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.6f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatMillis(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val secStr = if (secs < 10L) "0$secs" else "$secs"
    return "$mins:$secStr"
}
