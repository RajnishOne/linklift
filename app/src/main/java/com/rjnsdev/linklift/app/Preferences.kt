package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.engine.download.*

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

const val linkLiftUserAgent = com.rjnsdev.linklift.engine.util.DEFAULT_USER_AGENT

internal val Context.linkLiftDataStore by preferencesDataStore(name = "linklift_preferences")

internal object PreferenceKeys {
    val wifiOnly = booleanPreferencesKey("wifi_only")
    val completionNotifications = booleanPreferencesKey("completion_notifications")
    val preferredQuality = stringPreferencesKey("preferred_quality")
    val preferredVideoFormat = stringPreferencesKey("preferred_video_format")
    val preferredAudioFormat = stringPreferencesKey("preferred_audio_format")
    val preferredAudioQuality = stringPreferencesKey("preferred_audio_quality")
    val enableOnlineVideoPreview = booleanPreferencesKey("enable_online_video_preview")
    val downloadIds = stringSetPreferencesKey("download_ids")
    val downloadSourceUrls = stringPreferencesKey("download_source_urls")
    val downloadSubfolders = stringPreferencesKey("download_subfolders")
    val downloadSubfolder = stringPreferencesKey("download_subfolder")
    val customSubfolders = stringSetPreferencesKey("custom_subfolders")
    val fileConflictBehavior = stringPreferencesKey("file_conflict_behavior")
    val downloadSubtitles = booleanPreferencesKey("download_subtitles")
    val downloadThumbnails = booleanPreferencesKey("download_thumbnails")
    val downloadDescriptions = booleanPreferencesKey("download_descriptions")
    val playlistItemLimit = stringPreferencesKey("playlist_item_limit")
    val numberPlaylistItems = booleanPreferencesKey("number_playlist_items")
    val usePlaylistSubfolder = booleanPreferencesKey("use_playlist_subfolder")
}

/** LinkLift saves into Download/LinkLift (engine apps each pass their own folder). */
val LinkLiftDownloadFolder = com.rjnsdev.linklift.engine.download.DownloadFolder("LinkLift")
