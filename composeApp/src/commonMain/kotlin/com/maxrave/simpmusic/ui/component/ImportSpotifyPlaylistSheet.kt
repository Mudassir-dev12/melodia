package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SpotifyPlaylistImportState
import com.maxrave.simpmusic.viewModel.SpotifyPlaylistImportViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportSpotifyPlaylistSheet(
    onDismiss: () -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onPlaylistImported: () -> Unit = {},
    viewModel: SpotifyPlaylistImportViewModel = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var linkInput by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }

    fun closeSheet(resetState: Boolean) {
        if (resetState) {
            viewModel.reset()
        }
        coroutineScope.launch {
            sheetState.hide()
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { onDismiss() },
        sheetState = sheetState,
        containerColor = Color.Transparent,
        contentColor = Color.Transparent,
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = .5f),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        SheetSurface(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars)),
            ) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Card(
                            modifier =
                                Modifier
                                    .width(60.dp)
                                    .height(4.dp),
                            colors =
                                CardDefaults.cardColors().copy(
                                    containerColor = MaterialTheme.colorScheme.outline,
                                ),
                            shape = RoundedCornerShape(50),
                        ) {}
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                Text(
                    text = "Import Spotify Playlist",
                    style = typo().titleMedium,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Paste a public Spotify playlist share link to match and save its songs as a Melodia local playlist.",
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))

                when (val current = state) {
                    is SpotifyPlaylistImportState.Idle,
                    is SpotifyPlaylistImportState.Error,
                    -> {
                        OutlinedTextField(
                            value = linkInput,
                            onValueChange = { linkInput = it },
                            label = { Text("Spotify playlist link") },
                            placeholder = { Text("https://open.spotify.com/playlist/...") },
                            singleLine = true,
                            trailingIcon = {
                                TextButton(
                                    onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            linkInput = pasted.trim()
                                        }
                                    },
                                ) {
                                    Text("Paste")
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customName,
                            onValueChange = { customName = it },
                            label = { Text("Playlist name (optional)") },
                            placeholder = { Text("Uses Spotify title if empty") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (current is SpotifyPlaylistImportState.Error) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = current.message,
                                style = typo().bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            TextButton(onClick = { closeSheet(resetState = true) }) {
                                Text("Cancel")
                            }
                            Button(
                                enabled = linkInput.isNotBlank(),
                                onClick = {
                                    viewModel.importFromLink(
                                        link = linkInput,
                                        customTitle = customName,
                                    )
                                },
                            ) {
                                Text("Import")
                            }
                        }
                    }

                    is SpotifyPlaylistImportState.FetchingPlaylist -> {
                        Text(
                            text = "Loading Spotify playlist...",
                            style = typo().bodyMedium,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { closeSheet(resetState = false) }) {
                                Text("Hide")
                            }
                        }
                    }

                    is SpotifyPlaylistImportState.Importing -> {
                        Text(
                            text = "Importing \"${current.playlistTitle}\"",
                            style = typo().titleSmall,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Matching tracks: ${current.current} / ${current.total} (${current.matchedCount} added)",
                            style = typo().bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        val progress =
                            if (current.total > 0) {
                                (current.current.toFloat() / current.total.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { closeSheet(resetState = false) }) {
                                Text("Run in background")
                            }
                        }
                    }

                    is SpotifyPlaylistImportState.Success -> {
                        Text(
                            text = "Playlist Imported",
                            style = typo().titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Added ${current.matchedCount} of ${current.totalTracks} tracks to \"${current.playlistTitle}\".",
                            style = typo().bodyMedium,
                        )

                        if (current.unmatchedTracks.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Could not match ${current.unmatchedTracks.size} track(s):",
                                style = typo().labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 120.dp)
                                        .verticalScroll(rememberScrollState()),
                            ) {
                                current.unmatchedTracks.take(20).forEach { trackLabel ->
                                    Text(
                                        text = "• $trackLabel",
                                        style = typo().bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onPlaylistImported()
                                    closeSheet(resetState = true)
                                },
                            ) {
                                Text("Done")
                            }
                            Button(
                                onClick = {
                                    val id = current.playlistId
                                    onPlaylistImported()
                                    viewModel.reset()
                                    coroutineScope.launch {
                                        sheetState.hide()
                                        onDismiss()
                                        onOpenPlaylist(id)
                                    }
                                },
                            ) {
                                Text("Open Playlist")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                EndOfModalBottomSheet()
            }
        }
    }
}
