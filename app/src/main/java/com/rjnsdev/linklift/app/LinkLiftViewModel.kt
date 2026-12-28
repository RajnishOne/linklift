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
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import android.app.DownloadManager
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rjnsdev.linklift.app.util.CookieHelper
import com.rjnsdev.linklift.app.util.applyPlaylistNumberPrefix
import com.rjnsdev.linklift.app.util.buildEffectiveBatchSubfolder
import com.rjnsdev.linklift.app.util.buildPlaylistItemFileTitle
import com.rjnsdev.linklift.app.util.extractPlaylistNumberPrefix
import com.rjnsdev.linklift.app.util.chooseAudioFormatForQuality
import com.rjnsdev.linklift.app.util.chooseAudioOnlyFormat
import com.rjnsdev.linklift.app.util.planBatchOutput
import com.rjnsdev.linklift.app.util.selectBatchFormat
import com.rjnsdev.linklift.app.util.shouldUseMergeServiceForBatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong
import com.rjnsdev.linklift.engine.util.buildSafeFileName
import com.rjnsdev.linklift.engine.util.chooseFormatForPreset
import com.rjnsdev.linklift.engine.util.chooseFormatForRetry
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

    /** The running analysis was started by [retryLimitedPreview]. */
    @Volatile
    private var isRetryingPreview = false
    /** Active batch-download coroutine that walks the selected playlist/bulk entries. */
    private var batchProcessingJob: Job? = null
    private val mergeJobCounter = AtomicLong(0L)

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
                it.copy(message = str(R.string.msg_download_service_unavailable_now))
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

    private fun str(@StringRes id: Int, vararg args: Any): String = appContext.getString(id, *args)

    private fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String =
        appContext.resources.getQuantityString(id, count, *args)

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
                        showToast(str(R.string.msg_press_back_again_to_exit))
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
            _uiState.update { it.copy(message = str(R.string.msg_wait_for_batch)) }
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
                batchAudioFormat = null,
                batchAudioQuality = null,
                showBatchQualityDialog = false,
                showBatchAudioDialog = false,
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
                    ?: if (enabled) {
                        // Single-link preview has no batch overrides (those are cleared with the
                        // batch), so the saved settings are the correct source here.
                        chooseAudioFormatForQuality(
                            audioFormats = available,
                            audioPref = state.settings.preferredAudioFormat,
                            audioQuality = state.settings.preferredAudioQuality,
                        )
                    } else {
                        chooseFormatForPreset(
                            formats = available,
                            preset = state.settings.preferredQuality,
                            videoPref = state.settings.preferredVideoFormat,
                            audioPref = state.settings.preferredAudioFormat,
                        )
                    }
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
                    message = str(R.string.msg_no_link_in_share),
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
                    str(R.string.msg_received_links, urls.size)
                } else {
                    str(R.string.msg_link_received)
                },
            )
        }
        analyzeInput(rawInput = if (urls.size == 1) urls.first() else urls.joinToString("\n"))
        return true
    }

    fun analyzeLink() {
        val rawInput = uiState.value.inputUrl.trim()
        if (rawInput.isBlank()) {
            _uiState.update { it.copy(message = str(R.string.msg_paste_a_link)) }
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
                    it.copy(message = str(R.string.msg_no_valid_links))
                }
            }
            urls.isEmpty() -> {
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Home,
                        message = str(R.string.msg_only_supported_links)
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
            label = str(R.string.batch_bulk_paste_label),
            title = plural(R.plurals.batch_links_pasted, entries.size, entries.size),
            entries = entries,
            totalCount = urls.size,
            returnedCount = entries.size,
            isTruncated = urls.size > entries.size,
        )
        showBatchPreview(batch)
    }

    private fun resolveAsPlaylist(rawUrl: String) {
        analysisJob?.cancel()
        isRetryingPreview = false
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
                                message = str(R.string.msg_playlist_unreadable_check),
                            )
                        }
                        return@launch
                    }
                    val singleUrl = stripPlaylistQuery(rawUrl)
                    analyzeLink(rawUrl = singleUrl)
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Batch,
                        batch = batch,
                        selectedBatchIndices = defaultBatchSelection(batch),
                        batchAudioOnly = false,
                        batchNumberItems = batch.source == BatchSource.Playlist && it.settings.numberPlaylistItems,
                        batchUsePlaylistSubfolder = batch.source == BatchSource.Playlist && it.settings.usePlaylistSubfolder,
                        batchProgress = null,
                        batchQualityPreset = null,
                        batchAudioFormat = null,
                        batchAudioQuality = null,
                        showBatchQualityDialog = false,
                        showBatchAudioDialog = false,
                        pendingBatchDownloadAfterQuality = false,
                        preview = null,
                        analysisLatencyMs = latency,
                        targetSubfolder = initialBatchSubfolder(batch, it.settings),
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
                        message = error.message ?: str(R.string.msg_playlist_unreadable),
                        showYouTubeAuthPrompt = needsYouTubeAuth,
                        youTubeAuthPromptReason = if (needsYouTubeAuth) {
                            str(R.string.yt_auth_reason_playlist)
                        } else null,
                    )
                }
            }
        }
    }

    private fun showBatchPreview(batch: LinkBatch) {
        val isPlaylist = batch.source == BatchSource.Playlist
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Batch,
                batch = batch,
                selectedBatchIndices = defaultBatchSelection(batch),
                batchAudioOnly = false,
                batchNumberItems = isPlaylist && it.settings.numberPlaylistItems,
                batchUsePlaylistSubfolder = isPlaylist && it.settings.usePlaylistSubfolder,
                batchProgress = null,
                preview = null,
                analysisStartedAt = null,
                analysisLatencyMs = null,
                targetSubfolder = initialBatchSubfolder(batch, it.settings),
            )
        }
    }

    /**
     * Playlists with the nested-playlist-folder option use the configured base folder (the playlist
     * folder is appended at download time). Other batches (bulk paste, playlists with the option off)
     * keep the older behaviour of a folder named after the batch title/uploader.
     */
    private fun initialBatchSubfolder(batch: LinkBatch, settings: UserPreferences): String {
        if (batch.source == BatchSource.Playlist && settings.usePlaylistSubfolder) {
            return settings.downloadSubfolder
        }
        return MergeDownloadService.sanitizeSubfolder(batch.title.ifBlank { batch.uploader })
            .takeIf { it.isNotBlank() } ?: settings.downloadSubfolder
    }

    private fun defaultBatchSelection(batch: LinkBatch): Set<Int> {
        return if (batch.entries.size > BATCH_AUTO_SELECT_LIMIT) {
            emptySet()
        } else {
            batch.entries.indices.toSet()
        }
    }

    /**
     * "Try again" on a preview that only got a basic quality (#119). The current preview stays
     * available: a failed or cancelled attempt returns to it instead of losing it.
     */
    fun retryLimitedPreview() {
        val preview = _uiState.value.preview ?: return
        analyzeLink(rawUrl = preview.sourceUrl, isPreviewRetry = true)
    }

    private fun analyzeLink(rawUrl: String, isPreviewRetry: Boolean = false) {
        if (!isSupportedMediaUrl(rawUrl)) {
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Home,
                    message = str(R.string.msg_only_supported_links)
                )
            }
            return
        }

        analysisJob?.cancel()
        isRetryingPreview = isPreviewRetry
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
                        targetSubfolder = if (isPreviewRetry) current.targetSubfolder else current.settings.downloadSubfolder,
                        analysisLatencyMs = latency,
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                val needsYouTubeAuth = isYouTubeSignInNeeded(rawUrl, error.message)

                val targetScreen = if (isPreviewRetry) AppScreen.Preview else navigator.pop()
                _uiState.update {
                    it.copy(
                        currentScreen = targetScreen,
                        preview = if (isPreviewRetry) it.preview else null,
                        analysisLatencyMs = null,
                        message = error.message ?: str(R.string.msg_analyze_failed),
                        showYouTubeAuthPrompt = needsYouTubeAuth,
                        youTubeAuthPromptReason = if (needsYouTubeAuth) {
                            str(R.string.yt_auth_reason_analyze)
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
        val returnToPreview = isRetryingPreview && _uiState.value.preview != null
        isRetryingPreview = false
        val targetScreen = if (returnToPreview) AppScreen.Preview else navigator.pop()
        _uiState.update {
            it.copy(
                currentScreen = targetScreen,
                preview = if (returnToPreview) it.preview else null,
                analysisStartedAt = null,
                analysisLatencyMs = null,
                message = str(R.string.msg_analysis_cancelled),
                isFromShare = false,
            )
        }
    }

    fun queueDownload() {
        val state = uiState.value
        val preview = state.preview ?: run {
            _uiState.update { it.copy(message = str(R.string.msg_analyze_before_download)) }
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
                _uiState.update { it.copy(message = str(R.string.msg_refreshing_link)) }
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
                _uiState.update { it.copy(message = str(R.string.msg_download_service_unavailable)) }
                return@launch
            }

            val conflictPolicy = uiState.value.settings.fileConflictBehavior
            val resolution = FileConflictResolver.resolve(appContext, resolved.fileName, currentTarget, conflictPolicy, LinkLiftDownloadFolder)
            if (resolution is FileConflictResolution.Skip) {
                showToast(resolution.message)
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = str(R.string.msg_skipped_exists, resolved.fileName, downloadLoc),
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
                        message = str(R.string.msg_download_queued, downloadLoc),
                        targetSubfolder = it.settings.downloadSubfolder,
                        isFromShare = false,
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(message = error.message ?: str(R.string.msg_start_download_failed))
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
        outputTitleOverride: String? = null,
        audioPrefOverride: AudioFormatPreference? = null,
        audioQualityOverride: AudioQualityPreset? = null,
        forceAudioOnly: Boolean = false,
        updateNavigationAndMessage: Boolean = true,
    ) {
        val audioFormat = format.mergeAudio // might be null
        val effectiveAudioPref = audioPrefOverride ?: uiState.value.settings.preferredAudioFormat
        val effectiveAudioQuality = audioQualityOverride ?: uiState.value.settings.preferredAudioQuality
        val planned = planBatchOutput(format, effectiveAudioPref, forceAudioOnly)
        val isMp3Requested = planned.isMp3
        val isAudioJob = format.isAudioOnly || forceAudioOnly
        val extractAudioOnly = forceAudioOnly && !format.isAudioOnly
        val outputMime = planned.mimeType
        val fileItem = if (outputTitleOverride.isNullOrBlank()) item else item.copy(title = outputTitleOverride)
        val outputFileName = mergeOutputFileName(fileItem, planned)
        val jobId = "merge-${System.currentTimeMillis()}-${mergeJobCounter.incrementAndGet()}"
        val effectiveSubfolder = subfolder ?: uiState.value.targetSubfolder.takeIf { it.isNotBlank() } ?: uiState.value.settings.downloadSubfolder
        val downloadLoc = defaultDownloadLocation(effectiveSubfolder)

        val conflictPolicy = uiState.value.settings.fileConflictBehavior
        val resolution = FileConflictResolver.resolve(appContext, outputFileName, effectiveSubfolder, conflictPolicy, LinkLiftDownloadFolder)
        if (resolution is FileConflictResolution.Skip) {
            showToast(resolution.message)
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Downloads,
                    message = str(R.string.msg_skipped_exists, outputFileName, downloadLoc),
                    targetSubfolder = it.settings.downloadSubfolder,
                    isFromShare = false,
                )
            }
            return
        }

        val effectiveOutputFileName = (resolution as? FileConflictResolution.Proceed)?.fileName ?: outputFileName
        val formatLabel = if (isMp3Requested) str(R.string.format_mp3_audio) else format.label
        val videoUrl = if (isAudioJob) "" else format.mediaUrl
        val audioUrl = if (isAudioJob) (audioFormat?.mediaUrl ?: format.mediaUrl) else (audioFormat?.mediaUrl ?: "")

        val request = MergeDownloadRequest(
            jobId = jobId,
            sourceUrl = sourceUrl,
            title = fileItem.title,
            description = formatLabel,
            outputFileName = effectiveOutputFileName,
            mimeType = outputMime,
            videoUrl = videoUrl,
            videoExt = format.ext,
            videoHeaders = format.httpHeaders,
            videoSize = if (isAudioJob) 0L else (format.fileSizeBytes?.let {
                val audioSize = audioFormat?.fileSizeBytes ?: 0L
                if (audioSize > 0L && it > audioSize) it - audioSize else it
            } ?: 0L),
            audioUrl = audioUrl,
            audioExt = if (isAudioJob) (audioFormat?.ext ?: format.ext) else (audioFormat?.ext ?: ""),
            audioHeaders = if (isAudioJob) (audioFormat?.httpHeaders ?: format.httpHeaders) else (audioFormat?.httpHeaders ?: emptyMap()),
            audioSize = if (isAudioJob) (audioFormat?.fileSizeBytes ?: format.fileSizeBytes ?: 0L) else (audioFormat?.fileSizeBytes ?: 0L),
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
            mp3BitrateKbps = effectiveAudioQuality.mp3BitrateKbps,
            extractAudioOnly = extractAudioOnly,
            formatId = format.formatId,
            videoHeight = format.height,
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
                    message = str(R.string.msg_no_playable_stream),
                    targetSubfolder = it.settings.downloadSubfolder,
                    isFromShare = false,
                )
            }
            return
        }

        MergeDownloadService.enqueue(context = appContext, request = request)

        if (updateNavigationAndMessage) {
            val actionLabel = if (isMp3Requested && !format.ext.equals("mp3", ignoreCase = true)) {
                str(R.string.action_converting)
            } else if (format.requiresMerge) {
                str(R.string.action_merging)
            } else {
                str(R.string.action_downloading)
            }
            _uiState.update {
                it.copy(
                    currentScreen = AppScreen.Downloads,
                    message = str(R.string.msg_action_saving_to, actionLabel, formatLabel, downloadLoc),
                    targetSubfolder = it.settings.downloadSubfolder,
                    isFromShare = false,
                )
            }
        }
    }

    fun queueAllDownloads() {
        val preview = uiState.value.preview ?: run {
            _uiState.update { it.copy(message = str(R.string.msg_analyze_before_download)) }
            return
        }
        if (!downloadRepository.isAvailable) {
            _uiState.update { it.copy(message = str(R.string.msg_download_service_unavailable)) }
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
                _uiState.update { it.copy(message = str(R.string.msg_select_at_least_one)) }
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
                        message = plural(R.plurals.msg_merging_items, merges.size, merges.size, downloadLoc),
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
                        message = plural(R.plurals.msg_downloads_queued, totalQueued, totalQueued, downloadLoc),
                        targetSubfolder = it.settings.downloadSubfolder,
                        isFromShare = false,
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(message = error.message ?: str(R.string.msg_start_all_failed))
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
        // Turning audio-only off also drops the batch audio overrides: the batch video path reads
        // batchAudioFormat too (e.g. a leftover MP3 pick would change video output), and a later
        // re-enable should start from the saved settings again.
        _uiState.update {
            if (enabled) it.copy(batchAudioOnly = true)
            else it.copy(batchAudioOnly = false, batchAudioFormat = null, batchAudioQuality = null)
        }
    }

    fun setBatchNumberItems(enabled: Boolean) {
        _uiState.update { it.copy(batchNumberItems = enabled) }
    }

    fun setBatchUsePlaylistSubfolder(enabled: Boolean) {
        _uiState.update { current ->
            val batch = current.batch
            if (batch == null) return@update current.copy(batchUsePlaylistSubfolder = enabled)
            // Re-derive the suggested folder only if the user has not picked a custom one.
            val previousDefault = initialBatchSubfolder(
                batch,
                current.settings.copy(usePlaylistSubfolder = current.batchUsePlaylistSubfolder),
            )
            val newDefault = initialBatchSubfolder(batch, current.settings.copy(usePlaylistSubfolder = enabled))
            current.copy(
                batchUsePlaylistSubfolder = enabled,
                targetSubfolder = if (current.targetSubfolder == previousDefault) newDefault else current.targetSubfolder,
            )
        }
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

    fun openBatchAudioDialog() {
        _uiState.update { it.copy(showBatchAudioDialog = true) }
    }

    fun dismissBatchAudioDialog() {
        _uiState.update { it.copy(showBatchAudioDialog = false) }
    }

    fun setBatchAudioOptions(format: AudioFormatPreference, quality: AudioQualityPreset) {
        _uiState.update {
            it.copy(
                batchAudioFormat = format,
                batchAudioQuality = quality,
                showBatchAudioDialog = false,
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
                batchAudioFormat = null,
                batchAudioQuality = null,
                showBatchQualityDialog = false,
                showBatchAudioDialog = false,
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
                currentScreen = if (it.currentScreen == AppScreen.Downloads) AppScreen.Downloads else AppScreen.Home,
                batch = null,
                selectedBatchIndices = emptySet(),
                batchProgress = null,
                batchQualityPreset = null,
                batchAudioFormat = null,
                batchAudioQuality = null,
                showBatchQualityDialog = false,
                showBatchAudioDialog = false,
                pendingBatchDownloadAfterQuality = false,
                isFromShare = false,
                message = if (total > 0) {
                    str(R.string.msg_batch_cancelled_after, processed, total)
                } else {
                    str(R.string.msg_batch_cancelled)
                },
            )
        }
    }

    fun downloadSelectedBatchEntries() {
        val state = uiState.value
        val batch = state.batch ?: run {
            _uiState.update { it.copy(message = str(R.string.msg_no_batch)) }
            return
        }
        if (!downloadRepository.isAvailable) {
            _uiState.update { it.copy(message = str(R.string.msg_download_service_unavailable)) }
            return
        }
        if (state.batchProgress?.isActive == true) {
            _uiState.update { it.copy(message = str(R.string.msg_batch_in_progress)) }
            return
        }

        val selectedIndexedEntries = state.selectedBatchIndices
            .sorted()
            .mapNotNull { idx -> batch.entries.getOrNull(idx)?.let { idx to it } }
        if (selectedIndexedEntries.isEmpty()) {
            _uiState.update { it.copy(message = str(R.string.msg_select_at_least_one)) }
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

        val baseBatchFolder = state.targetSubfolder.takeIf { it.isNotBlank() } ?: state.settings.downloadSubfolder
        val usePlaylistSubfolder = state.batchUsePlaylistSubfolder && batch.source == BatchSource.Playlist
        val numberItems = state.batchNumberItems && batch.source == BatchSource.Playlist
        val batchFolder = buildEffectiveBatchSubfolder(
            baseSubfolder = baseBatchFolder,
            playlistTitle = batch.title.ifBlank { batch.uploader },
            usePlaylistSubfolder = usePlaylistSubfolder,
        )
        val batchLocation = defaultDownloadLocation(batchFolder)
        val totalEntries = batch.entries.size
        val conflictPolicy = state.settings.fileConflictBehavior
        val preferAudioOnly = state.batchAudioOnly
        val preset = if (preferAudioOnly) {
            state.settings.preferredQuality
        } else {
            state.batchQualityPreset
                ?: state.settings.preferredQuality.takeIf { it != QualityPreset.AskEveryTime }
                ?: QualityPreset.BestQuality
        }
        val videoPref = state.settings.preferredVideoFormat
        val audioPref = state.batchAudioFormat ?: state.settings.preferredAudioFormat
        val audioQuality = state.batchAudioQuality ?: state.settings.preferredAudioQuality

        // Navigate to Downloads immediately so queued items appear as they resolve in parallel
        // rather than blocking the user on BatchScreen until every entry finishes resolving.
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.Downloads,
                batch = null,
                selectedBatchIndices = emptySet(),
                batchQualityPreset = null,
                showBatchQualityDialog = false,
                pendingBatchDownloadAfterQuality = false,
                targetSubfolder = it.settings.downloadSubfolder,
                isFromShare = false,
                batchProgress = BatchProgress(
                    total = selectedIndexedEntries.size,
                    processed = 0,
                    succeeded = 0,
                    failed = 0,
                    currentTitle = selectedIndexedEntries.firstOrNull()?.second?.title,
                ),
                message = plural(
                    R.plurals.msg_batch_queuing_items,
                    selectedIndexedEntries.size,
                    selectedIndexedEntries.size,
                    batchLocation,
                ),
            )
        }

        batchProcessingJob?.cancel()
        batchProcessingJob = viewModelScope.launch(Dispatchers.IO) {
            val resolveGate = Semaphore(BATCH_RESOLVE_CONCURRENCY)
            val enqueueMutex = Mutex()
            val resolvedSlots = arrayOfNulls<BatchResolvedSlot?>(selectedIndexedEntries.size)
            var nextEnqueueIndex = 0
            var succeeded = 0
            var skipped = 0
            var failed = 0
            var processed = 0

            try {
                coroutineScope {
                    selectedIndexedEntries.mapIndexed { slotIndex, (batchIndex, entry) ->
                        async {
                            val slotResult = resolveGate.withPermit {
                                ensureActive()
                                try {
                                    // 1. Pre-check: skip resolution & download immediately if file already exists
                                    if (conflictPolicy == FileConflictBehavior.Skip) {
                                        val preCheckTitle = buildPlaylistItemFileTitle(
                                            title = entry.title,
                                            zeroBasedIndex = batchIndex,
                                            totalEntries = totalEntries,
                                            includeNumberPrefix = numberItems,
                                        )
                                        val existingPreUri = findExistingBatchEntryFile(
                                            context = appContext,
                                            title = preCheckTitle,
                                            sourceUrl = entry.sourceUrl,
                                            isAudioOnly = preferAudioOnly,
                                            subfolder = batchFolder,
                                        )
                                        if (existingPreUri != null) {
                                            return@withPermit BatchResolvedSlot.Skipped(entry.title)
                                        }
                                    }

                                    val preview = analysis.resolve(entry.sourceUrl)
                                    ensureActive()
                                    val primary = preview.items.firstOrNull()
                                        ?: return@withPermit BatchResolvedSlot.Failed(entry.title)
                                    val chosen = if (preferAudioOnly) {
                                        chooseAudioOnlyFormat(primary.formats, audioPref, audioQuality) {
                                            selectBatchFormat(
                                                formats = primary.formats,
                                                preset = preset,
                                                videoPref = videoPref,
                                                audioPref = audioPref,
                                                preferAudioOnly = true,
                                            )
                                        }
                                    } else {
                                        selectBatchFormat(
                                            formats = primary.formats,
                                            preset = preset,
                                            videoPref = videoPref,
                                            audioPref = audioPref,
                                            preferAudioOnly = false,
                                        )
                                    }

                                    if (preferAudioOnly && chosen == null) {
                                        android.util.Log.w("LinkLiftViewModel", "Batch audio-only: no audio-capable format for ${entry.sourceUrl}")
                                        return@withPermit BatchResolvedSlot.Failed(entry.title)
                                    }

                                    val planned = planBatchOutput(chosen, audioPref, preferAudioOnly)
                                    val resolvedFileTitle = buildPlaylistItemFileTitle(
                                        title = primary.title.ifBlank { entry.title },
                                        zeroBasedIndex = batchIndex,
                                        totalEntries = totalEntries,
                                        includeNumberPrefix = numberItems,
                                    )
                                    val outputFileName = mergeOutputFileName(primary.copy(title = resolvedFileTitle), planned)
                                    val resolution = FileConflictResolver.resolve(appContext, outputFileName, batchFolder, conflictPolicy, LinkLiftDownloadFolder)
                                    if (resolution is FileConflictResolution.Skip) {
                                        return@withPermit BatchResolvedSlot.Skipped(entry.title)
                                    }

                                    BatchResolvedSlot.Ready(
                                        sourceUrl = entry.sourceUrl,
                                        entryTitle = entry.title,
                                        primary = primary,
                                        chosen = chosen,
                                        resolvedFileTitle = resolvedFileTitle,
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    android.util.Log.w("LinkLiftViewModel", "Batch entry failed for ${entry.sourceUrl}", t)
                                    BatchResolvedSlot.Failed(entry.title)
                                }
                            }

                            enqueueMutex.withLock {
                                resolvedSlots[slotIndex] = slotResult
                                while (nextEnqueueIndex < resolvedSlots.size) {
                                    val readySlot = resolvedSlots[nextEnqueueIndex] ?: break
                                    nextEnqueueIndex++
                                    processed++
                                    val currentTitle = when (readySlot) {
                                        is BatchResolvedSlot.Skipped -> {
                                            skipped++
                                            succeeded++
                                            str(R.string.batch_entry_skipped_exists, readySlot.title)
                                        }
                                        is BatchResolvedSlot.Failed -> {
                                            failed++
                                            readySlot.title
                                        }
                                        is BatchResolvedSlot.Ready -> {
                                            val useMergeService = shouldUseMergeServiceForBatch(
                                                chosen = readySlot.chosen,
                                                sourceUrl = readySlot.sourceUrl,
                                                audioPref = audioPref,
                                                preferAudioOnly = preferAudioOnly,
                                            )
                                            val ok = if (useMergeService && readySlot.chosen != null) {
                                                runCatching {
                                                    enqueueMergeJob(
                                                        sourceUrl = readySlot.sourceUrl,
                                                        item = readySlot.primary,
                                                        format = readySlot.chosen,
                                                        subfolder = batchFolder,
                                                        outputTitleOverride = if (numberItems) readySlot.resolvedFileTitle else null,
                                                        audioPrefOverride = audioPref,
                                                        audioQualityOverride = audioQuality,
                                                        forceAudioOnly = preferAudioOnly,
                                                        updateNavigationAndMessage = false,
                                                    )
                                                }.isSuccess
                                            } else {
                                                val resolved = resolveItemForDownload(
                                                    item = readySlot.primary,
                                                    formatId = readySlot.chosen?.formatId,
                                                    titleOverride = if (numberItems) readySlot.resolvedFileTitle else null,
                                                )
                                                runCatching {
                                                    enqueuePreviewItems(
                                                        sourceUrl = readySlot.sourceUrl,
                                                        items = listOf(resolved),
                                                        formats = listOf(readySlot.chosen),
                                                        subfolder = batchFolder,
                                                    )
                                                }.isSuccess
                                            }
                                            if (ok) succeeded++ else failed++
                                            readySlot.entryTitle
                                        }
                                    }
                                    _uiState.update { current ->
                                        val existing = current.batchProgress ?: BatchProgress(
                                            total = selectedIndexedEntries.size,
                                            processed = 0,
                                            succeeded = 0,
                                            failed = 0,
                                        )
                                        current.copy(
                                            batchProgress = existing.copy(
                                                processed = processed,
                                                succeeded = succeeded,
                                                failed = failed,
                                                currentTitle = currentTitle,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
                val batchMsg = buildString {
                    val queued = (succeeded - skipped).coerceAtLeast(0)
                    append(str(R.string.batch_summary_queued, queued, selectedIndexedEntries.size))
                    if (skipped > 0) append(str(R.string.batch_summary_skipped, skipped))
                    if (failed > 0) append(str(R.string.batch_summary_failed, failed))
                    append(str(R.string.batch_summary_saved_to, batchLocation))
                }
                _uiState.update {
                    it.copy(
                        batchProgress = null,
                        message = batchMsg,
                    )
                }
            } finally {
                batchProcessingJob = null
                _uiState.update { current ->
                    if (current.batchProgress != null) current.copy(batchProgress = null) else current
                }
            }
        }
    }

    private sealed interface BatchResolvedSlot {
        data class Skipped(val title: String) : BatchResolvedSlot
        data class Failed(val title: String) : BatchResolvedSlot
        data class Ready(
            val sourceUrl: String,
            val entryTitle: String,
            val primary: PreviewMediaItem,
            val chosen: MediaFormat?,
            val resolvedFileTitle: String,
        ) : BatchResolvedSlot
    }

    private fun resolveItemForDownload(
        item: PreviewMediaItem,
        formatId: String?,
        titleOverride: String? = null,
    ): PreviewMediaItem {
        val selected = item.formats.firstOrNull { it.formatId == formatId }
            ?: item.formats.firstOrNull { !it.isAudioOnly }
            ?: item.formats.firstOrNull()
            ?: return item

        val baseFileName = titleOverride?.takeIf { it.isNotBlank() }
            ?: item.fileName.substringBeforeLast(".", item.fileName).ifBlank {
                item.title
            }
        val newFileName = buildSafeFileName(
            title = baseFileName,
            ext = selected.ext,
            fallbackUrl = selected.mediaUrl,
            mimeType = selected.mimeType,
        )
        return item.copy(
            title = titleOverride?.takeIf { it.isNotBlank() } ?: item.title,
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
                mp3BitrateKbps = uiState.value.settings.preferredAudioQuality.mp3BitrateKbps,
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
                showToast(str(R.string.msg_skipped_item_exists, item.title))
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
                    str(R.string.download_item_n_of_m, item.description, index + 1, items.size)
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

    fun updatePreferredAudioQuality(quality: AudioQualityPreset) {
        viewModelScope.launch { settingsRepository.setPreferredAudioQuality(quality) }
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

    fun updateNumberPlaylistItems(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setNumberPlaylistItems(enabled) }
    }

    fun updateUsePlaylistSubfolder(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUsePlaylistSubfolder(enabled) }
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
            is SettingsEvent.PreferredAudioQualityChanged -> updatePreferredAudioQuality(event.quality)
            is SettingsEvent.FileConflictBehaviorChanged -> updateFileConflictBehavior(event.behavior)
            is SettingsEvent.DownloadSubtitlesChanged -> updateDownloadSubtitles(event.enabled)
            is SettingsEvent.DownloadThumbnailsChanged -> updateDownloadThumbnails(event.enabled)
            is SettingsEvent.DownloadDescriptionsChanged -> updateDownloadDescriptions(event.enabled)
            is SettingsEvent.PlaylistItemLimitChanged -> updatePlaylistItemLimit(event.limit)
            is SettingsEvent.NumberPlaylistItemsChanged -> updateNumberPlaylistItems(event.enabled)
            is SettingsEvent.UsePlaylistSubfolderChanged -> updateUsePlaylistSubfolder(event.enabled)
            SettingsEvent.SignInYouTube -> onSignInYouTube()
            SettingsEvent.ImportCookiesFile -> onImportCookiesFile()
            SettingsEvent.ImportCookiesClipboard -> {
                val clipText = clipboardTextProvider().orEmpty()
                if (clipText.isNotBlank()) {
                    importCookiesFromText(clipText)
                } else {
                    showMessage(str(R.string.msg_clipboard_empty))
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
            _uiState.update { it.copy(message = str(R.string.msg_download_cancelled)) }
        }
    }

    fun retryDownload(download: DownloadEntry) {
        val sourceUrl = download.sourceUrl
        if (sourceUrl.isNullOrBlank()) {
            _uiState.update {
                it.copy(message = str(R.string.msg_retry_no_source))
            }
            return
        }

        if (download.id in _uiState.value.retryingDownloadIds) {
            return
        }

        _uiState.update {
            it.copy(
                retryingDownloadIds = it.retryingDownloadIds + download.id,
                message = str(R.string.msg_retrying_download, download.title),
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
            _uiState.update { it.copy(message = str(R.string.msg_no_failed_to_retry)) }
            return
        }
        val failedIds = failed.map { it.id }.toSet()
        _uiState.update {
            it.copy(
                retryingDownloadIds = it.retryingDownloadIds + failedIds,
                message = plural(R.plurals.msg_retrying_failed, failed.size, failed.size),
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
            _uiState.update { it.copy(message = str(R.string.msg_no_failed_selected)) }
            return
        }
        val failedIds = failed.map { it.id }.toSet()
        _uiState.update {
            it.copy(
                retryingDownloadIds = it.retryingDownloadIds + failedIds,
                message = plural(R.plurals.msg_retrying_failed, failed.size, failed.size),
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
                reason = str(R.string.yt_auth_reason_download),
                retryDownload = download.copy(subfolder = subfolder),
            )
            _uiState.update { it.copy(message = str(R.string.msg_sign_in_to_retry)) }
        } else {
            _uiState.update { it.copy(message = str(R.string.msg_retry_no_playable_stream)) }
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
                        reason = str(R.string.yt_auth_reason_download_error, errorMsg),
                        retryDownload = download.copy(subfolder = resolvedSubfolder),
                    )
                }
                throw error
            }

            val primary = previewResult.items.firstOrNull()
                ?: throw IllegalArgumentException(str(R.string.msg_no_media_streams))

            // Older system downloads carry the number only in the file name, not in the title.
            val previousNumberedName = sequenceOf(
                download.title,
                (download.id as? DownloadId.Merge)
                    ?.let { MergeJobStore.snapshot()[it.jobId]?.outputFileName?.substringBeforeLast('.') },
                download.localUri
                    ?.let { android.net.Uri.decode(it) }
                    ?.substringAfterLast('/')
                    ?.substringBeforeLast('.'),
            ).firstOrNull { extractPlaylistNumberPrefix(it) != null }
            val preservedTitleOverride = applyPlaylistNumberPrefix(
                title = primary.title,
                previousName = previousNumberedName,
            )

            val preferAudioOnly = download.kind == MediaKind.Audio
            val preset = if (preferAudioOnly) {
                uiState.value.settings.preferredQuality
            } else {
                uiState.value.settings.preferredQuality.takeIf { it != QualityPreset.AskEveryTime }
                    ?: QualityPreset.BestQuality
            }
            val videoPref = uiState.value.settings.preferredVideoFormat
            val audioPref = uiState.value.settings.preferredAudioFormat

            val chosen = (if (preferAudioOnly) {
                chooseAudioOnlyFormat(primary.formats, audioPref, uiState.value.settings.preferredAudioQuality) {
                    chooseFormatForPreset(
                        formats = primary.formats,
                        preset = preset,
                        videoPref = videoPref,
                        audioPref = audioPref,
                        preferAudioOnly = true,
                    )
                }
            } else {
                // Keep the quality picked for the original download (#119); the settings preset is
                // only for jobs that didn't record one.
                val previousJob = (download.id as? DownloadId.Merge)?.let { MergeJobStore.snapshot()[it.jobId] }
                chooseFormatForRetry(
                    formats = primary.formats,
                    previousFormatId = previousJob?.formatId,
                    previousHeight = previousJob?.videoHeight,
                    videoPref = videoPref,
                    audioPref = audioPref,
                ) ?: chooseFormatForPreset(
                    formats = primary.formats,
                    preset = preset,
                    videoPref = videoPref,
                    audioPref = audioPref,
                    preferAudioOnly = false,
                )
            }) ?: primary.formats.firstOrNull()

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
                    outputTitleOverride = preservedTitleOverride,
                )
                _uiState.update {
                    it.copy(
                        currentScreen = AppScreen.Downloads,
                        message = str(R.string.msg_download_restarted, downloadLoc),
                    )
                }
            } else {
                val resolved = resolveItemForDownload(
                    item = primary,
                    formatId = chosen?.formatId,
                    titleOverride = preservedTitleOverride,
                )
                val directUrl = resolved.resolvedUrl.ifBlank { chosen?.mediaUrl.orEmpty() }
                if (directUrl.isBlank()) {
                    reportRetryWithoutPlayableStream(sourceUrl, download, resolvedSubfolder)
                    return
                }

                if (!downloadRepository.isAvailable) {
                    _uiState.update { it.copy(message = str(R.string.msg_download_service_unavailable_short)) }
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
                        message = str(R.string.msg_download_restarted, downloadLoc),
                    )
                }
            }
            refreshDownloads()
        } catch (e: Exception) {
            _uiState.update {
                it.copy(message = e.message ?: str(R.string.msg_restart_failed))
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
                        plural(R.plurals.msg_deleted_files, downloadIds.size, downloadIds.size)
                    } else {
                        plural(R.plurals.msg_removed_tracked, downloadIds.size, downloadIds.size, defaultDownloadLocation())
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
                    message = str(R.string.msg_cannot_regenerate),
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
                        it.copy(message = plural(R.plurals.msg_cookies_imported, count, count))
                    }
                    retryPendingAuthDownload()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(message = str(R.string.msg_cookies_import_failed, error.message.orEmpty()))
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
                        it.copy(message = plural(R.plurals.msg_cookies_saved, count, count))
                    }
                    retryPendingAuthDownload()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(message = str(R.string.msg_cookies_save_failed, error.message.orEmpty()))
                    }
                },
            )
        }
    }

    fun clearYouTubeCookies() {
        CookieHelper.clearCookies(appContext)
        refreshCookieStatus()
        _uiState.update {
            it.copy(message = str(R.string.msg_cookies_cleared))
        }
    }

    fun promptYouTubeAuth(reason: String? = null, retryDownload: DownloadEntry? = null) {
        if (retryDownload != null) {
            pendingAuthRetryDownload = retryDownload
        }
        _uiState.update {
            it.copy(
                showYouTubeAuthPrompt = true,
                youTubeAuthPromptReason = reason ?: str(R.string.yt_auth_reason_default),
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

    private companion object {
        const val BATCH_RESOLVE_CONCURRENCY = 2
    }
}

internal fun hasPlayableMediaUrls(format: MediaFormat?): Boolean {
    if (format == null) return false
    if (format.mediaUrl.isBlank()) return false
    if (format.requiresMerge && format.mergeAudio?.mediaUrl.isNullOrBlank()) return false
    return true
}
