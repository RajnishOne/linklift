package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.app.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.rjnsdev.linklift.app.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rjnsdev.linklift.engine.model.QualityPreset
import com.rjnsdev.linklift.app.ui.BatchQualityDialog
import com.rjnsdev.linklift.app.ui.FolderSelectionDialog
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccent
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccentBright
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftSurface
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextMuted
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary
import com.rjnsdev.linklift.app.util.estimateBatchStorageBytes
import com.rjnsdev.linklift.app.util.formatBytes
import com.rjnsdev.linklift.app.util.buildEffectiveBatchSubfolder
import com.rjnsdev.linklift.app.util.formatDuration
import com.rjnsdev.linklift.app.util.getAvailableDownloadStorageBytes
import com.rjnsdev.linklift.app.util.isBatchStorageLow

@Composable
internal fun BatchScreen(
    uiState: LinkLiftUiState,
    onToggleEntry: (Int) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    onDownload: () -> Unit,
    onSelectTargetSubfolder: (String) -> Unit,
    onCreateSubfolder: (String) -> Unit,
    onAudioOnlyToggled: (Boolean) -> Unit = {},
    onNumberItemsToggled: (Boolean) -> Unit = {},
    onUsePlaylistSubfolderToggled: (Boolean) -> Unit = {},
    onOpenQualityDialog: () -> Unit = {},
    onSelectQualityPreset: (QualityPreset) -> Unit = {},
    onDismissQualityDialog: () -> Unit = {},
    onOpenAudioDialog: () -> Unit = {},
    onSelectAudioOptions: (AudioFormatPreference, AudioQualityPreset) -> Unit = { _, _ -> },
    onDismissAudioDialog: () -> Unit = {},
) {
    val batch = uiState.batch ?: return
    val selected = uiState.selectedBatchIndices
    val selectedCount = selected.size
    val progress = uiState.batchProgress
    val isProcessing = progress?.isActive == true
    var showFolderDialog by remember { mutableStateOf(false) }
    var showLowStorageDialog by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val context = LocalContext.current

    val effectiveQualityPreset = uiState.batchQualityPreset
        ?: uiState.settings.preferredQuality.takeIf { it != QualityPreset.AskEveryTime }
        ?: QualityPreset.BestQuality

    val storageEstimate = remember(batch.entries, selected, uiState.batchAudioOnly, effectiveQualityPreset) {
        estimateBatchStorageBytes(
            entries = batch.entries,
            selectedIndices = selected,
            audioOnly = uiState.batchAudioOnly,
            qualityPreset = effectiveQualityPreset,
        )
    }
    // Free space is read off the main thread and refreshed on resume, when downloads start/finish
    // and when the estimate inputs change, so it never goes stale.
    var availableStorageBytes by remember { mutableStateOf<Long?>(null) }
    var storageRefreshTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) storageRefreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(
        storageRefreshTick,
        batch.sourceUrl,
        selectedCount,
        isProcessing,
        uiState.batchAudioOnly,
        effectiveQualityPreset,
    ) {
        availableStorageBytes = withContext(Dispatchers.IO) { getAvailableDownloadStorageBytes(context) }
    }
    val scope = rememberCoroutineScope()
    val isStorageLow = storageEstimate != null && isBatchStorageLow(storageEstimate.peakBytes, availableStorageBytes)
    // A blocking dialog on a mostly-guessed estimate is more annoying than useful.
    val shouldWarnLowStorage = isStorageLow && storageEstimate?.isReliable == true

    val triggerDownload: () -> Unit = {
        if (isProcessing || storageEstimate == null) {
            onDownload()
        } else {
            scope.launch {
                // Re-read fresh free space right before deciding.
                val fresh = withContext(Dispatchers.IO) { getAvailableDownloadStorageBytes(context) }
                availableStorageBytes = fresh
                if (storageEstimate.isReliable && fresh != null && storageEstimate.peakBytes > fresh) {
                    showLowStorageDialog = true
                } else {
                    onDownload()
                }
            }
        }
    }

    if (showLowStorageDialog && storageEstimate != null && availableStorageBytes != null) {
        AlertDialog(
            onDismissRequest = { showLowStorageDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = LinkLiftSurface,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = Color(0xFFFFB74D),
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.batch_low_storage_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                )
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.batch_low_storage_desc,
                        "~${formatBytes(storageEstimate.peakBytes)}",
                        formatBytes(availableStorageBytes),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinkLiftTextSecondary,
                )
            },
            confirmButton = {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!uiState.batchAudioOnly) {
                        Button(
                            onClick = {
                                showLowStorageDialog = false
                                onOpenQualityDialog()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF0F0F0F),
                            ),
                        ) {
                            Text(stringResource(R.string.batch_lower_quality))
                        }
                        TextButton(
                            onClick = {
                                showLowStorageDialog = false
                                onAudioOnlyToggled(true)
                            },
                        ) {
                            Text(stringResource(R.string.batch_switch_to_audio), color = Color.White)
                        }
                    } else {
                        Button(
                            onClick = { showLowStorageDialog = false },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF0F0F0F),
                            ),
                        ) {
                            Text(stringResource(R.string.batch_cancel))
                        }
                    }
                    // Override action: visually distinct and separated from the safe actions.
                    TextButton(
                        onClick = {
                            showLowStorageDialog = false
                            onDownload()
                        },
                    ) {
                        Text(
                            stringResource(R.string.batch_download_anyway),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            dismissButton = {
                if (!uiState.batchAudioOnly) {
                    TextButton(onClick = { showLowStorageDialog = false }) {
                        Text(stringResource(R.string.batch_cancel), color = LinkLiftTextSecondary)
                    }
                }
            },
        )
    }

    if (showFolderDialog) {
        FolderSelectionDialog(
            title = stringResource(R.string.batch_choose_folder),
            selectedSubfolder = uiState.targetSubfolder,
            availableSubfolders = uiState.settings.customSubfolders,
            onSelectSubfolder = onSelectTargetSubfolder,
            onCreateSubfolder = onCreateSubfolder,
            onDismissRequest = { showFolderDialog = false },
        )
    }

    if (uiState.showBatchQualityDialog) {
        val currentPreset = uiState.batchQualityPreset
            ?: uiState.settings.preferredQuality.takeIf { it != QualityPreset.AskEveryTime }
            ?: QualityPreset.BestQuality

        BatchQualityDialog(
            selectedPreset = currentPreset,
            onSelectPreset = onSelectQualityPreset,
            onDismissRequest = onDismissQualityDialog,
        )
    }

    val effectiveSubfolder = buildEffectiveBatchSubfolder(
        baseSubfolder = uiState.targetSubfolder.takeIf { it.isNotBlank() } ?: uiState.settings.downloadSubfolder,
        playlistTitle = batch.title.ifBlank { batch.uploader },
        usePlaylistSubfolder = uiState.batchUsePlaylistSubfolder && batch.source == BatchSource.Playlist,
    )

    if (uiState.showBatchAudioDialog) {
        val currentAudioFormat = uiState.batchAudioFormat ?: uiState.settings.preferredAudioFormat
        val currentAudioQuality = uiState.batchAudioQuality ?: uiState.settings.preferredAudioQuality

        BatchAudioDialog(
            selectedFormat = currentAudioFormat,
            selectedQuality = currentAudioQuality,
            onConfirm = onSelectAudioOptions,
            onDismissRequest = onDismissAudioDialog,
        )
    }

    val destinationPath = if (effectiveSubfolder.isBlank()) {
        "Download/LinkLift"
    } else {
        "Download/LinkLift/$effectiveSubfolder"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, top = 14.dp, end = 14.dp, bottom = if (selectedCount > 0) 84.dp else 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                NeonCard(contentPadding = PaddingValues(14.dp), shape = RoundedCornerShape(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = batch.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.8f),
                                )
                                Text(
                                    text = batch.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = when (batch.source) {
                                    BatchSource.Playlist -> Icons.Rounded.PlayCircleOutline
                                    BatchSource.BulkPaste -> Icons.Rounded.Collections
                                },
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        if (batch.uploader.isNotBlank()) {
                            Text(
                                text = batch.uploader,
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                            )
                        }
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            InfoChip(title = "${batch.returnedCount}", value = stringResource(R.string.batch_items_shown), compact = true)
                            if (batch.totalCount > batch.returnedCount) {
                                InfoChip(title = "${batch.totalCount}", value = stringResource(R.string.batch_total_available), compact = true)
                            }
                            InfoChip(title = "$selectedCount", value = stringResource(R.string.batch_selected), compact = true)
                            if (storageEstimate != null) {
                                InfoChip(
                                    title = "~${formatBytes(storageEstimate.estimatedBytes)}",
                                    value = stringResource(
                                        if (storageEstimate.isPartial) R.string.batch_est_size_partial else R.string.batch_est_size,
                                    ),
                                    compact = true,
                                )
                            }
                        }
                        if (batch.isTruncated) {
                            Text(
                                text = stringResource(R.string.batch_showing_first, batch.returnedCount, batch.totalCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                            )
                        }
                        if (batch.entries.size > BATCH_AUTO_SELECT_LIMIT) {
                            Text(
                                text = stringResource(R.string.batch_large_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                            )
                        }
                    }
                }
            }

            if (progress != null) {
                item {
                    NeonCard(contentPadding = PaddingValues(14.dp), shape = RoundedCornerShape(18.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (isProcessing) stringResource(R.string.batch_resolving_links) else stringResource(R.string.batch_complete),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                            LinearProgressIndicator(
                                progress = {
                                    if (progress.total <= 0) 0f
                                    else (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.08f),
                            )
                            Text(
                                text = "${progress.processed} of ${progress.total} • ${progress.succeeded} queued • ${progress.failed} failed",
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                            )
                            progress.currentTitle?.takeIf { isProcessing && it.isNotBlank() }?.let { title ->
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LinkLiftTextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            item {
                NeonCard(contentPadding = PaddingValues(12.dp), shape = RoundedCornerShape(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.batch_format),
                            style = MaterialTheme.typography.labelMedium,
                            color = LinkLiftTextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val isAudio = uiState.batchAudioOnly
                            val videoSubtitle = when {
                                uiState.batchQualityPreset != null -> uiState.batchQualityPreset.label
                                uiState.settings.preferredQuality == QualityPreset.AskEveryTime -> stringResource(R.string.batch_ask_every_time)
                                else -> uiState.settings.preferredQuality.label
                            }

                            // Video option
                            Surface(
                                onClick = {
                                    if (!isProcessing) {
                                        if (isAudio) {
                                            onAudioOnlyToggled(false)
                                        } else {
                                            onOpenQualityDialog()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = if (!isAudio) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                border = BorderStroke(
                                    1.dp,
                                    if (!isAudio) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Videocam,
                                        contentDescription = stringResource(R.string.batch_video),
                                        tint = if (!isAudio) Color.White else LinkLiftTextSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.batch_video),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = if (!isAudio) FontWeight.Bold else FontWeight.Medium,
                                            color = if (!isAudio) Color.White else LinkLiftTextSecondary,
                                        )
                                        Text(
                                            text = videoSubtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = LinkLiftTextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (!isAudio) {
                                        Icon(
                                            imageVector = Icons.Rounded.Tune,
                                            contentDescription = stringResource(R.string.batch_change_quality),
                                            tint = Color.White.copy(alpha = 0.7f),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }

                            // Audio option
                            val audioFormatLabel = (uiState.batchAudioFormat ?: uiState.settings.preferredAudioFormat).label
                            val audioQualityLabel = stringResource((uiState.batchAudioQuality ?: uiState.settings.preferredAudioQuality).labelRes)
                            Surface(
                                onClick = {
                                    if (!isProcessing) {
                                        if (!isAudio) {
                                            onAudioOnlyToggled(true)
                                        } else {
                                            onOpenAudioDialog()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = if (isAudio) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isAudio) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Audiotrack,
                                        contentDescription = stringResource(R.string.batch_audio_only),
                                        tint = if (isAudio) Color.White else LinkLiftTextSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.batch_audio_only),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = if (isAudio) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isAudio) Color.White else LinkLiftTextSecondary,
                                        )
                                        Text(
                                            text = "$audioFormatLabel • $audioQualityLabel",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = LinkLiftTextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (isAudio) {
                                        Icon(
                                            imageVector = Icons.Rounded.Tune,
                                            contentDescription = stringResource(R.string.batch_change_audio_options),
                                            tint = Color.White.copy(alpha = 0.7f),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (shouldWarnLowStorage && storageEstimate != null && availableStorageBytes != null && !isProcessing) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFFFB74D).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.45f)),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = Color(0xFFFFB74D),
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = stringResource(R.string.batch_low_storage_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFFFE0B2),
                                )
                            }
                            Text(
                                text = stringResource(
                                    R.string.batch_low_storage_desc,
                                    "~${formatBytes(storageEstimate.peakBytes)}",
                                    formatBytes(availableStorageBytes),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                            )
                            if (!uiState.batchAudioOnly) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = onOpenQualityDialog,
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(stringResource(R.string.batch_lower_quality), style = MaterialTheme.typography.labelMedium, color = Color.White)
                                    }
                                    OutlinedButton(
                                        onClick = { onAudioOnlyToggled(true) },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(stringResource(R.string.batch_switch_to_audio), style = MaterialTheme.typography.labelMedium, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // PRIMARY ACTIONS MOVED TO TOP!
            item {
                NeonCard(contentPadding = PaddingValues(12.dp), shape = RoundedCornerShape(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = triggerDownload,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            enabled = !isProcessing && selectedCount > 0,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF0F0F0F),
                                disabledContainerColor = Color.White.copy(alpha = 0.12f),
                                disabledContentColor = LinkLiftTextMuted,
                            ),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(
                                imageVector = if (uiState.batchAudioOnly) Icons.Rounded.Audiotrack else Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                tint = if (!isProcessing && selectedCount > 0) Color(0xFF0F0F0F) else LinkLiftTextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isProcessing) {
                                    stringResource(R.string.batch_queuing)
                                } else if (selectedCount > 0) {
                                    val kindLabel = if (uiState.batchAudioOnly) "audio" else "item"
                                    pluralStringResource(R.plurals.batch_download_selected, selectedCount, selectedCount, kindLabel)
                                } else {
                                    stringResource(R.string.batch_select_items_to_download)
                                },
                                color = if (!isProcessing && selectedCount > 0) Color(0xFF0F0F0F) else LinkLiftTextMuted,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        DownloadDestinationChip(
                            destinationPath = destinationPath,
                            onClick = { if (!isProcessing) showFolderDialog = true },
                        )

                        if (batch.source == BatchSource.Playlist) {
                            BatchOptionToggleRow(
                                label = stringResource(R.string.batch_number_items),
                                checked = uiState.batchNumberItems,
                                enabled = !isProcessing,
                                onCheckedChange = onNumberItemsToggled,
                            )

                            BatchOptionToggleRow(
                                label = stringResource(R.string.batch_use_playlist_subfolder),
                                checked = uiState.batchUsePlaylistSubfolder,
                                enabled = !isProcessing,
                                onCheckedChange = onUsePlaylistSubfolderToggled,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = onSelectAll,
                                    enabled = !isProcessing && selectedCount < batch.entries.size,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text("Select all (${batch.entries.size})", style = MaterialTheme.typography.labelMedium)
                                }
                                TextButton(
                                    onClick = onClear,
                                    enabled = !isProcessing && selectedCount > 0,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(stringResource(R.string.batch_clear), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            TextButton(
                                onClick = onCancel,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(if (isProcessing) stringResource(R.string.batch_stop) else stringResource(R.string.batch_cancel), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.batch_entries_count, batch.entries.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = LinkLiftTextSecondary,
                    )
                    Text(
                        text = stringResource(R.string.batch_selected_count, selectedCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
            }

            itemsIndexed(
                items = batch.entries,
                // Index prefix keeps keys unique: pasted/playlist entries may repeat a URL.
                key = { index, entry -> "$index-${entry.sourceUrl}" },
            ) { index, entry ->
                BatchEntryRow(
                    entry = entry,
                    isChecked = index in selected,
                    isProcessing = isProcessing,
                    onCheckedChange = { onToggleEntry(index) },
                )
            }
        }

        // Sticky bottom download pill when scrolled past top controls
        // Only the scroll position is snapshot state; selectedCount / isProcessing are plain
        // values, so they're combined outside derivedStateOf to always use the latest values.
        val scrolledPastControls by remember {
            derivedStateOf { listState.firstVisibleItemIndex > 3 }
        }
        AnimatedVisibility(
            visible = scrolledPastControls && selectedCount > 0 && !isProcessing,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF1E1E1E),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                shadowElevation = 8.dp,
            ) {
                Button(
                    onClick = triggerDownload,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF0F0F0F),
                    ),
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = if (uiState.batchAudioOnly) Icons.Rounded.Audiotrack else Icons.Rounded.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val kindLabel = if (uiState.batchAudioOnly) "audio" else "item"
                    Text(
                        text = pluralStringResource(R.plurals.batch_download_selected, selectedCount, selectedCount, kindLabel),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchOptionToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) LinkLiftTextSecondary else LinkLiftTextMuted,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0F0F0F),
                checkedTrackColor = Color.White,
                uncheckedThumbColor = LinkLiftTextSecondary,
                uncheckedTrackColor = LinkLiftCard,
            ),
        )
    }
}

@Composable
private fun BatchEntryRow(
    entry: LinkBatchEntry,
    isChecked: Boolean,
    isProcessing: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    NeonCard(
        modifier = if (isProcessing) Modifier else Modifier.clickable { onCheckedChange(!isChecked) },
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
    ) {
        val platform = getPlatformBrand(entry.sourceUrl, entry.host)
        val brandColor = platform?.color ?: Color.White
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = RoundedCornerShape(10.dp),
                color = brandColor.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, brandColor.copy(alpha = 0.45f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = platform?.icon ?: Icons.Rounded.PlayCircleOutline,
                        contentDescription = null,
                        tint = brandColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaLine = buildList {
                    if (entry.uploader.isNotBlank()) add(entry.uploader)
                    entry.durationMs?.let { add(formatDuration(it)) }
                    if (entry.host.isNotBlank()) add(entry.host)
                }.joinToString(" • ")
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = LinkLiftTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = entry.sourceUrl,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = LinkLiftTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Checkbox(
                checked = isChecked,
                onCheckedChange = onCheckedChange,
                enabled = !isProcessing,
                modifier = Modifier.size(24.dp),
                colors = CheckboxDefaults.colors(
                    checkedColor = Color.White,
                    checkmarkColor = Color(0xFF0F0F0F),
                    uncheckedColor = LinkLiftTextSecondary,
                ),
            )
        }
    }
}
