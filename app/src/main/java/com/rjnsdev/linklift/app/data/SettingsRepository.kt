package com.rjnsdev.linklift.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.rjnsdev.linklift.app.AudioQualityPreset
import com.rjnsdev.linklift.app.MergeDownloadService
import com.rjnsdev.linklift.app.PlaylistItemLimit
import com.rjnsdev.linklift.app.UserPreferences
import com.rjnsdev.linklift.app.PreferenceKeys
import com.rjnsdev.linklift.app.linkLiftDataStore
import com.rjnsdev.linklift.app.util.CookieHelper
import com.rjnsdev.linklift.engine.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** User settings in DataStore (#65). */
class SettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dataStore get() = appContext.linkLiftDataStore

    val settings: Flow<UserPreferences> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val subfolder = prefs[PreferenceKeys.downloadSubfolder].orEmpty()
            val customFolders = prefs[PreferenceKeys.customSubfolders].orEmpty()
            UserPreferences(
                wifiOnly = prefs[PreferenceKeys.wifiOnly] ?: false,
                completionNotifications = prefs[PreferenceKeys.completionNotifications] ?: true,
                preferredQuality = QualityPreset.fromStorageKey(prefs[PreferenceKeys.preferredQuality]),
                preferredVideoFormat = VideoFormatPreference.fromStorageKey(prefs[PreferenceKeys.preferredVideoFormat]),
                preferredAudioFormat = AudioFormatPreference.fromStorageKey(prefs[PreferenceKeys.preferredAudioFormat]),
                preferredAudioQuality = AudioQualityPreset.fromStorageKey(prefs[PreferenceKeys.preferredAudioQuality]),
                enableOnlineVideoPreview = prefs[PreferenceKeys.enableOnlineVideoPreview] ?: true,
                downloadLocation = downloadLocationLabel(subfolder),
                downloadSubfolder = subfolder,
                customSubfolders = customFolders,
                hasYouTubeCookies = CookieHelper.hasValidCookies(appContext),
                youtubeCookiesLastModified = CookieHelper.getCookiesLastModified(appContext),
                fileConflictBehavior = FileConflictBehavior.fromStorageKey(prefs[PreferenceKeys.fileConflictBehavior]),
                downloadSubtitles = prefs[PreferenceKeys.downloadSubtitles] ?: false,
                downloadThumbnails = prefs[PreferenceKeys.downloadThumbnails] ?: false,
                downloadDescriptions = prefs[PreferenceKeys.downloadDescriptions] ?: false,
                playlistItemLimit = PlaylistItemLimit.fromStorageKey(prefs[PreferenceKeys.playlistItemLimit]),
                numberPlaylistItems = prefs[PreferenceKeys.numberPlaylistItems] ?: false,
                usePlaylistSubfolder = prefs[PreferenceKeys.usePlaylistSubfolder] ?: true,
            )
        }
        // The mapping reads the cookie file (CookieHelper); keep it off the main thread.
        .flowOn(Dispatchers.IO)

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        dataStore.edit { it[key] = value }
    }

    suspend fun setWifiOnly(enabled: Boolean) = set(PreferenceKeys.wifiOnly, enabled)
    suspend fun setCompletionNotifications(enabled: Boolean) = set(PreferenceKeys.completionNotifications, enabled)
    suspend fun setPreferredQuality(preset: QualityPreset) = set(PreferenceKeys.preferredQuality, preset.storageKey)
    suspend fun setPreferredVideoFormat(format: VideoFormatPreference) = set(PreferenceKeys.preferredVideoFormat, format.storageKey)
    suspend fun setPreferredAudioFormat(format: AudioFormatPreference) = set(PreferenceKeys.preferredAudioFormat, format.storageKey)
    suspend fun setPreferredAudioQuality(quality: AudioQualityPreset) = set(PreferenceKeys.preferredAudioQuality, quality.storageKey)
    suspend fun setOnlineVideoPreview(enabled: Boolean) = set(PreferenceKeys.enableOnlineVideoPreview, enabled)
    suspend fun setFileConflictBehavior(behavior: FileConflictBehavior) = set(PreferenceKeys.fileConflictBehavior, behavior.storageKey)
    suspend fun setDownloadSubtitles(enabled: Boolean) = set(PreferenceKeys.downloadSubtitles, enabled)
    suspend fun setDownloadThumbnails(enabled: Boolean) = set(PreferenceKeys.downloadThumbnails, enabled)
    suspend fun setDownloadDescriptions(enabled: Boolean) = set(PreferenceKeys.downloadDescriptions, enabled)
    suspend fun setPlaylistItemLimit(limit: PlaylistItemLimit) = set(PreferenceKeys.playlistItemLimit, limit.storageKey)
    suspend fun setNumberPlaylistItems(enabled: Boolean) = set(PreferenceKeys.numberPlaylistItems, enabled)
    suspend fun setUsePlaylistSubfolder(enabled: Boolean) = set(PreferenceKeys.usePlaylistSubfolder, enabled)

    /** Sets the default subfolder ([clean] is already sanitized) and remembers it as a custom one. */
    suspend fun setDefaultSubfolder(clean: String) {
        dataStore.edit { prefs ->
            prefs[PreferenceKeys.downloadSubfolder] = clean
            if (clean.isNotBlank()) {
                val existing = prefs[PreferenceKeys.customSubfolders]?.toMutableSet() ?: mutableSetOf()
                existing.add(clean)
                prefs[PreferenceKeys.customSubfolders] = existing
            }
        }
    }

    suspend fun addCustomSubfolder(clean: String) {
        dataStore.edit { prefs ->
            val existing = prefs[PreferenceKeys.customSubfolders]?.toMutableSet() ?: mutableSetOf()
            existing.add(clean)
            prefs[PreferenceKeys.customSubfolders] = existing
        }
    }

    /** Removes a custom subfolder; if it was the default, the default goes back to the root. */
    suspend fun removeCustomSubfolder(clean: String) {
        dataStore.edit { prefs ->
            val existing = prefs[PreferenceKeys.customSubfolders]?.toMutableSet() ?: mutableSetOf()
            existing.remove(clean)
            prefs[PreferenceKeys.customSubfolders] = existing
            if (prefs[PreferenceKeys.downloadSubfolder] == clean) {
                prefs[PreferenceKeys.downloadSubfolder] = ""
            }
        }
    }
}

/** "Download/LinkLift" or "Download/LinkLift/<subfolder>" for display. */
internal fun downloadLocationLabel(subfolder: String?): String {
    val clean = MergeDownloadService.sanitizeSubfolder(subfolder)
    return if (clean.isBlank()) "Download/LinkLift" else "Download/LinkLift/$clean"
}
