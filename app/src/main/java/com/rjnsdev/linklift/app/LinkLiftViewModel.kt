package com.rjnsdev.linklift.app

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.app.ui.SettingsEvent
import com.rjnsdev.linklift.app.navigation.ScreenNavigator
import com.rjnsdev.linklift.app.data.AnalysisRepository
import com.rjnsdev.linklift.app.data.normalizedHost
import com.rjnsdev.linklift.app.data.SettingsRepository
import com.rjnsdev.linklift.app.data.DownloadRepository
import com.rjnsdev.linklift.app.data.downloadLocationLabel
import com.rjnsdev.linklift.engine.download.FileConflictResolver
import com.rjnsdev.linklift.engine.download.FileConflictResolution

import android.app.Application
import android.app.DownloadManager
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rjnsdev.linklift.app.util.CookieHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.rjnsdev.linklift.engine.util.buildSafeFileName
import com.rjnsdev.linklift.engine.util.chooseFormatForPreset
import com.rjnsdev.linklift.engine.util.PlannedOutput
import com.rjnsdev.linklift.engine.util.mergeOutputFileName
import com.rjnsdev.linklift.engine.util.planMergeOutput
import com.rjnsdev.linklift.engine.util.extractAllUrls
import com.rjnsdev.linklift.app.util.extractSubfolderFromUriString
import com.rjnsdev.linklift.app.util.findExistingBatchEntryFile
import com.rjnsdev.linklift.engine.util.isExplicitPlaylistUrl
import com.rjnsdev.linklift.engine.util.isSupportedMediaUrl
import com.rjnsdev.linklift.engine.util.isYouTubeAuthRequired
import com.rjnsdev.linklift.engine.util.isYouTubeUrl
import com.rjnsdev.linklift.engine.util.looksLikePlaylistUrl
import com.rjnsdev.linklift.engine.util.selectedPreviewItem
import com.rjnsdev.linklift.engine.util.shouldDownloadWithMergeService
import com.rjnsdev.linklift.engine.util.shouldRefreshUrlBeforeDownload
import com.rjnsdev.linklift.engine.util.stripPlaylistQuery

class LinkLiftViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val analysis = AnalysisRepository(appContext)
    private val settingsRepository = SettingsRepository(appContext)
    private val downloadRepository = DownloadRepository(appContext) { defaultDownloadLocation(it) }

    private var analysisJob: Job? = null
    /** Active batch-download coroutine that walks the selected playlist/bulk entries. */
    private var batchProcessingJob: Job? = null

    private val _uiState = MutableStateFlow(
        LinkLiftUiState(
            settings = UserPreferences(
                downloadLocation = defaultDownloadLocation(),
            ),
            downloadServiceAvailable = downloadRepository.isAvailable,
        )
    )
    val uiState: StateFlow<LinkLiftUiState> = _uiState.asStateFlow()

    private val navigator = ScreenNavigator()
    init {
        observePreferences()

        MergeJobStore.ensureLoaded(appContext)
        observeMergeJobs()
        if (!downloadRepository.isAvailable) {
            _uiState.update {
                it.copy(message = "Download service is unavailable on this device right now.")
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            downloadRepository.migrateLegacyStore()
            runCatching { refreshDownloads() }
            downloadRepository.runPollingLoop(
                hasActiveDownloads = ::hasActiveDownloads,
                isDownloadsVisible = { _uiState.value.currentScreen == AppScreen.Downloads },
                refresh = ::refreshDownloads,
            )
        }
    }

    private fun hasActiveDownloads(): Boolean {
        return DownloadRepository.hasActiveDownloads(_uiState.value.downloads, MergeJobStore.snapshot())
    }

    /** Called from the activity's onStart: resume polling and refresh right away (#55). */
    fun onAppForeground() {
        downloadRepository.setAppInForeground(true)
        // reconcileActiveJobs runs inside refreshDownloads, so it must also run on resume (#17).
        viewModelScope.launch(Dispatchers.IO) { runCatching { refreshDownloads() } }
    }

    /** Called from the activity's onStop: stop polling while nothing is visible (#55). */
    fun onAppBackground() {
        downloadRepository.setAppInForeground(false)
    }

    private fun observeMergeJobs() {
        viewModelScope.launch {
            MergeJobStore.jobs
                .distinctUntilChanged { old, new -> DownloadRepository.mergeJobsUiFingerprint(old) == DownloadRepository.mergeJobsUiFingerprint(new) }
                .collect { jobs ->
                    _uiState.update { current ->
                        val merged = DownloadRepository.mergeDownloadsList(
                            base = current.downloads.filter { it.id is DownloadId.System },
                            mergeJobs = jobs.values.toList(),
                            previous = current.downloads,
                        )
                        if (merged == current.downloads) current else current.copy(downloads = merged)
                    }
                    downloadRepository.wakePolling()
                }
        }
    }

    private var engineWarmUpRequested = false

    /**
     * Starts the Python/yt-dlp runtime in the background so the first analysis is faster (#57).
     * Called once the first frame is drawn; repeated calls are ignored.
     */
    fun warmUpEngine() {
        if (engineWarmUpRequested) return
        engineWarmUpRequested = true
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { analysis.warmUp() }
                .onSuccess { ms -> android.util.Log.i("LinkLiftPerf", "Python warm-up finished in ${ms}ms") }
                .onFailure { android.util.Log.w("LinkLiftPerf", "Python warm-up failed", it) }
        }
    }

    fun onUrlChanged(value: String) {
        _uiState.update { it.copy(inputUrl = value) }
    }

    private fun showToast(message: String) {
        viewModelScope.launch(Dispatchers.Main) {
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun canGoBack(): Boolean {
        return _uiState.value.currentScreen != AppScreen.Home || !navigator.isEmpty()
    }

    fun handleBackPress(): Boolean {
        when (_uiState.value.currentScreen) {
            AppScreen.Preview -> {
                backFromPreview()
                return true
            }
            AppScreen.Processing -> {
                cancelAnalysis()
                return true
            }
            AppScreen.Batch -> {
                if (_uiState.value.batchProgress?.isActive == true) {
                    cancelBatchProcessing()
                } else {
                    backFromBatch()
                }
                return true
            }
            AppScreen.Downloads, AppScreen.Settings -> {
                val targetScreen = navigator.pop()
                _uiState.update { it.copy(currentScreen = targetScreen) }
                return true
            }
            AppScreen.Home -> {
                return when (val result = navigator.backFromHome()) {
                    is ScreenNavigator.HomeBack.NavigateTo -> {
                        _uiState.update { it.copy(currentScreen = result.screen) }
                        true
                    }
                    ScreenNavigator.HomeBack.ShowExitHint -> {
                        showToast("Press back again to exit")
                        true
                    }
                    ScreenNavigator.HomeBack.Exit -> false
                }
            }
        }
    }

    fun handleNotificationNavigation(downloadId: DownloadId? = null) {
        openScreen(AppScreen.Downloads)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { refreshDownloads() }
        }
    }

    fun openScreen(screen: AppScreen) {
        if (!navigator.open(current = _uiState.value.currentScreen, target = screen)) return
        _uiState.update { it.copy(currentScreen = screen, isFromShare = false) }
        downloadRepository.wakePolling()
        if (screen == AppScreen.Downloads) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { refreshDownloads() }
            }
        }
    }

    fun backFromPreview() {
        val targetScreen = navigator.pop()
        _uiState.update {
            it.copy(
                currentScreen = targetScreen,
                preview = null,
                selectedPreviewIndex = 0,
                selectedItemIndices = emptySet(),
                isFromShare = false,
            )
        }
        downloadRepository.wakePolling()
    }

    fun backFromBatch() {
        if (uiState.value.batchProgress?.isActive == true) {
            _uiState.update { it.copy(message = "Wait for the batch to finish before going back.") }
            return
        }
        val targetScreen = navigator.pop()
        _uiState.update {
            it.copy(
                currentScreen = targetScreen,
                batch = null,
                selectedBatchIndices = emptySet(),
                batchProgress = null,
                batchQualityPreset = null,
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
                isFromShare = false,
            )
        }
        downloadRepository.wakePolling()
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    fun selectFormat(itemIndex: Int, formatId: String) {
        _uiState.update { state ->
            val preview = state.preview ?: return@update state
            val item = preview.items.getOrNull(itemIndex) ?: return@update state
            if (item.formats.none { it.formatId == formatId }) return@update state
            val updated = state.selectedFormatIdsByItem.toMutableMap()
            updated[itemIndex] = formatId
            state.copy(selectedFormatIdsByItem = updated)
        }
    }

    fun setAudioOnlyFilter(enabled: Boolean) {
        _uiState.update { state ->
            val preview = state.preview ?: return@update state.copy(showAudioOnly = enabled)
            val newSelections = preview.items.mapIndexed { index, item ->
                val available = if (enabled) {
                    item.formats.filter { it.isAudioOnly }
                } else {
                    item.formats.filter { !it.isAudioOnly }.ifEmpty { item.formats }
                }
                val current = state.selectedFormatIdsByItem[index]
                val selected = available.firstOrNull { it.formatId == current }
                    ?: chooseFormatForPreset(
                        formats = available,
                        preset = state.settings.preferredQuality,
                        videoPref = state.settings.preferredVideoFormat,
                        audioPref = state.settings.preferredAudioFormat,
                    )
                index to selected?.formatId
            }
            val filtered = newSelections.mapNotNull { (idx, id) -> id?.let { idx to it } }.toMap()
            state.copy(showAudioOnly = enabled, selectedFormatIdsByItem = filtered)
        }
    }

    fun selectPreviewItem(index: Int) {
        _uiState.update { state ->
            val preview = state.preview ?: return@update state
            val boundedIndex = index.coerceIn(0, preview.items.lastIndex.coerceAtLeast(0))
            state.copy(selectedPreviewIndex = boundedIndex)
        }
    }

    fun handleSharedText(sharedText: String?, isFromShare: Boolean = true): Boolean {
        val text = sharedText?.trim().orEmpty()
        if (text.isBlank()) return false

        val urls = extractAllUrls(text)
        if (urls.isEmpty()) {
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Home,
                    isFromShare = isFromShare,
                    message = "Couldn't find a link in what was shared.",
                )
            }
            return true
        }

        navigator.seedHomeForShare()

        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Home,
                isFromShare = isFromShare,
                inputUrl = if (urls.size == 1) urls.first() else urls.joinToString("\n"),
                message = if (urls.size > 1) {
                    "Received ${urls.size} links. Preparing your batch..."
                } else {
                    "Link received. Checking it now..."
                },
            )
        }
        analyzeInput(rawInput = if (urls.size == 1) urls.first() else urls.joinToString("\n"))
        return true
    }

    fun analyzeLink() {
        val rawInput = uiState.value.inputUrl.trim()
        if (rawInput.isBlank()) {
            _uiState.update { it.copy(message = "Paste a link to continue.") }
            return
        }
        analyzeInput(rawInput = rawInput)
    }

    private fun analyzeInput(rawInput: String) {
        val allUrls = extractAllUrls(rawInput)
        val urls = allUrls.filter { isSupportedMediaUrl(it) }

        navigator.pushOrigin(_uiState.value.currentScreen)

        when {
            allUrls.isEmpty() -> {
                _uiState.update {
                    it.copy(message = "No valid links found in what you pasted.")
                }
            }
            urls.isEmpty() -> {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Home,
                        message = "Only YouTube and Instagram links are supported."
                    )
                }
            }
            urls.size > 1 -> {
                presentBulkBatch(rawInput, urls)
            }
            looksLikePlaylistUrl(urls.first()) -> {
                resolveAsPlaylist(rawUrl = urls.first())
            }
            else -> {
                analyzeLink(rawUrl = urls.first())
            }
        }
    }

    private fun presentBulkBatch(rawInput: String, urls: List<String>) {
        val limit = uiState.value.settings.playlistItemLimit.limit
        val effectiveLimit = if (limit <= 0) BATCH_MAX_ITEMS else limit
        val cappedUrls = urls.take(effectiveLimit)
        val entries = cappedUrls.map { url ->
            LinkBatchEntry(
                sourceUrl = url,
                title = shortenUrlForDisplay(url),
                host = normalizedHost(url),
            )
        }
        val batch = LinkBatch(
            source = BatchSource.BulkPaste,
            sourceUrl = rawInput,
            label = "Bulk paste",
            title = "${entries.size} links pasted",
            entries = entries,
            totalCount = urls.size,
            returnedCount = entries.size,
            isTruncated = urls.size > entries.size,
        )
        showBatchPreview(batch)
    }

    private fun resolveAsPlaylist(rawUrl: String) {
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch(Dispatchers.IO) {
            val startedAt = SystemClock.elapsedRealtime()
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Processing,
                    message = null,
                    analysisStartedAt = startedAt,
                    analysisLatencyMs = null,
                )
            }

            try {
                val batch = analysis.resolvePlaylist(rawUrl, uiState.value.settings.playlistItemLimit.limit)
                ensureActive()
                val latency = SystemClock.elapsedRealtime() - startedAt
                if (batch == null) {
                    if (isExplicitPlaylistUrl(rawUrl)) {
                        val targetScreen = navigator.pop()
                        _uiState.update {
                            it.copy(
                                currentScreen = targetScreen,
                                analysisLatencyMs = null,
                                message = "Unable to read that playlist. Please check the link and try again.",
                            )
                        }
                        return@launch
                    }
                    val singleUrl = stripPlaylistQuery(rawUrl)
                    analyzeLink(rawUrl = singleUrl)
                    return@launch
                }
                val suggestedSubfolder = MergeDownloadService.sanitizeSubfolder(batch.title.ifBlank { batch.uploader })
                    .takeIf { it.isNotBlank() } ?: uiState.value.settings.downloadSubfolder
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Batch,
                        batch = batch,
                        selectedBatchIndices = defaultBatchSelection(batch),
                        batchProgress = null,
                        batchQualityPreset = null,
                        showBatchQualityDialog = false,
                        pendingBatchDownloadAfterQuality = false,
                        preview = null,
                        analysisLatencyMs = latency,
                        targetSubfolder = suggestedSubfolder,
                    )
                }
            } catch (cancellation: CancellationException) {
                // The UI state is reset by cancelAnalysis(); just bail.
                throw cancellation
            } catch (error: Throwable) {
                val needsYouTubeAuth = isYouTubeSignInNeeded(rawUrl, error.message)

                val targetScreen = navigator.pop()
                _uiState.update {
                    it.copy(
                        currentScreen = targetScreen,
                        analysisLatencyMs = null,
                        message = error.message ?: "Unable to read that playlist.",
                        showYouTubeAuthPrompt = needsYouTubeAuth,
                        youTubeAuthPromptReason = if (needsYouTubeAuth) {
                            "YouTube playlist extraction was blocked by bot protection. Sign in with YouTube or import cookies to proceed."
                        } else null,
                    )
                }
            }
        }
    }

    private fun showBatchPreview(batch: LinkBatch) {
        val suggestedSubfolder = MergeDownloadService.sanitizeSubfolder(batch.title.ifBlank { batch.uploader })
            .takeIf { it.isNotBlank() } ?: uiState.value.settings.downloadSubfolder
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Batch,
                batch = batch,
                selectedBatchIndices = defaultBatchSelection(batch),
                batchAudioOnly = false,
                batchProgress = null,
                preview = null,
                analysisStartedAt = null,
                analysisLatencyMs = null,
                targetSubfolder = suggestedSubfolder,
            )
        }
    }

    private fun defaultBatchSelection(batch: LinkBatch): Set<Int> {
        return if (batch.entries.size > BATCH_AUTO_SELECT_LIMIT) {
            emptySet()
        } else {
            batch.entries.indices.toSet()
        }
    }

    private fun analyzeLink(rawUrl: String) {
        if (!isSupportedMediaUrl(rawUrl)) {
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Home,
                    message = "Only YouTube and Instagram links are supported."
                )
            }
            return
        }

        analysisJob?.cancel()
        analysisJob = viewModelScope.launch(Dispatchers.IO) {
            val startedAt = SystemClock.elapsedRealtime()
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Processing,
                    message = null,
                    analysisStartedAt = startedAt,
                    analysisLatencyMs = null,
                )
            }

            try {
                val preview = analysis.resolve(rawUrl)
                ensureActive()
                val latency = SystemClock.elapsedRealtime() - startedAt
                android.util.Log.i("LinkLiftPerf", "Link analysis finished in ${latency}ms")
                _uiState.update { current ->
                    val preset = current.settings.preferredQuality
                    val videoPref = current.settings.preferredVideoFormat
                    val audioPref = current.settings.preferredAudioFormat
                    val initialSelections = preview.items.mapIndexedNotNull { index, item ->
                        chooseFormatForPreset(
                            formats = item.formats,
                            preset = preset,
                            videoPref = videoPref,
                            audioPref = audioPref,
                        )?.let { fmt ->
                            index to fmt.formatId
                        }
                    }.toMap()
                    current.copy(
                        currentScreen = AppScreen.Preview,
                        preview = preview,
                        selectedPreviewIndex = 0,
                        selectedItemIndices = preview.items.indices.toSet(),
                        selectedFormatIdsByItem = initialSelections,
                        showAudioOnly = false,
                        batch = null,
                        selectedBatchIndices = emptySet(),
                        batchProgress = null,
                        targetSubfolder = current.settings.downloadSubfolder,
                        analysisLatencyMs = latency,
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                val needsYouTubeAuth = isYouTubeSignInNeeded(rawUrl, error.message)

                val targetScreen = navigator.pop()
                _uiState.update {
                    it.copy(
                        currentScreen = targetScreen,
                        preview = null,
                        analysisLatencyMs = null,
                        message = error.message ?: "Unable to analyze that link.",
                        showYouTubeAuthPrompt = needsYouTubeAuth,
                        youTubeAuthPromptReason = if (needsYouTubeAuth) {
                            "YouTube requires authentication or session cookies to analyze and download this video without bot blocks."
                        } else null,
                    )
                }
            }
        }
    }

    /**
     * Cancel an in-flight link analysis (Processing screen). Safe to call when
     * no analysis is running. Resets the UI back to the Home screen. The
     * underlying yt-dlp / HTTP work may continue briefly on its IO thread
     * because Python calls aren't truly interruptible, but its result is
     * discarded and the user is unblocked immediately.
     */
    fun cancelAnalysis() {
        val job = analysisJob
        analysisJob = null
        job?.cancel()
        val targetScreen = navigator.pop()
        _uiState.update {
            it.copy(
                currentScreen = targetScreen,
                preview = null,
                analysisStartedAt = null,
                analysisLatencyMs = null,
                message = "Analysis cancelled.",
                isFromShare = false,
            )
        }
    }

    fun queueDownload() {
        val state = uiState.value
        val preview = state.preview ?: run {
            _uiState.update { it.copy(message = "Analyze a link before downloading.") }
            return
        }
        val activeIndex = state.selectedPreviewIndex
        val selectedItem = selectedPreviewItem(preview, activeIndex)
        val format = selectedItem.formats.firstOrNull { it.formatId == state.selectedFormatIdsByItem[activeIndex] }

        viewModelScope.launch(Dispatchers.IO) {
            val sourceUrl = preview.sourceUrl
            var refreshedFormat = format
            var refreshedItem = selectedItem

            if (shouldRefreshUrlBeforeDownload(sourceUrl)) {
                _uiState.update { it.copy(message = "Refreshing download link...") }
                val newPreview = runCatching {
                    analysis.resolve(sourceUrl)
                }.getOrNull()

                if (newPreview != null) {
                    val newItem = selectedPreviewItem(newPreview, activeIndex)
                    val newFormat = newItem.formats.firstOrNull { it.formatId == format?.formatId }
                        ?: newItem.formats.firstOrNull { it.label == format?.label }
                        ?: newItem.formats.firstOrNull()
                    if (newFormat != null) {
                        refreshedFormat = newFormat
                        refreshedItem = newItem
                    }
                }
            }

            val finalFormat = refreshedFormat
            val finalItem = refreshedItem

            val currentTarget = uiState.value.targetSubfolder.takeIf { it.isNotBlank() } ?: uiState.value.settings.downloadSubfolder
            val downloadLoc = defaultDownloadLocation(currentTarget)
            val useMergeService = finalFormat != null && shouldDownloadWithMergeService(
                format = finalFormat,
                sourceUrl = sourceUrl,
                audioPref = uiState.value.settings.preferredAudioFormat,
            )

            if (useMergeService) {
                enqueueMergeJob(
                    sourceUrl = sourceUrl,
                    item = finalItem,
                    format = finalFormat,
                    subfolder = currentTarget,
                )
                return@launch
            }

            val resolved = resolveItemForDownload(item = finalItem, formatId = finalFormat?.formatId)
            if (!downloadRepository.isAvailable) {
                _uiState.update { it.copy(message = "Download service is unavailable on this device.") }
                return@launch
            }

            val conflictPolicy = uiState.value.settings.fileConflictBehavior
            val resolution = FileConflictResolver.resolve(appContext, resolved.fileName, currentTarget, conflictPolicy, LinkLiftDownloadFolder)
            if (resolution is FileConflictResolution.Skip) {
                showToast(resolution.message)
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = "Skipped: ${resolved.fileName} already exists in $downloadLoc",
                        targetSubfolder = it.settings.downloadSubfolder,
                        isFromShare = false,
                    )
                }
                return@launch
            }

            val effectiveItem = if (resolution is FileConflictResolution.Proceed && resolution.fileName != resolved.fileName) {
                resolved.copy(fileName = resolution.fileName)
            } else {
                resolved
            }

            runCatching {
                enqueuePreviewItems(
                    sourceUrl = sourceUrl,
                    items = listOf(effectiveItem),
                    formats = listOf(finalFormat),
                    subfolder = currentTarget,
                )
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = "Download queued in $downloadLoc",
                        targetSubfolder = it.settings.downloadSubfolder,
                        isFromShare = false,
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(message = error.message ?: "Unable to start the download.")
                }
            }
        }
    }

    private fun enqueueMergeJob(
        sourceUrl: String,
        item: PreviewMediaItem,
        format: MediaFormat,
        subfolder: String? = null,
        isPriority: Boolean = false,
    ) {
        val audioFormat = format.mergeAudio // might be null
        val planned = planMergeOutput(format, uiState.value.settings.preferredAudioFormat)
        val isMp3Requested = planned.isMp3
        val outputMime = planned.mimeType
        val outputFileName = mergeOutputFileName(item, planned)
        val jobId = "merge-${System.currentTimeMillis()}-${(0..9999).random()}"
        val effectiveSubfolder = subfolder ?: uiState.value.targetSubfolder.takeIf { it.isNotBlank() } ?: uiState.value.settings.downloadSubfolder
        val downloadLoc = defaultDownloadLocation(effectiveSubfolder)

        val conflictPolicy = uiState.value.settings.fileConflictBehavior
        val resolution = FileConflictResolver.resolve(appContext, outputFileName, effectiveSubfolder, conflictPolicy, LinkLiftDownloadFolder)
        if (resolution is FileConflictResolution.Skip) {
            showToast(resolution.message)
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Downloads,
                    message = "Skipped: $outputFileName already exists in $downloadLoc",
                    targetSubfolder = it.settings.downloadSubfolder,
                    isFromShare = false,
                )
            }
            return
        }

        val effectiveOutputFileName = (resolution as? FileConflictResolution.Proceed)?.fileName ?: outputFileName
        val formatLabel = if (isMp3Requested) "MP3 audio" else format.label
        val videoUrl = if (format.isAudioOnly) "" else format.mediaUrl
        val audioUrl = audioFormat?.mediaUrl ?: (if (format.isAudioOnly) format.mediaUrl else "")

        val request = MergeDownloadRequest(
            jobId = jobId,
            sourceUrl = sourceUrl,
            title = item.title,
            description = formatLabel,
            outputFileName = effectiveOutputFileName,
            mimeType = outputMime,
            videoUrl = videoUrl,
            videoExt = format.ext,
            videoHeaders = format.httpHeaders,
            videoSize = if (format.isAudioOnly) 0L else (format.fileSizeBytes?.let {
                val audioSize = audioFormat?.fileSizeBytes ?: 0L
                if (audioSize > 0L && it > audioSize) it - audioSize else it
            } ?: 0L),
            audioUrl = audioUrl,
            audioExt = audioFormat?.ext ?: (if (format.isAudioOnly) format.ext else ""),
            audioHeaders = audioFormat?.httpHeaders ?: (if (format.isAudioOnly) format.httpHeaders else emptyMap()),
            audioSize = audioFormat?.fileSizeBytes ?: (if (format.isAudioOnly) (format.fileSizeBytes ?: 0L) else 0L),
            subfolder = effectiveSubfolder,
            isPriority = isPriority,
            conflictBehavior = uiState.value.settings.fileConflictBehavior.storageKey,
            subtitleUrl = item.subtitleUrl ?: format.subtitleUrl,
            subtitleExt = item.subtitleExt ?: format.subtitleExt,
            downloadSubtitles = uiState.value.settings.downloadSubtitles,
            thumbnailUrl = item.thumbnailUrl,
            downloadThumbnails = uiState.value.settings.downloadThumbnails,
            videoDescription = item.description,
            downloadDescriptions = uiState.value.settings.downloadDescriptions,
        )

        if (!hasPlayableMediaUrls(format)) {
            // Still goes through MergeDownloadService.enqueue(): with blank URLs it records the
            // job as Failed without starting the foreground service (b731694).
            MergeDownloadService.enqueue(
                context = appContext,
                request = request.copy(
                    videoUrl = "",
                    videoSize = 0L,
                    audioUrl = "",
                    audioExt = "",
                    audioHeaders = emptyMap(),
                    audioSize = 0L,
                    thumbnailUrl = null,
                    downloadThumbnails = false,
                    videoDescription = null,
                    downloadDescriptions = false,
                ),
            )
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Downloads,
                    message = "Cannot download: No playable media stream found.",
                    targetSubfolder = it.settings.downloadSubfolder,
                    isFromShare = false,
                )
            }
            return
        }

        MergeDownloadService.enqueue(context = appContext, request = request)

        val actionLabel = if (isMp3Requested && !format.ext.equals("mp3", ignoreCase = true)) {
            "Converting"
        } else if (format.requiresMerge) {
            "Merging"
        } else {
            "Downloading"
        }
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Downloads,
                message = "$actionLabel $formatLabel • saving to $downloadLoc",
                targetSubfolder = it.settings.downloadSubfolder,
                isFromShare = false,
            )
        }
    }

    fun queueAllDownloads() {
        val preview = uiState.value.preview ?: run {
            _uiState.update { it.copy(message = "Analyze a link before downloading.") }
            return
        }
        if (!downloadRepository.isAvailable) {
            _uiState.update { it.copy(message = "Download service is unavailable on this device.") }
            return
        }
        if (preview.items.size <= 1) {
            queueDownload()
            return
        }

        // Captured on the click; enqueueMergeJob resets targetSubfolder after the first item.
        val state = uiState.value
        val currentTarget = state.targetSubfolder.takeIf { it.isNotBlank() } ?: state.settings.downloadSubfolder
        // Conflict resolution queries MediaStore (up to 1000 queries per file for Rename), so the
        // whole fan-out runs on IO, as queueDownload() does (#45).
        viewModelScope.launch(Dispatchers.IO) {
            val downloadLoc = defaultDownloadLocation(currentTarget)
            val selectedIndices = state.selectedItemIndices
                .filter { it in preview.items.indices }
                .toSortedSet()
            val indices = if (selectedIndices.isEmpty()) preview.items.indices.toList() else selectedIndices.toList()

            data class StandardQueue(val item: PreviewMediaItem, val format: MediaFormat?)
            data class MergeQueue(val item: PreviewMediaItem, val format: MediaFormat)

            val standard = mutableListOf<StandardQueue>()
            val merges = mutableListOf<MergeQueue>()
            indices.forEach { idx ->
                val item = preview.items.getOrNull(idx) ?: return@forEach
                val formatId = state.selectedFormatIdsByItem[idx]
                val format = item.formats.firstOrNull { it.formatId == formatId }
                val useMerge = format != null && shouldDownloadWithMergeService(
                    format = format,
                    sourceUrl = preview.sourceUrl,
                    audioPref = state.settings.preferredAudioFormat,
                )
                if (useMerge) {
                    merges += MergeQueue(item, format)
                } else {
                    standard += StandardQueue(
                        item = resolveItemForDownload(item, formatId),
                        format = format,
                    )
                }
            }

            if (standard.isEmpty() && merges.isEmpty()) {
                _uiState.update { it.copy(message = "Select at least one item to download.") }
                return@launch
            }

            merges.forEach { (item, format) ->
                enqueueMergeJob(
                    sourceUrl = preview.sourceUrl,
                    item = item,
                    format = format,
                    subfolder = currentTarget,
                )
            }

            if (standard.isEmpty()) {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = "Merging ${merges.size} item${if (merges.size == 1) "" else "s"} • saving to $downloadLoc",
                        targetSubfolder = it.settings.downloadSubfolder,
                        isFromShare = false,
                    )
                }
                return@launch
            }

            runCatching {
                enqueuePreviewItems(
                    sourceUrl = preview.sourceUrl,
                    items = standard.map { it.item },
                    formats = standard.map { it.format },
                    subfolder = currentTarget,
                )
            }.onSuccess {
                val totalQueued = standard.size + merges.size
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = "$totalQueued download${if (totalQueued == 1) "" else "s"} queued in $downloadLoc",
                        targetSubfolder = it.settings.downloadSubfolder,
                        isFromShare = false,
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(message = error.message ?: "Unable to start all downloads.")
                }
            }
        }
    }

    fun toggleCarouselItem(index: Int) {
        _uiState.update { state ->
            val preview = state.preview ?: return@update state
            if (index !in preview.items.indices) return@update state
            val current = state.selectedItemIndices
            val updated = if (index in current) current - index else current + index
            state.copy(selectedItemIndices = updated)
        }
    }

    fun selectAllCarouselItems() {
        _uiState.update { state ->
            val preview = state.preview ?: return@update state
            state.copy(selectedItemIndices = preview.items.indices.toSet())
        }
    }

    fun clearCarouselSelection() {
        _uiState.update { it.copy(selectedItemIndices = emptySet()) }
    }

    fun toggleBatchEntry(index: Int) {
        _uiState.update { state ->
            val batch = state.batch ?: return@update state
            if (index !in batch.entries.indices) return@update state
            val current = state.selectedBatchIndices
            val updated = if (index in current) current - index else current + index
            state.copy(selectedBatchIndices = updated)
        }
    }

    fun selectAllBatchEntries() {
        _uiState.update { state ->
            val batch = state.batch ?: return@update state
            state.copy(selectedBatchIndices = batch.entries.indices.toSet())
        }
    }

    fun clearBatchSelection() {
        _uiState.update { it.copy(selectedBatchIndices = emptySet()) }
    }

    fun setBatchAudioOnly(enabled: Boolean) {
        _uiState.update { it.copy(batchAudioOnly = enabled) }
    }

    fun setBatchQualityPreset(preset: QualityPreset) {
        _uiState.update {
            it.copy(
                batchQualityPreset = preset,
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
            )
        }
    }

    fun openBatchQualityDialog(forPendingDownload: Boolean = false) {
        _uiState.update {
            it.copy(
                showBatchQualityDialog = true,
                pendingBatchDownloadAfterQuality = forPendingDownload,
            )
        }
    }

    fun dismissBatchQualityDialog() {
        _uiState.update {
            it.copy(
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
            )
        }
    }

    fun confirmBatchQualityAndDownload(preset: QualityPreset) {
        _uiState.update {
            it.copy(
                batchQualityPreset = preset,
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
            )
        }
        downloadSelectedBatchEntries()
    }

    fun cancelBatch() {
        // Tearing down the batch screen also stops any in-flight processing.
        batchProcessingJob?.cancel()
        batchProcessingJob = null
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Home,
                batch = null,
                selectedBatchIndices = emptySet(),
                batchProgress = null,
                batchQualityPreset = null,
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
                isFromShare = false,
            )
        }
    }

    /**
     * Stop walking a batch mid-flight. Already-queued downloads keep running
     * (they're owned by DownloadManager / MergeDownloadService). The Cancel
     * button on each download entry is the way to stop those individually.
     */
    fun cancelBatchProcessing() {
        val job = batchProcessingJob
        if (job?.isActive != true) {
            cancelBatch()
            return
        }
        job.cancel()
        batchProcessingJob = null
        val progress = _uiState.value.batchProgress
        val processed = progress?.processed ?: 0
        val total = progress?.total ?: 0
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Home,
                batch = null,
                selectedBatchIndices = emptySet(),
                batchProgress = null,
                batchQualityPreset = null,
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
                isFromShare = false,
                message = if (total > 0) {
                    "Batch cancelled after $processed of $total. Already-queued downloads continue."
                } else {
                    "Batch cancelled."
                },
            )
        }
    }

    fun downloadSelectedBatchEntries() {
        val state = uiState.value
        val batch = state.batch ?: run {
            _uiState.update { it.copy(message = "No batch ready to download.") }
            return
        }
        if (!downloadRepository.isAvailable) {
            _uiState.update { it.copy(message = "Download service is unavailable on this device.") }
            return
        }
        if (state.batchProgress?.isActive == true) {
            _uiState.update { it.copy(message = "Batch download is already in progress.") }
            return
        }

        val selectedEntries = state.selectedBatchIndices
            .sorted()
            .mapNotNull { batch.entries.getOrNull(it) }
        if (selectedEntries.isEmpty()) {
            _uiState.update { it.copy(message = "Select at least one item to download.") }
            return
        }

        if (!state.batchAudioOnly) {
            val effectivePreset = state.batchQualityPreset ?: state.settings.preferredQuality
            if (effectivePreset == QualityPreset.AskEveryTime) {
                _uiState.update {
                    it.copy(
                        showBatchQualityDialog = true,
                        pendingBatchDownloadAfterQuality = true,
                    )
                }
                return
            }
        }

        val batchFolder = state.targetSubfolder.takeIf { it.isNotBlank() } ?: state.settings.downloadSubfolder
        val batchLocation = defaultDownloadLocation(batchFolder)

        batchProcessingJob?.cancel()
        batchProcessingJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    batchProgress = BatchProgress(
                        total = selectedEntries.size,
                        processed = 0,
                        succeeded = 0,
                        failed = 0,
                        currentTitle = selectedEntries.firstOrNull()?.title,
                    ),
                )
            }

            var succeeded = 0
            var skipped = 0
            var failed = 0
            try {
                selectedEntries.forEachIndexed { index, entry ->
                    ensureActive()
                    val conflictPolicy = uiState.value.settings.fileConflictBehavior

                    // 1. Pre-check: skip resolution & download immediately if file already exists in target subfolder
                    if (conflictPolicy == FileConflictBehavior.Skip) {
                        val existingPreUri = findExistingBatchEntryFile(
                            context = appContext,
                            title = entry.title,
                            sourceUrl = entry.sourceUrl,
                            isAudioOnly = uiState.value.batchAudioOnly,
                            subfolder = batchFolder,
                        )
                        if (existingPreUri != null) {
                            skipped++
                            succeeded++
                            _uiState.update { current ->
                                val existing = current.batchProgress ?: BatchProgress(
                                    total = selectedEntries.size,
                                    processed = 0,
                                    succeeded = 0,
                                    failed = 0,
                                )
                                current.copy(
                                    batchProgress = existing.copy(
                                        processed = index + 1,
                                        succeeded = succeeded,
                                        failed = failed,
                                        currentTitle = "${entry.title} (already exists, skipped)",
                                    ),
                                )
                            }
                            return@forEachIndexed
                        }
                    }

                    _uiState.update { current ->
                        val existing = current.batchProgress ?: BatchProgress(
                            total = selectedEntries.size,
                            processed = 0,
                            succeeded = 0,
                            failed = 0,
                        )
                        current.copy(
                            batchProgress = existing.copy(
                                currentTitle = entry.title,
                            ),
                        )
                    }

                    val previewResult = runCatching {
                        analysis.resolve(entry.sourceUrl)
                    }.getOrNull()
                    ensureActive()

                    val enqueueOk = previewResult?.let { preview ->
                        val primary = preview.items.firstOrNull() ?: return@let null
                        val preset = if (uiState.value.batchAudioOnly) {
                            uiState.value.settings.preferredQuality
                        } else {
                            uiState.value.batchQualityPreset
                                ?: uiState.value.settings.preferredQuality.takeIf { it != QualityPreset.AskEveryTime }
                                ?: QualityPreset.BestQuality
                        }
                        val videoPref = uiState.value.settings.preferredVideoFormat
                        val audioPref = uiState.value.settings.preferredAudioFormat
                        val preferAudioOnly = uiState.value.batchAudioOnly
                        val chosen = chooseFormatForPreset(
                            formats = primary.formats,
                            preset = preset,
                            videoPref = videoPref,
                            audioPref = audioPref,
                            preferAudioOnly = preferAudioOnly,
                        )

                        // 2. Post-resolve check: predict the exact output name. Uses the same
                        // planning as enqueueMergeJob so the prediction can't drift from it (#64).
                        val planned = if (chosen != null) {
                            planMergeOutput(chosen, audioPref)
                        } else if (preferAudioOnly) {
                            val mp3 = audioPref == AudioFormatPreference.Mp3
                            PlannedOutput(if (mp3) "mp3" else "m4a", if (mp3) "audio/mpeg" else "audio/mp4", mp3)
                        } else {
                            PlannedOutput("mp4", "video/mp4", false)
                        }
                        val outputFileName = mergeOutputFileName(primary, planned)
                        val resolution = FileConflictResolver.resolve(appContext, outputFileName, batchFolder, conflictPolicy, LinkLiftDownloadFolder)
                        if (resolution is FileConflictResolution.Skip) {
                            skipped++
                            return@let true // Treated as handled without enqueuing
                        }

                        val useMergeService = chosen != null && shouldDownloadWithMergeService(
                            format = chosen,
                            sourceUrl = entry.sourceUrl,
                            audioPref = audioPref,
                        )
                        if (useMergeService) {
                            runCatching {
                                enqueueMergeJob(
                                    sourceUrl = entry.sourceUrl,
                                    item = primary,
                                    format = chosen,
                                    subfolder = batchFolder,
                                )
                            }.isSuccess
                        } else {
                            val resolved = resolveItemForDownload(primary, chosen?.formatId)
                            runCatching {
                                enqueuePreviewItems(
                                    sourceUrl = entry.sourceUrl,
                                    items = listOf(resolved),
                                    formats = listOf(chosen),
                                    subfolder = batchFolder,
                                )
                            }.isSuccess
                        }
                    } ?: false

                    if (enqueueOk) succeeded++ else failed++

                    _uiState.update { current ->
                        val existing = current.batchProgress ?: BatchProgress(
                            total = selectedEntries.size,
                            processed = 0,
                            succeeded = 0,
                            failed = 0,
                        )
                        current.copy(
                            batchProgress = existing.copy(
                                processed = index + 1,
                                succeeded = succeeded,
                                failed = failed,
                                currentTitle = entry.title,
                            ),
                        )
                    }
                }
            } catch (cancellation: CancellationException) {
                // cancelBatchProcessing() already cleared batchProgress/batch
                // and surfaced a snackbar message — just bail.
                throw cancellation
            }

            batchProcessingJob = null
            val batchMsg = buildString {
                val queued = (succeeded - skipped).coerceAtLeast(0)
                append("Queued $queued of ${selectedEntries.size}")
                if (skipped > 0) append(" • $skipped skipped (already exist)")
                if (failed > 0) append(" • $failed failed")
                append(" • Saved to $batchLocation")
            }
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Downloads,
                    batchProgress = null,
                    batch = null,
                    selectedBatchIndices = emptySet(),
                    batchQualityPreset = null,
                    showBatchQualityDialog = false,
                    pendingBatchDownloadAfterQuality = false,
                    targetSubfolder = it.settings.downloadSubfolder,
                    isFromShare = false,
                    message = batchMsg,
                )
            }
        }
    }

    private fun resolveItemForDownload(
        item: PreviewMediaItem,
        formatId: String?,
    ): PreviewMediaItem {
        val selected = item.formats.firstOrNull { it.formatId == formatId }
            ?: item.formats.firstOrNull { !it.isAudioOnly }
            ?: item.formats.firstOrNull()
            ?: return item

        val baseFileName = item.fileName.substringBeforeLast(".", item.fileName).ifBlank {
            item.title
        }
        val newFileName = buildSafeFileName(
            title = baseFileName,
            ext = selected.ext,
            fallbackUrl = selected.mediaUrl,
            mimeType = selected.mimeType,
        )
        return item.copy(
            resolvedUrl = selected.mediaUrl,
            mimeType = selected.mimeType,
            kind = selected.kind,
            fileSizeBytes = selected.fileSizeBytes ?: item.fileSizeBytes,
            fileName = newFileName,
        )
    }

    private fun shortenUrlForDisplay(url: String): String {
        val cleaned = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        return if (cleaned.length > 80) cleaned.take(77) + "..." else cleaned
    }

    /**
     * Single-file download that must replace an existing file (Overwrite policy). Routed through
     * [MergeDownloadService], whose publish step only removes the old file after the new one is
     * fully written.
     */
    private fun enqueueReplacingDownload(
        sourceUrl: String,
        item: PreviewMediaItem,
        format: MediaFormat?,
        subfolder: String,
    ) {
        val isAudio = item.kind == MediaKind.Audio
        val ext = item.fileName.substringAfterLast('.', "").ifBlank { format?.ext.orEmpty() }.ifBlank { "bin" }
        val headers = format?.httpHeaders.orEmpty()
        val size = item.fileSizeBytes ?: format?.fileSizeBytes ?: 0L
        MergeDownloadService.enqueue(
            context = appContext,
            request = MergeDownloadRequest(
                jobId = "merge-${System.currentTimeMillis()}-${(0..9999).random()}",
                sourceUrl = sourceUrl,
                title = item.title,
                description = item.description,
                outputFileName = item.fileName,
                mimeType = item.mimeType,
                videoUrl = if (isAudio) "" else item.resolvedUrl,
                videoExt = ext,
                videoHeaders = if (isAudio) emptyMap() else headers,
                videoSize = if (isAudio) 0L else size,
                audioUrl = if (isAudio) item.resolvedUrl else "",
                audioExt = if (isAudio) ext else "",
                audioHeaders = if (isAudio) headers else emptyMap(),
                audioSize = if (isAudio) size else 0L,
                subfolder = subfolder,
                conflictBehavior = FileConflictBehavior.Overwrite.storageKey,
            ),
        )
    }

    private suspend fun enqueuePreviewItems(
        sourceUrl: String,
        items: List<PreviewMediaItem>,
        formats: List<MediaFormat?> = emptyList(),
        subfolder: String? = null,
    ) {
        val cleanSubfolder = MergeDownloadService.sanitizeSubfolder(
            subfolder ?: uiState.value.targetSubfolder.takeIf { it.isNotBlank() } ?: uiState.value.settings.downloadSubfolder
        )
        items.forEachIndexed { index, item ->
            val conflictPolicy = uiState.value.settings.fileConflictBehavior
            val resolution = FileConflictResolver.resolve(appContext, item.fileName, cleanSubfolder, conflictPolicy, LinkLiftDownloadFolder)
            if (resolution is FileConflictResolution.Skip) {
                showToast("Skipped ${item.title} (already exists)")
                return@forEachIndexed
            }
            if (resolution is FileConflictResolution.Replace) {
                // DownloadManager can't replace a file safely (it renames to "name-1.ext"), and
                // deleting first loses the original if the download fails (#44). The merge
                // service writes the new file first and swaps it in only once it's complete.
                enqueueReplacingDownload(sourceUrl, item, formats.getOrNull(index), cleanSubfolder)
                return@forEachIndexed
            }

            val effectiveFileName = (resolution as? FileConflictResolution.Proceed)?.fileName ?: item.fileName
            downloadRepository.enqueueSystemDownload(
                sourceUrl = sourceUrl,
                item = item,
                description = if (items.size > 1) {
                    "${item.description} • Item ${index + 1} of ${items.size}"
                } else {
                    item.description
                },
                fileName = effectiveFileName,
                cleanSubfolder = cleanSubfolder,
                headers = formats.getOrNull(index)?.httpHeaders.orEmpty(),
                notifyOnCompletion = uiState.value.settings.completionNotifications,
                wifiOnly = uiState.value.settings.wifiOnly,
            )
        }
        refreshDownloads()
        downloadRepository.wakePolling()
    }

    fun updateWifiOnly(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWifiOnly(enabled) }
    }

    fun updateCompletionNotifications(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setCompletionNotifications(enabled) }
    }

    fun updatePreferredQuality(preset: QualityPreset) {
        viewModelScope.launch { settingsRepository.setPreferredQuality(preset) }
    }

    fun updatePreferredVideoFormat(format: VideoFormatPreference) {
        viewModelScope.launch { settingsRepository.setPreferredVideoFormat(format) }
    }

    fun updatePreferredAudioFormat(format: AudioFormatPreference) {
        viewModelScope.launch { settingsRepository.setPreferredAudioFormat(format) }
    }

    fun updateOnlineVideoPreview(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setOnlineVideoPreview(enabled) }
    }

    fun updateFileConflictBehavior(behavior: FileConflictBehavior) {
        viewModelScope.launch { settingsRepository.setFileConflictBehavior(behavior) }
    }

    fun updateDownloadSubtitles(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDownloadSubtitles(enabled) }
    }

    fun updateDownloadThumbnails(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDownloadThumbnails(enabled) }
    }

    fun updateDownloadDescriptions(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDownloadDescriptions(enabled) }
    }

    fun updatePlaylistItemLimit(limit: PlaylistItemLimit) {
        viewModelScope.launch { settingsRepository.setPlaylistItemLimit(limit) }
    }

    fun setTargetSubfolder(subfolder: String) {
        _uiState.update { it.copy(targetSubfolder = MergeDownloadService.sanitizeSubfolder(subfolder)) }
    }

    fun updateDefaultSubfolder(subfolder: String) {
        val clean = MergeDownloadService.sanitizeSubfolder(subfolder)
        viewModelScope.launch { settingsRepository.setDefaultSubfolder(clean) }
    }

    fun addCustomSubfolder(subfolder: String) {
        val clean = MergeDownloadService.sanitizeSubfolder(subfolder)
        if (clean.isBlank()) return
        viewModelScope.launch { settingsRepository.addCustomSubfolder(clean) }
    }

    fun removeCustomSubfolder(subfolder: String) {
        val clean = MergeDownloadService.sanitizeSubfolder(subfolder)
        viewModelScope.launch { settingsRepository.removeCustomSubfolder(clean) }
    }

    fun onSettingsEvent(
        event: SettingsEvent,
        onSignInYouTube: () -> Unit = {},
        onImportCookiesFile: () -> Unit = {},
        clipboardTextProvider: () -> String? = { null },
    ) {
        when (event) {
            is SettingsEvent.WifiOnlyChanged -> updateWifiOnly(event.enabled)
            is SettingsEvent.NotificationsChanged -> updateCompletionNotifications(event.enabled)
            is SettingsEvent.OnlineVideoPreviewChanged -> updateOnlineVideoPreview(event.enabled)
            is SettingsEvent.PreferredPresetChanged -> updatePreferredQuality(event.preset)
            is SettingsEvent.PreferredVideoFormatChanged -> updatePreferredVideoFormat(event.format)
            is SettingsEvent.PreferredAudioFormatChanged -> updatePreferredAudioFormat(event.format)
            is SettingsEvent.FileConflictBehaviorChanged -> updateFileConflictBehavior(event.behavior)
            is SettingsEvent.DownloadSubtitlesChanged -> updateDownloadSubtitles(event.enabled)
            is SettingsEvent.DownloadThumbnailsChanged -> updateDownloadThumbnails(event.enabled)
            is SettingsEvent.DownloadDescriptionsChanged -> updateDownloadDescriptions(event.enabled)
            is SettingsEvent.PlaylistItemLimitChanged -> updatePlaylistItemLimit(event.limit)
            SettingsEvent.SignInYouTube -> onSignInYouTube()
            SettingsEvent.ImportCookiesFile -> onImportCookiesFile()
            SettingsEvent.ImportCookiesClipboard -> {
                val clipText = clipboardTextProvider().orEmpty()
                if (clipText.isNotBlank()) {
                    importCookiesFromText(clipText)
                } else {
                    showMessage("Clipboard is empty")
                }
            }
            SettingsEvent.ClearYouTubeCookies -> clearYouTubeCookies()
            is SettingsEvent.DefaultSubfolderChanged -> updateDefaultSubfolder(event.subfolder)
            is SettingsEvent.CreateSubfolder -> addCustomSubfolder(event.name)
            is SettingsEvent.DeleteSubfolder -> removeCustomSubfolder(event.name)
        }
    }

    fun onSettingsEvent(event: SettingsEvent) {
        onSettingsEvent(event, {}, {}, { null })
    }

    /**
     * Cancel an in-flight or queued download. Removes the partial file (for
     * system DownloadManager downloads) or aborts the merge service worker
     * (for merge jobs) and clears the entry from the tracked list.
     */
    private suspend fun removeDownloadEntrySilently(downloadId: DownloadId) {
        when (downloadId) {
            is DownloadId.Merge -> {
                MergeDownloadService.cancel(appContext, downloadId.jobId)
                MergeJobStore.remove(appContext, setOf(downloadId.jobId))
            }
            is DownloadId.System -> {
                downloadRepository.removeSystemDownload(downloadId.id)
            }
        }
    }

    fun cancelDownload(downloadId: DownloadId) {
        viewModelScope.launch {
            removeDownloadEntrySilently(downloadId)
            refreshDownloads()
            downloadRepository.wakePolling()
            _uiState.update { it.copy(message = "Download cancelled.") }
        }
    }

    fun retryDownload(download: DownloadEntry) {
        val sourceUrl = download.sourceUrl
        if (sourceUrl.isNullOrBlank()) {
            _uiState.update {
                it.copy(message = "Cannot retry: Original source URL is unavailable for this download.")
            }
            return
        }

        if (download.id in _uiState.value.retryingDownloadIds) {
            return
        }

        _uiState.update {
            it.copy(
                retryingDownloadIds = it.retryingDownloadIds + download.id,
                message = "Retrying download for ${download.title}...",
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            retryDownloadInternal(download)
        }
    }

    fun retryAllFailedDownloads() {
        val failed = _uiState.value.downloads.filter {
            it.state == DownloadState.Failed && !it.sourceUrl.isNullOrBlank()
        }
        if (failed.isEmpty()) {
            _uiState.update { it.copy(message = "No failed downloads to retry.") }
            return
        }
        val failedIds = failed.map { it.id }.toSet()
        _uiState.update {
            it.copy(
                retryingDownloadIds = it.retryingDownloadIds + failedIds,
                message = "Retrying ${failed.size} failed download${if (failed.size == 1) "" else "s"}...",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            failed.forEach { download ->
                retryDownloadInternal(download)
            }
        }
    }

    fun retrySelectedDownloads(selectedIds: Set<DownloadId>) {
        val failed = _uiState.value.downloads.filter {
            it.id in selectedIds && it.state == DownloadState.Failed && !it.sourceUrl.isNullOrBlank()
        }
        if (failed.isEmpty()) {
            _uiState.update { it.copy(message = "No failed downloads selected.") }
            return
        }
        val failedIds = failed.map { it.id }.toSet()
        _uiState.update {
            it.copy(
                retryingDownloadIds = it.retryingDownloadIds + failedIds,
                message = "Retrying ${failed.size} failed download${if (failed.size == 1) "" else "s"}...",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            failed.forEach { download ->
                retryDownloadInternal(download)
            }
        }
    }

    /** Whether a failed YouTube analysis should prompt the user to sign in / import cookies. */
    private fun isYouTubeSignInNeeded(url: String, errorMessage: String?): Boolean =
        isYouTubeAuthRequired(isYouTubeUrl(url), CookieHelper.hasValidCookies(appContext), errorMessage.orEmpty())

    /** A retry resolved no playable stream: prompt for YouTube sign-in if that's the likely cause. */
    private fun reportRetryWithoutPlayableStream(sourceUrl: String, download: DownloadEntry, subfolder: String) {
        if (isYouTubeUrl(sourceUrl) && !CookieHelper.hasValidCookies(appContext)) {
            promptYouTubeAuth(
                reason = "YouTube requires authentication to download this video.",
                retryDownload = download.copy(subfolder = subfolder),
            )
            _uiState.update { it.copy(message = "Sign in to YouTube to retry this download.") }
        } else {
            _uiState.update { it.copy(message = "Cannot retry download: No playable media stream found.") }
        }
    }

    private suspend fun retryDownloadInternal(download: DownloadEntry) {
        val sourceUrl = download.sourceUrl ?: return
        val resolvedSubfolder = download.subfolder?.takeIf { it.isNotBlank() }
            ?: (when (val id = download.id) {
                is DownloadId.Merge -> MergeJobStore.snapshot()[id.jobId]?.subfolder
                is DownloadId.System -> null
            })?.takeIf { it.isNotBlank() }
            ?: MergeJobStore.snapshot().values.firstOrNull { it.sourceUrl == sourceUrl }?.subfolder?.takeIf { it.isNotBlank() }
            ?: downloadRepository.trackedSubfolders()[(download.id as? DownloadId.System)?.id]?.takeIf { it.isNotBlank() }
            ?: extractSubfolderFromUriString(download.localUri)
            ?: uiState.value.targetSubfolder.takeIf { it.isNotBlank() }
            ?: uiState.value.settings.downloadSubfolder
        val downloadLoc = defaultDownloadLocation(resolvedSubfolder)

        try {
            val previewResult = runCatching {
                analysis.resolve(sourceUrl)
            }.getOrElse { error ->
                val errorMsg = error.message.orEmpty()
                val isYt = isYouTubeUrl(sourceUrl)
                val hasCookies = CookieHelper.hasValidCookies(appContext)
                if (isYouTubeAuthRequired(isYt, hasCookies, errorMsg) || (isYt && !hasCookies)) {
                    promptYouTubeAuth(
                        reason = "YouTube requires authentication to download this video: $errorMsg",
                        retryDownload = download.copy(subfolder = resolvedSubfolder),
                    )
                }
                throw error
            }

            val primary = previewResult.items.firstOrNull()
                ?: throw IllegalArgumentException("No media streams found to download.")

            val preferAudioOnly = download.kind == MediaKind.Audio
            val preset = if (preferAudioOnly) {
                uiState.value.settings.preferredQuality
            } else {
                uiState.value.settings.preferredQuality.takeIf { it != QualityPreset.AskEveryTime }
                    ?: QualityPreset.BestQuality
            }
            val videoPref = uiState.value.settings.preferredVideoFormat
            val audioPref = uiState.value.settings.preferredAudioFormat

            val chosen = chooseFormatForPreset(
                formats = primary.formats,
                preset = preset,
                videoPref = videoPref,
                audioPref = audioPref,
                preferAudioOnly = preferAudioOnly,
            ) ?: primary.formats.firstOrNull()

            val useMergeService = chosen != null && shouldDownloadWithMergeService(
                format = chosen,
                sourceUrl = sourceUrl,
                audioPref = audioPref,
            )
            if (useMergeService) {
                val format = chosen ?: return
                if (!hasPlayableMediaUrls(format)) {
                    reportRetryWithoutPlayableStream(sourceUrl, download, resolvedSubfolder)
                    return
                }

                // Remove the old failed download entry once resolved successfully
                removeDownloadEntrySilently(download.id)

                enqueueMergeJob(
                    sourceUrl = sourceUrl,
                    item = primary,
                    format = format,
                    subfolder = resolvedSubfolder,
                    isPriority = true,
                )
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = "Download restarted in $downloadLoc",
                    )
                }
            } else {
                val resolved = resolveItemForDownload(primary, chosen?.formatId)
                val directUrl = resolved.resolvedUrl.ifBlank { chosen?.mediaUrl.orEmpty() }
                if (directUrl.isBlank()) {
                    reportRetryWithoutPlayableStream(sourceUrl, download, resolvedSubfolder)
                    return
                }

                if (!downloadRepository.isAvailable) {
                    _uiState.update { it.copy(message = "Download service is unavailable.") }
                    return
                }
                // Remove the old failed download entry once resolved successfully
                removeDownloadEntrySilently(download.id)

                enqueuePreviewItems(
                    sourceUrl = sourceUrl,
                    items = listOf(resolved),
                    formats = listOf(chosen),
                    subfolder = resolvedSubfolder,
                )
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = "Download restarted in $downloadLoc",
                    )
                }
            }
            refreshDownloads()
        } catch (e: Exception) {
            _uiState.update {
                it.copy(message = e.message ?: "Failed to restart download.")
            }
        } finally {
            _uiState.update {
                it.copy(retryingDownloadIds = it.retryingDownloadIds - download.id)
            }
        }
    }

    fun deleteDownloads(downloadIds: Set<DownloadId>, deleteFiles: Boolean = true) {
        if (downloadIds.isEmpty()) return
        val currentDownloads = _uiState.value.downloads.associateBy { it.id }
        val mergeJobIds = downloadIds.filterIsInstance<DownloadId.Merge>().map { it.jobId }.toSet()
        val systemIds = downloadIds.filterIsInstance<DownloadId.System>().map { it.id }.toSet()
        viewModelScope.launch(Dispatchers.IO) {
            downloadRepository.deleteSystemDownloads(systemIds, currentDownloads, deleteFiles)
            if (mergeJobIds.isNotEmpty()) {
                val snapshot = MergeJobStore.snapshot()
                val toRemove = snapshot.filterKeys { it in mergeJobIds }
                if (toRemove.isNotEmpty()) {
                    if (deleteFiles) {
                        downloadRepository.deleteMergeJobFiles(toRemove.values, currentDownloads)
                    }
                    toRemove.keys.forEach { MergeDownloadService.cancel(appContext, it) }
                    MergeJobStore.remove(appContext, toRemove.keys)
                }
            }
            refreshDownloads()
            _uiState.update {
                it.copy(
                    message = if (deleteFiles) {
                        "Deleted ${downloadIds.size} file${if (downloadIds.size == 1) "" else "s"} from storage."
                    } else {
                        "Removed ${downloadIds.size} tracked item${if (downloadIds.size == 1) "" else "s"}. Files remain in ${defaultDownloadLocation()}."
                    },
                )
            }
        }
    }

    fun removeTrackedDownloads(downloadIds: Set<DownloadId>) {
        deleteDownloads(downloadIds, deleteFiles = false)
    }

    fun regenerateTrackedDownload(sourceUrl: String?) {
        if (sourceUrl.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    message = "This file is no longer on your device, and LinkLift doesn't have the original link to regenerate it.",
                )
            }
            return
        }

        _uiState.update { it.copy(inputUrl = sourceUrl) }
        analyzeInput(rawInput = sourceUrl)
    }

    private fun observePreferences() {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { state ->
                    state.copy(
                        settings = settings,
                        targetSubfolder = if (state.targetSubfolder.isBlank()) settings.downloadSubfolder else state.targetSubfolder,
                    )
                }
            }
        }
    }

    private suspend fun refreshDownloads() {
        MergeJobStore.reconcileActiveJobs(appContext)
        val systemDownloads = downloadRepository.querySystemDownloads()
        _uiState.update { current ->
            current.copy(
                downloads = DownloadRepository.mergeDownloadsList(
                    systemDownloads.orEmpty(),
                    MergeJobStore.snapshot().values.toList(),
                    previous = current.downloads,
                ),
                downloadServiceAvailable = systemDownloads != null,
            )
        }
    }

    fun defaultDownloadLocation(subfolder: String? = null): String {
        val target = if (subfolder != null) {
            subfolder
        } else {
            val state = runCatching { _uiState.value }.getOrNull()
            state?.targetSubfolder?.takeIf { it.isNotBlank() } ?: state?.settings?.downloadSubfolder
        }
        return downloadLocationLabel(target)
    }

    fun refreshCookieStatus() {
        val hasCookies = CookieHelper.hasValidCookies(appContext)
        val lastMod = CookieHelper.getCookiesLastModified(appContext)
        _uiState.update { state ->
            state.copy(
                settings = state.settings.copy(
                    hasYouTubeCookies = hasCookies,
                    youtubeCookiesLastModified = lastMod,
                )
            )
        }
    }

    private var pendingAuthRetryDownload: DownloadEntry? = null

    fun importCookiesFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = CookieHelper.importFromUri(appContext, uri)
            result.fold(
                onSuccess = { count ->
                    refreshCookieStatus()
                    _uiState.update {
                        it.copy(message = "Successfully imported $count cookies!")
                    }
                    retryPendingAuthDownload()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(message = "Failed to import cookies: ${error.message}")
                    }
                },
            )
        }
    }

    fun importCookiesFromText(text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = CookieHelper.importFromText(appContext, text)
            result.fold(
                onSuccess = { count ->
                    refreshCookieStatus()
                    _uiState.update {
                        it.copy(message = "Successfully saved $count cookies!")
                    }
                    retryPendingAuthDownload()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(message = "Failed to save cookies: ${error.message}")
                    }
                },
            )
        }
    }

    fun clearYouTubeCookies() {
        CookieHelper.clearCookies(appContext)
        refreshCookieStatus()
        _uiState.update {
            it.copy(message = "YouTube cookies cleared.")
        }
    }

    fun promptYouTubeAuth(reason: String? = null, retryDownload: DownloadEntry? = null) {
        if (retryDownload != null) {
            pendingAuthRetryDownload = retryDownload
        }
        _uiState.update {
            it.copy(
                showYouTubeAuthPrompt = true,
                youTubeAuthPromptReason = reason ?: "YouTube authentication is required to access or download this stream.",
            )
        }
    }

    fun dismissYouTubeAuthPrompt(keepPendingRetry: Boolean = false) {
        if (!keepPendingRetry) {
            pendingAuthRetryDownload = null
        }
        _uiState.update {
            it.copy(
                showYouTubeAuthPrompt = false,
                youTubeAuthPromptReason = null,
            )
        }
    }

    fun retryPendingAuthDownload() {
        val pending = pendingAuthRetryDownload ?: return
        pendingAuthRetryDownload = null
        retryDownload(pending)
    }

}

internal fun hasPlayableMediaUrls(format: MediaFormat?): Boolean {
    if (format == null) return false
    if (format.mediaUrl.isBlank()) return false
    if (format.requiresMerge && format.mergeAudio?.mediaUrl.isNullOrBlank()) return false
    return true
}
