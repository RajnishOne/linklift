package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.engine.model.*

import android.os.Parcelable
import androidx.annotation.StringRes
import kotlinx.parcelize.Parcelize
import java.util.Locale

internal const val BATCH_MAX_ITEMS = 1000
internal const val BATCH_AUTO_SELECT_LIMIT = 50

enum class AppScreen {
    Home,
    Processing,
    Preview,
    Batch,
    Downloads,
    Settings,
}

enum class DownloadState {
    Queued,
    Downloading,
    Completed,
    Failed,
    Paused,
}

enum class PlaylistItemLimit(
    val storageKey: String,
    val label: String,
    val limit: Int,
) {
    Limit10(storageKey = "10", label = "10", limit = 10),
    Limit25(storageKey = "25", label = "25", limit = 25),
    Limit50(storageKey = "50", label = "50", limit = 50),
    Limit100(storageKey = "100", label = "100", limit = 100),
    Unlimited(storageKey = "unlimited", label = "Unlimited", limit = 0);

    companion object {
        fun fromStorageKey(key: String?): PlaylistItemLimit =
            entries.firstOrNull { it.storageKey == key } ?: Unlimited
    }
}

enum class AudioQualityPreset(
    val storageKey: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val descriptionRes: Int,
    val targetBitrateKbps: Int? = null,
    val mp3BitrateKbps: Int = 192,
) {
    // BestQuality stays at 192 kbps for MP3: it is the default preset, and MP3 conversion used a
    // fixed 192 kbps before presets existed, so existing users keep the same output.
    BestQuality(
        storageKey = "best_quality",
        labelRes = R.string.audio_quality_best_label,
        descriptionRes = R.string.audio_quality_best_desc,
        targetBitrateKbps = null,
        mp3BitrateKbps = 192,
    ),
    High(
        storageKey = "192k",
        labelRes = R.string.audio_quality_high_label,
        descriptionRes = R.string.audio_quality_high_desc,
        targetBitrateKbps = 192,
        mp3BitrateKbps = 192,
    ),
    Medium(
        storageKey = "128k",
        labelRes = R.string.audio_quality_medium_label,
        descriptionRes = R.string.audio_quality_medium_desc,
        targetBitrateKbps = 128,
        mp3BitrateKbps = 128,
    ),
    SmallestFile(
        storageKey = "smallest_file",
        labelRes = R.string.audio_quality_smallest_label,
        descriptionRes = R.string.audio_quality_smallest_desc,
        targetBitrateKbps = null,
        mp3BitrateKbps = 96,
    );

    companion object {
        fun fromStorageKey(key: String?): AudioQualityPreset =
            entries.firstOrNull { it.storageKey == key } ?: BestQuality
    }
}

data class UserPreferences(
    val wifiOnly: Boolean = false,
    val completionNotifications: Boolean = true,
    val preferredQuality: QualityPreset = QualityPreset.BestQuality,
    val preferredVideoFormat: VideoFormatPreference = VideoFormatPreference.Any,
    val preferredAudioFormat: AudioFormatPreference = AudioFormatPreference.Any,
    val preferredAudioQuality: AudioQualityPreset = AudioQualityPreset.BestQuality,
    val enableOnlineVideoPreview: Boolean = true,
    val downloadLocation: String = "Download/LinkLift",
    val downloadSubfolder: String = "",
    val customSubfolders: Set<String> = emptySet(),
    val hasYouTubeCookies: Boolean = false,
    val youtubeCookiesLastModified: Long = 0L,
    val fileConflictBehavior: FileConflictBehavior = FileConflictBehavior.Rename,
    val downloadSubtitles: Boolean = false,
    val downloadThumbnails: Boolean = false,
    val downloadDescriptions: Boolean = false,
    val playlistItemLimit: PlaylistItemLimit = PlaylistItemLimit.Unlimited,
    val numberPlaylistItems: Boolean = false,
    val usePlaylistSubfolder: Boolean = true,
) {
    val effectiveDownloadPath: String
        get() = if (downloadSubfolder.isBlank()) "Download/LinkLift" else "Download/LinkLift/${downloadSubfolder.trim().trim('/')}"
}

