package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.engine.model.AudioFormatPreference
import com.rjnsdev.linklift.engine.model.FileConflictBehavior
import com.rjnsdev.linklift.app.AudioQualityPreset
import com.rjnsdev.linklift.app.PlaylistItemLimit
import com.rjnsdev.linklift.engine.model.QualityPreset
import com.rjnsdev.linklift.engine.model.VideoFormatPreference

sealed interface SettingsEvent {
    data class WifiOnlyChanged(val enabled: Boolean) : SettingsEvent
    data class NotificationsChanged(val enabled: Boolean) : SettingsEvent
    data class OnlineVideoPreviewChanged(val enabled: Boolean) : SettingsEvent
    data class PreferredPresetChanged(val preset: QualityPreset) : SettingsEvent
    data class PreferredVideoFormatChanged(val format: VideoFormatPreference) : SettingsEvent
    data class PreferredAudioFormatChanged(val format: AudioFormatPreference) : SettingsEvent
    data class PreferredAudioQualityChanged(val quality: AudioQualityPreset) : SettingsEvent
    data class FileConflictBehaviorChanged(val behavior: FileConflictBehavior) : SettingsEvent
    data class DownloadSubtitlesChanged(val enabled: Boolean) : SettingsEvent
    data class DownloadThumbnailsChanged(val enabled: Boolean) : SettingsEvent
    data class DownloadDescriptionsChanged(val enabled: Boolean) : SettingsEvent
    data class PlaylistItemLimitChanged(val limit: PlaylistItemLimit) : SettingsEvent
    data class NumberPlaylistItemsChanged(val enabled: Boolean) : SettingsEvent
    data class UsePlaylistSubfolderChanged(val enabled: Boolean) : SettingsEvent
    data object SignInYouTube : SettingsEvent
    data object ImportCookiesFile : SettingsEvent
    data object ImportCookiesClipboard : SettingsEvent
    data object ClearYouTubeCookies : SettingsEvent
    data class DefaultSubfolderChanged(val subfolder: String) : SettingsEvent
    data class CreateSubfolder(val name: String) : SettingsEvent
    data class DeleteSubfolder(val name: String) : SettingsEvent
}
