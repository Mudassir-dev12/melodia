package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maxrave.domain.extension.now
import com.maxrave.simpmusic.feed.FeedPreferenceCatalog
import com.maxrave.simpmusic.feed.LocalFeedPreferences
import com.maxrave.simpmusic.ui.icon.Add
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.SimpIcons
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedPreferencesDialog(
    initialPreferences: LocalFeedPreferences?,
    onSave: (LocalFeedPreferences) -> Unit,
    onSkip: () -> Unit,
) {
    val selectedGenres =
        remember(initialPreferences) {
            mutableStateListOf<String>().apply {
                addAll(initialPreferences?.selectedGenres.orEmpty())
            }
        }
    val selectedMoods =
        remember(initialPreferences) {
            mutableStateListOf<String>().apply {
                addAll(initialPreferences?.selectedMoods.orEmpty())
            }
        }
    val customQueries =
        remember(initialPreferences) {
            mutableStateListOf<String>().apply {
                addAll(initialPreferences?.customQueries.orEmpty())
            }
        }
    var customInput by remember { mutableStateOf("") }

    fun addCustomTokens(raw: String) {
        raw
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() && customQueries.none { existing -> existing.equals(it, ignoreCase = true) } }
            .forEach { customQueries.add(it) }
    }

    AlertDialog(
        onDismissRequest = onSkip,
        title = {
            Text(
                text = "What songs do you want?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Pick your favorite genres, moods, artists, or songs. Melodia builds your feed and saves these preferences locally on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = customInput,
                    onValueChange = { customInput = it },
                    label = { Text("Artists or songs (optional)") },
                    placeholder = { Text("e.g. Arijit Singh, Atif Aslam, The Weeknd") },
                    singleLine = true,
                    trailingIcon = {
                        if (customInput.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    addCustomTokens(customInput)
                                    customInput = ""
                                },
                            ) {
                                Icon(SimpIcons.Add, contentDescription = "Add")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (customQueries.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        customQueries.forEach { item ->
                            FilterChip(
                                selected = true,
                                onClick = { customQueries.remove(item) },
                                label = { Text(item) },
                                trailingIcon = {
                                    Icon(
                                        imageVector = SimpIcons.Close,
                                        contentDescription = "Remove",
                                    )
                                },
                                colors =
                                    FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFFF01238),
                                        selectedLabelColor = Color.White,
                                        selectedTrailingIconColor = Color.White,
                                    ),
                            )
                        }
                    }
                }

                Text(
                    text = "Genres & Styles",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FeedPreferenceCatalog.genres.forEach { genre ->
                        val isSelected = genre in selectedGenres
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                if (isSelected) selectedGenres.remove(genre) else selectedGenres.add(genre)
                            },
                            label = { Text(genre) },
                            colors =
                                FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFF01238),
                                    selectedLabelColor = Color.White,
                                ),
                        )
                    }
                }

                Text(
                    text = "Moods",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FeedPreferenceCatalog.moods.forEach { mood ->
                        val isSelected = mood in selectedMoods
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                if (isSelected) selectedMoods.remove(mood) else selectedMoods.add(mood)
                            },
                            label = { Text(mood) },
                            colors =
                                FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFF01238),
                                    selectedLabelColor = Color.White,
                                ),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        },
        confirmButton = {
            Button(
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF01238),
                        contentColor = Color.White,
                    ),
                onClick = {
                    if (customInput.isNotBlank()) {
                        addCustomTokens(customInput)
                        customInput = ""
                    }
                    val prefs =
                        LocalFeedPreferences(
                            selectedGenres = selectedGenres.toList(),
                            selectedMoods = selectedMoods.toList(),
                            customQueries = customQueries.toList(),
                            updatedAtEpochMs = now().toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds(),
                        )
                    onSave(prefs)
                },
            ) {
                Text("Build My Feed", color = Color.White)
            }
        },
        dismissButton = {
            Row(modifier = Modifier.padding(end = 4.dp)) {
                TextButton(onClick = onSkip) {
                    Text("Skip")
                }
            }
        },
    )
}