@Parcelize
data class MergeDownloadRequest(
    val jobId: String,
    val sourceUrl: String,
    val title: String,
    val description: String,
    val outputFileName: String,
    val mimeType: String,
    val videoUrl: String,
    val videoExt: String,
    val videoHeaders: Map<String, String> = emptyMap(),
    val videoSize: Long = 0L,
    val audioUrl: String,
    val audioExt: String,
    val audioHeaders: Map<String, String> = emptyMap(),
    val audioSize: Long = 0L,
    val subfolder: String? = null,
    val isPriority: Boolean = false,
    val conflictBehavior: String? = null,
    val subtitleUrl: String? = null,
    val subtitleExt: String? = null,
    val downloadSubtitles: Boolean = false,
    val thumbnailUrl: String? = null,
    val downloadThumbnails: Boolean = false,
    val videoDescription: String? = null,
    val downloadDescriptions: Boolean = false,
    val mp3BitrateKbps: Int = 192,
    val extractAudioOnly: Boolean = false,
    val formatId: String? = null,
    val videoHeight: Int? = null,
) : Parcelable

sealed interface DownloadId : Parcelable {
    @Parcelize
    data class System(val id: Long) : DownloadId {
        override fun toString(): String = id.toString()
    }

    @Parcelize
    data class Merge(val jobId: String) : DownloadId {
        override fun toString(): String = jobId
    }

    companion object {
        fun fromLong(value: Long): DownloadId = System(value)

        fun fromString(str: String): DownloadId {
            val longVal = str.toLongOrNull()
            return if (longVal != null && longVal > 0) System(longVal) else Merge(str)
        }
    }
}

data class DownloadEntry(
    val id: DownloadId,
    val title: String,
    val description: String,
    val mimeType: String?,
    val kind: MediaKind,
    val state: DownloadState,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val localUri: String?,
    val sourceUrl: String?,
    val updatedAt: Long,
    /** [DownloadManager.COLUMN_REASON] when state is [DownloadState.Failed]; otherwise null. */
    val dmFailureCode: Int? = null,
    val subfolder: String? = null,
) {
    constructor(
        id: Long,
        title: String,
        description: String,
        mimeType: String?,
        kind: MediaKind,
        state: DownloadState,
        progress: Float,
        downloadedBytes: Long,
        totalBytes: Long?,
        localUri: String?,
        sourceUrl: String?,
        updatedAt: Long,
        dmFailureCode: Int? = null,
        subfolder: String? = null,
    ) : this(
        id = DownloadId.System(id),
        title = title,
        description = description,
        mimeType = mimeType,
        kind = kind,
        state = state,
        progress = progress,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        localUri = localUri,
        sourceUrl = sourceUrl,
        updatedAt = updatedAt,
        dmFailureCode = dmFailureCode,
        subfolder = subfolder,
    )
}

data class BatchProgress(
    val total: Int,
    val processed: Int,
    val succeeded: Int,
    val failed: Int,
    val currentTitle: String? = null,
) {
    val isActive: Boolean get() = processed < total
}

data class LinkLiftUiState(
    val currentScreen: AppScreen = AppScreen.Home,
    val inputUrl: String = "",
    val preview: MediaPreview? = null,
    val selectedPreviewIndex: Int = 0,
    val selectedFormatIdsByItem: Map<Int, String> = emptyMap(),
    val showAudioOnly: Boolean = false,
    val selectedItemIndices: Set<Int> = emptySet(),
    val batch: LinkBatch? = null,
    val selectedBatchIndices: Set<Int> = emptySet(),
    val batchAudioOnly: Boolean = false,
    val batchNumberItems: Boolean = false,
    val batchUsePlaylistSubfolder: Boolean = true,
    val batchQualityPreset: QualityPreset? = null,
    val batchAudioFormat: AudioFormatPreference? = null,
    val batchAudioQuality: AudioQualityPreset? = null,
    val showBatchQualityDialog: Boolean = false,
    val showBatchAudioDialog: Boolean = false,
    val pendingBatchDownloadAfterQuality: Boolean = false,
    val batchProgress: BatchProgress? = null,
    val settings: UserPreferences = UserPreferences(),
    val targetSubfolder: String = "",
    val downloads: List<DownloadEntry> = emptyList(),
    val message: String? = null,
    val analysisStartedAt: Long? = null,
    val analysisLatencyMs: Long? = null,
    val downloadServiceAvailable: Boolean = true,
    val showYouTubeAuthPrompt: Boolean = false,
    val youTubeAuthPromptReason: String? = null,
    val isFromShare: Boolean = false,
    val retryingDownloadIds: Set<DownloadId> = emptySet(),
)

