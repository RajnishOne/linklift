@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.engine.model.*

import androidx.media3.common.TrackGroup
import androidx.media3.ui.AspectRatioFrameLayout
import com.rjnsdev.linklift.engine.model.MediaFormat

data class ResizeModeOption(
    val mode: Int,
    val label: String,
)

data class SubtitleTrackOption(
    val group: TrackGroup,
    val index: Int,
    val label: String,
    val language: String,
    val isSelected: Boolean,
)

data class AudioTrackOption(
    val group: TrackGroup,
    val index: Int,
    val label: String,
    val language: String,
    val isSelected: Boolean,
)

data class VideoPlayerSettingsUiState(
    val playbackSpeed: Float = 1.0f,
    val resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
    val isMuted: Boolean = false,
    val isLooping: Boolean = false,
    val availableFormats: List<MediaFormat> = emptyList(),
    val currentFormatId: String? = null,
    val availableSubtitles: List<SubtitleTrackOption> = emptyList(),
    val selectedSubtitleIndex: Int = -1,
    val availableAudioTracks: List<AudioTrackOption> = emptyList(),
    val selectedAudioIndex: Int = 0,
)

sealed interface VideoPlayerSettingsEvent {
    data class PlaybackSpeedChange(val speed: Float) : VideoPlayerSettingsEvent
    data class ResizeModeChange(val mode: Int) : VideoPlayerSettingsEvent
    data class MutedChange(val muted: Boolean) : VideoPlayerSettingsEvent
    data class LoopingChange(val looping: Boolean) : VideoPlayerSettingsEvent
    data class FormatSelected(val format: MediaFormat) : VideoPlayerSettingsEvent
    data class SubtitleSelected(val index: Int) : VideoPlayerSettingsEvent
    data class AudioSelected(val index: Int) : VideoPlayerSettingsEvent
    data class SeekRelative(val offsetMs: Long) : VideoPlayerSettingsEvent
    data object Dismiss : VideoPlayerSettingsEvent
}

