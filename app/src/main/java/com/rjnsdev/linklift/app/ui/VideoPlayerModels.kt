package com.rjnsdev.linklift.app.ui

import androidx.media3.common.TrackGroup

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
