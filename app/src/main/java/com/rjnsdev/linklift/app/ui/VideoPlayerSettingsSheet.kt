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
    exoPlayer: ExoPlayer,
    playbackSpeed: Float,
    onPlaybackSpeedChange: (Float) -> Unit,
    resizeMode: Int,
    onResizeModeChange: (Int) -> Unit,
    isMuted: Boolean,
    onMutedChange: (Boolean) -> Unit,
    isLooping: Boolean,
    onLoopingChange: (Boolean) -> Unit,
    availableFormats: List<MediaFormat>,
    currentFormatId: String?,
    onFormatSelected: ((MediaFormat) -> Unit)?,
    availableSubtitles: List<SubtitleTrackOption>,
    selectedSubtitleIndex: Int,
    onSubtitleSelected: (Int) -> Unit,
    availableAudioTracks: List<AudioTrackOption>,
    selectedAudioIndex: Int,
    onAudioSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                IconButton(onClick = onDismiss) {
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
                    onClick = {
                        val pos = (exoPlayer.currentPosition - 10_000).coerceAtLeast(0)
                        exoPlayer.seekTo(pos)
                    }
                )

                // Mute / Unmute
                PlayerActionButton(
                    icon = if (isMuted) Icons.AutoMirrored.Rounded.VolumeMute else Icons.AutoMirrored.Rounded.VolumeUp,
                    label = if (isMuted) "Unmute" else "Mute",
                    isActive = isMuted,
                    onClick = { onMutedChange(!isMuted) }
                )

                // Repeat toggle
                PlayerActionButton(
                    icon = if (isLooping) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    label = if (isLooping) "Looping" else "Loop Off",
                    isActive = isLooping,
                    onClick = { onLoopingChange(!isLooping) }
                )

                // Fast Forward 10s
                PlayerActionButton(
                    icon = Icons.Rounded.FastForward,
                    label = "+10s",
                    onClick = {
                        val duration = exoPlayer.duration.coerceAtLeast(0)
                        val pos = (exoPlayer.currentPosition + 10_000).coerceAtMost(duration)
                        exoPlayer.seekTo(pos)
                    }
                )
            }

            // Playback Speed Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Playback Speed (${playbackSpeed}x)",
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
                            selected = playbackSpeed == speed,
                            onClick = { onPlaybackSpeedChange(speed) },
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
            if (availableFormats.isNotEmpty()) {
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
                        availableFormats.forEach { fmt ->
                            val label = fmt.label
                            val isSelected = fmt.formatId == currentFormatId
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    onFormatSelected?.invoke(fmt)
                                },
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
                            selected = resizeMode == option.mode,
                            onClick = { onResizeModeChange(option.mode) },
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
                if (availableSubtitles.isEmpty()) {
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
                            selected = selectedSubtitleIndex < 0,
                            onClick = {
                                onSubtitleSelected(-1)
                                updateSubtitleTrack(exoPlayer, null)
                            },
                            label = { Text("Off") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color.White,
                                selectedLabelColor = Color(0xFF0F0F0F),
                            ),
                        )
                        availableSubtitles.forEachIndexed { idx, sub ->
                            FilterChip(
                                selected = selectedSubtitleIndex == idx,
                                onClick = {
                                    onSubtitleSelected(idx)
                                    updateSubtitleTrack(exoPlayer, sub)
                                },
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
            if (availableAudioTracks.size > 1) {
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
                        availableAudioTracks.forEachIndexed { idx, audio ->
                            FilterChip(
                                selected = selectedAudioIndex == idx,
                                onClick = {
                                    onAudioSelected(idx)
                                    updateAudioTrack(exoPlayer, audio)
                                },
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
