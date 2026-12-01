package com.rjnsdev.linklift.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import com.rjnsdev.linklift.app.MediaFormat
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoPlayerSettingsSheet(
    state: VideoPlayerSettingsUiState,
    onEvent: (VideoPlayerSettingsEvent) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = { onEvent(VideoPlayerSettingsEvent.Dismiss) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LinkLiftCard,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Player Controls & Settings",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                )
                IconButton(onClick = { onEvent(VideoPlayerSettingsEvent.Dismiss) }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            // Quick playback actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Rewind 10s
                PlayerActionButton(
                    icon = Icons.Rounded.FastRewind,
                    label = "-10s",
                    onClick = { onEvent(VideoPlayerSettingsEvent.SeekRelative(-10_000L)) },
                )

                // Mute / Unmute
                PlayerActionButton(
                    icon = if (state.isMuted) Icons.AutoMirrored.Rounded.VolumeMute else Icons.AutoMirrored.Rounded.VolumeUp,
                    label = if (state.isMuted) "Unmute" else "Mute",
                    isActive = state.isMuted,
                    onClick = { onEvent(VideoPlayerSettingsEvent.MutedChange(!state.isMuted)) },
                )

                // Repeat toggle
                PlayerActionButton(
                    icon = if (state.isLooping) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    label = if (state.isLooping) "Looping" else "Loop Off",
                    isActive = state.isLooping,
                    onClick = { onEvent(VideoPlayerSettingsEvent.LoopingChange(!state.isLooping)) },
                )

                // Fast Forward 10s
                PlayerActionButton(
                    icon = Icons.Rounded.FastForward,
                    label = "+10s",
                    onClick = { onEvent(VideoPlayerSettingsEvent.SeekRelative(10_000L)) },
                )
            }

            // Playback Speed Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Playback Speed (${state.playbackSpeed}x)",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val speeds = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                    speeds.forEach { speed ->
                        FilterChip(
                            selected = state.playbackSpeed == speed,
                            onClick = { onEvent(VideoPlayerSettingsEvent.PlaybackSpeedChange(speed)) },
                            label = { Text("${speed}x") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color.White,
                                selectedLabelColor = Color(0xFF0F0F0F),
                            ),
                        )
                    }
                }
            }

            // Video Quality Selection
            if (state.availableFormats.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Video Quality",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.availableFormats.forEach { fmt ->
                            val label = fmt.label
                            val isSelected = fmt.formatId == state.currentFormatId
                            FilterChip(
                                selected = isSelected,
                                onClick = { onEvent(VideoPlayerSettingsEvent.FormatSelected(fmt)) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color.White,
                                    selectedLabelColor = Color(0xFF0F0F0F),
                                ),
                            )
                        }
                    }
                }
            }

            // Aspect Ratio / Scaling Mode
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Aspect Ratio Mode",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val modes = listOf(
                        ResizeModeOption(AspectRatioFrameLayout.RESIZE_MODE_FIT, "Fit"),
                        ResizeModeOption(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "Zoom"),
                        ResizeModeOption(AspectRatioFrameLayout.RESIZE_MODE_FILL, "Fill"),
                        ResizeModeOption(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH, "Fixed Width"),
                    )
                    modes.forEach { option ->
                        FilterChip(
                            selected = state.resizeMode == option.mode,
                            onClick = { onEvent(VideoPlayerSettingsEvent.ResizeModeChange(option.mode)) },
                            label = { Text(option.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color.White,
                                selectedLabelColor = Color(0xFF0F0F0F),
                            ),
                        )
                    }
                }
            }

            // Subtitle Track Selection
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Subtitles / Closed Captions",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                if (state.availableSubtitles.isEmpty()) {
                    Text(
                        text = "No subtitle tracks detected in media source.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )
                } else {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.selectedSubtitleIndex < 0,
                            onClick = { onEvent(VideoPlayerSettingsEvent.SubtitleSelected(-1)) },
                            label = { Text("Off") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color.White,
                                selectedLabelColor = Color(0xFF0F0F0F),
                            ),
                        )
                        state.availableSubtitles.forEachIndexed { idx, sub ->
                            FilterChip(
                                selected = state.selectedSubtitleIndex == idx,
                                onClick = { onEvent(VideoPlayerSettingsEvent.SubtitleSelected(idx)) },
                                label = { Text(sub.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color.White,
                                    selectedLabelColor = Color(0xFF0F0F0F),
                                ),
                            )
                        }
                    }
                }
            }

            // Audio Track Selection
            if (state.availableAudioTracks.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Audio Track",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.availableAudioTracks.forEachIndexed { idx, audio ->
                            FilterChip(
                                selected = state.selectedAudioIndex == idx,
                                onClick = { onEvent(VideoPlayerSettingsEvent.AudioSelected(idx)) },
                                label = { Text(audio.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color.White,
                                    selectedLabelColor = Color(0xFF0F0F0F),
                                ),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun PlayerActionButton(
    icon: ImageVector,
    label: String,
    isActive: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.clickable { onClick() },
    ) {
        Surface(
            shape = CircleShape,
            color = if (isActive) Color.White else LinkLiftCard,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (isActive) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
            ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) Color(0xFF0F0F0F) else Color.White,
                modifier = Modifier.padding(12.dp).size(24.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = LinkLiftTextSecondary,
        )
    }
}

internal fun updateSubtitleTrack(player: ExoPlayer, option: SubtitleTrackOption?) {
    val builder = player.trackSelectionParameters.buildUpon()
    if (option == null) {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
    } else {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(option.group, option.index))
    }
    player.trackSelectionParameters = builder.build()
}

internal fun updateAudioTrack(player: ExoPlayer, option: AudioTrackOption) {
    val builder = player.trackSelectionParameters.buildUpon()
    builder.setOverrideForType(TrackSelectionOverride(option.group, option.index))
    player.trackSelectionParameters = builder.build()
}
