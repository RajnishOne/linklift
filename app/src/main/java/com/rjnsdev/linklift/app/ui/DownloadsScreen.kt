@file:OptIn(ExperimentalLayoutApi::class)

package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.app.*

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.rjnsdev.linklift.app.R
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.rjnsdev.linklift.app.linkLiftListContentPadding
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccent
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccentBright
import com.rjnsdev.linklift.app.ui.theme.LinkLiftBackground
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftError
import com.rjnsdev.linklift.app.ui.theme.LinkLiftSuccess
import com.rjnsdev.linklift.app.ui.theme.LinkLiftSurface
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextMuted
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary
import com.rjnsdev.linklift.app.ui.theme.LinkLiftYouTubeRed
import com.rjnsdev.linklift.app.ui.theme.LinkLiftYouTubeRedBright
import com.rjnsdev.linklift.app.util.needsYouTubeSignIn
import com.rjnsdev.linklift.app.util.copyTextToClipboard
import com.rjnsdev.linklift.app.util.downloadStateLabel
import com.rjnsdev.linklift.app.util.formatBytes
import com.rjnsdev.linklift.app.util.isDownloadedMediaAvailable
import com.rjnsdev.linklift.app.util.openDownloadedFile
import com.rjnsdev.linklift.app.util.resolvableDownloadedUri
import com.rjnsdev.linklift.app.util.shareDownloadedFile

private enum class DownloadFilterTab {
    All,
    Queue,
    Completed,
    Failed,
}

private fun DownloadState.isQueueActive(): Boolean =
    this == DownloadState.Downloading ||
        this == DownloadState.Queued ||
        this == DownloadState.Paused

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsScreen(
    downloads: List<DownloadEntry>,
    onRemoveTracked: (Set<DownloadId>) -> Unit = {},
    onDeleteDownloads: (Set<DownloadId>, Boolean) -> Unit = { ids, _ -> onRemoveTracked(ids) },
    onRegenerateTracked: (String?) -> Unit,
    onCancelDownload: (DownloadId) -> Unit,
    onRetryDownload: (DownloadEntry) -> Unit = {},
    onRetryAllFailed: () -> Unit = {},
    onRetrySelected: (Set<DownloadId>) -> Unit = {},
    onPromptYouTubeAuth: (DownloadEntry) -> Unit = {},
    hasYouTubeCookies: Boolean = false,
    retryingDownloadIds: Set<DownloadId> = emptySet(),
    batchProgress: BatchProgress? = null,
    onCancelBatch: () -> Unit = {},
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableStateOf(DownloadFilterTab.All) }
    var viewerDownload by remember { mutableStateOf<DownloadEntry?>(null) }
    var missingMediaDialogDownload by remember { mutableStateOf<DownloadEntry?>(null) }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<DownloadId>()) }
    var showDeleteConfirmationDialog by rememberSaveable { mutableStateOf(false) }
    var showCancelQueuedDialog by rememberSaveable { mutableStateOf(false) }
    val searchFiltered = remember(downloads, query) {
        if (query.isBlank()) downloads else downloads.filter {
            it.title.contains(query, ignoreCase = true) || it.description.contains(query, ignoreCase = true)
        }
    }
    // Queue position reflects FIFO enqueue order (oldest queued item = #1), not the descending list sort.
    val queuePositionById = remember(downloads) {
        downloads
            .filter { it.state == DownloadState.Queued }
            .sortedWith(compareBy<DownloadEntry> { it.updatedAt }.thenBy { it.id.toString() })
            .mapIndexed { index, entry -> entry.id to (index + 1) }
            .toMap()
    }
    val activeQueueDownloads = remember(searchFiltered, queuePositionById) {
        searchFiltered
            .filter { it.state.isQueueActive() }
            .sortedWith(
                compareBy<DownloadEntry>(
                    {
                        when (it.state) {
                            DownloadState.Downloading -> 0
                            DownloadState.Paused -> 1
                            DownloadState.Queued -> 2
                            else -> 3
                        }
                    },
                    { if (it.state == DownloadState.Queued) queuePositionById[it.id] ?: Int.MAX_VALUE else 0 },
                    { -it.updatedAt },
                ),
            )
    }
    val historyDownloads = remember(searchFiltered) {
        searchFiltered.filterNot { it.state.isQueueActive() }
    }
    val visibleQueuedDownloads = remember(searchFiltered) {
        searchFiltered.filter { it.state == DownloadState.Queued }
    }
    val filtered = remember(searchFiltered, activeQueueDownloads, selectedTab) {
        when (selectedTab) {
            DownloadFilterTab.All -> searchFiltered
            DownloadFilterTab.Queue -> activeQueueDownloads
            DownloadFilterTab.Completed -> searchFiltered.filter { it.state == DownloadState.Completed }
            DownloadFilterTab.Failed -> searchFiltered.filter { it.state == DownloadState.Failed }
        }
    }
    val visibleIds = remember(filtered) { filtered.map { it.id }.toSet() }
    val failedDownloads = remember(downloads) { downloads.filter { it.state == DownloadState.Failed } }
    val totalQueueCount = remember(downloads) { downloads.count { it.state.isQueueActive() } }
    val completedCount = remember(downloads) { downloads.count { it.state == DownloadState.Completed } }
    val filteredActiveCount = remember(activeQueueDownloads) {
        activeQueueDownloads.count { it.state == DownloadState.Downloading }
    }
    val filteredPausedCount = remember(activeQueueDownloads) {
        activeQueueDownloads.count { it.state == DownloadState.Paused }
    }
    val filteredQueuedCount = visibleQueuedDownloads.size

    val openDownload: (DownloadEntry) -> Unit = { download ->
        if (isDownloadedMediaAvailable(context, download.localUri)) {
            viewerDownload = download
        } else {
            missingMediaDialogDownload = download
        }
    }
    val shareDownload: (DownloadEntry) -> Unit = { download ->
        if (isDownloadedMediaAvailable(context, download.localUri)) {
            shareDownloadedFile(
                context = context,
                localUri = download.localUri,
                mimeType = download.mimeType,
                title = download.title,
            )
        } else {
            missingMediaDialogDownload = download
        }
    }
    val copyDownloadLink: (String) -> Unit = { url ->
        copyTextToClipboard(context, url, "Link")
    }

    LaunchedEffect(downloads, visibleIds) {
        val validIds = downloads.map { it.id }.toSet()
        selectedIds = selectedIds.intersect(validIds).intersect(visibleIds)
        if (selectionMode && validIds.isEmpty()) {
            selectionMode = false
            showDeleteConfirmationDialog = false
        }
    }

    if (showCancelQueuedDialog && visibleQueuedDownloads.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showCancelQueuedDialog = false },
            title = { Text(stringResource(R.string.downloads_cancel_queued_title)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.downloads_cancel_queued_message,
                        visibleQueuedDownloads.size,
                        visibleQueuedDownloads.size,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        visibleQueuedDownloads.forEach { onCancelDownload(it.id) }
                        showCancelQueuedDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinkLiftError,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(stringResource(R.string.downloads_cancel_queued_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelQueuedDialog = false }) {
                    Text(stringResource(R.string.downloads_keep_queued))
                }
            },
        )
    }

    viewerDownload?.let { download ->
        DownloadedFileViewer(
            download = download,
            onDismiss = { viewerDownload = null },
        )
    }

    missingMediaDialogDownload?.let { download: DownloadEntry ->
        DownloadedMediaDeletedDialog(
            download = download,
            onDismiss = { missingMediaDialogDownload = null },
            onReanalyze = {
                missingMediaDialogDownload = null
                onRegenerateTracked(download.sourceUrl)
            },
        )
    }

    if (showDeleteConfirmationDialog && selectedIds.isNotEmpty()) {
        DeleteDownloadsConfirmationDialog(
            count = selectedIds.size,
            onDismiss = { showDeleteConfirmationDialog = false },
            onConfirm = { deleteFilesFromStorage ->
                onDeleteDownloads(selectedIds, deleteFilesFromStorage)
                showDeleteConfirmationDialog = false
                selectionMode = false
                selectedIds = emptySet()
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = linkLiftListContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (batchProgress != null && batchProgress.isActive) {
            item {
                NeonCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.downloads_resolving_batch,
                                    batchProgress.processed,
                                    batchProgress.total,
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                            )
                            TextButton(onClick = onCancelBatch) {
                                Text(stringResource(R.string.downloads_cancel_batch), color = LinkLiftError)
                            }
                        }
                        batchProgress.currentTitle?.takeIf { it.isNotBlank() }?.let { title ->
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val fraction = if (batchProgress.total > 0) {
                            batchProgress.processed.toFloat() / batchProgress.total.toFloat()
                        } else {
                            0f
                        }
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = LinkLiftAccent,
                            trackColor = Color.White.copy(alpha = 0.08f),
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = LinkLiftTextSecondary,
                    )
                },
                placeholder = { Text(stringResource(R.string.downloads_search_placeholder)) },
                colors = linkFieldColors(),
            )
        }

        item {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedTab == DownloadFilterTab.All,
                    onClick = { selectedTab = DownloadFilterTab.All },
                    label = { Text(stringResource(R.string.downloads_tab_all, downloads.size)) },
                )
                FilterChip(
                    selected = selectedTab == DownloadFilterTab.Queue,
                    onClick = { selectedTab = DownloadFilterTab.Queue },
                    label = {
                        Text(
                            if (totalQueueCount > 0) {
                                stringResource(R.string.downloads_tab_queue_count, totalQueueCount)
                            } else {
                                stringResource(R.string.downloads_tab_queue)
                            },
                        )
                    },
                )
                FilterChip(
                    selected = selectedTab == DownloadFilterTab.Completed,
                    onClick = { selectedTab = DownloadFilterTab.Completed },
                    label = { Text(stringResource(R.string.downloads_tab_completed, completedCount)) },
                )
                FilterChip(
                    selected = selectedTab == DownloadFilterTab.Failed,
                    onClick = { selectedTab = DownloadFilterTab.Failed },
                    label = { Text(stringResource(R.string.downloads_tab_failed, failedDownloads.size)) },
                )
            }
        }

        item {
            val queueSummary = if (filteredPausedCount > 0) {
                stringResource(
                    R.string.downloads_queue_summary_with_paused,
                    filteredActiveCount,
                    filteredPausedCount,
                    filteredQueuedCount,
                )
            } else {
                stringResource(
                    R.string.downloads_queue_summary,
                    filteredActiveCount,
                    filteredQueuedCount,
                )
            }
            val headerTitle = when (selectedTab) {
                DownloadFilterTab.All -> stringResource(R.string.downloads_header_tracked)
                DownloadFilterTab.Queue -> stringResource(R.string.downloads_header_queue)
                DownloadFilterTab.Completed -> stringResource(R.string.downloads_header_completed)
                DownloadFilterTab.Failed -> stringResource(R.string.downloads_header_failed)
            }
            val headerAction = if (selectedTab == DownloadFilterTab.Queue) {
                queueSummary
            } else {
                pluralStringResource(R.plurals.downloads_item_count, filtered.size, filtered.size)
            }
            SectionHeader(
                title = headerTitle,
                action = headerAction,
            )
        }

        if (downloads.isNotEmpty()) {
            item {
                NeonCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = if (selectionMode) {
                                "${selectedIds.size} item${if (selectedIds.size == 1) "" else "s"} selected."
                            } else {
                                "Manage tracked downloads or delete files to free up device storage."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = LinkLiftTextSecondary,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (selectionMode) {
                                val selectedFailedCount = remember(downloads, selectedIds) {
                                    downloads.count { it.id in selectedIds && it.state == DownloadState.Failed }
                                }
                                if (selectedFailedCount > 0) {
                                    Button(
                                        onClick = { onRetrySelected(selectedIds) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkLiftAccent,
                                            contentColor = Color.Black,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Retry failed ($selectedFailedCount)")
                                    }
                                }
                                TextButton(
                                    onClick = { selectedIds = selectedIds + visibleIds },
                                    enabled = visibleIds.any { it !in selectedIds },
                                ) {
                                    Text(stringResource(R.string.downloads_select_all))
                                }
                                TextButton(
                                    onClick = { selectedIds = emptySet() },
                                    enabled = selectedIds.isNotEmpty(),
                                ) {
                                    Text(stringResource(R.string.downloads_clear_selection))
                                }
                                TextButton(
                                    onClick = {
                                        selectionMode = false
                                        selectedIds = emptySet()
                                    },
                                ) {
                                    Text("Cancel")
                                }
                                OutlinedButton(
                                    onClick = {
                                        showDeleteConfirmationDialog = true
                                    },
                                    enabled = selectedIds.isNotEmpty(),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (selectedIds.isNotEmpty()) LinkLiftError else LinkLiftTextMuted,
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selectedIds.isNotEmpty()) LinkLiftError.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.1f),
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Delete selected")
                                }
                            } else {
                                if (failedDownloads.isNotEmpty()) {
                                    Button(
                                        onClick = onRetryAllFailed,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkLiftAccent,
                                            contentColor = Color.Black,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Retry all failed (${failedDownloads.size})")
                                    }
                                }
                                if (visibleQueuedDownloads.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { showCancelQueuedDialog = true },
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = LinkLiftError,
                                        ),
                                        border = BorderStroke(1.dp, LinkLiftError.copy(alpha = 0.45f)),
                                    ) {
                                        Text(stringResource(R.string.downloads_cancel_queued, visibleQueuedDownloads.size))
                                    }
                                }
                                OutlinedButton(onClick = { selectionMode = true }) {
                                    Text("Select items to delete")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                val emptyTitle = if (selectedTab == DownloadFilterTab.Queue) {
                    stringResource(R.string.downloads_queue_empty_title)
                } else {
                    stringResource(R.string.downloads_empty_title)
                }
                val emptySubtitle = if (selectedTab == DownloadFilterTab.Queue) {
                    stringResource(R.string.downloads_queue_empty_subtitle)
                } else {
                    stringResource(R.string.downloads_empty_subtitle)
                }
                EmptyStateCard(
                    icon = Icons.Rounded.CloudDownload,
                    title = emptyTitle,
                    subtitle = emptySubtitle,
                )
            }
        } else if (selectedTab == DownloadFilterTab.All && activeQueueDownloads.isNotEmpty()) {
            item {
                val queueSummary = if (filteredPausedCount > 0) {
                    stringResource(
                        R.string.downloads_queue_summary_with_paused,
                        filteredActiveCount,
                        filteredPausedCount,
                        filteredQueuedCount,
                    )
                } else {
                    stringResource(
                        R.string.downloads_queue_summary,
                        filteredActiveCount,
                        filteredQueuedCount,
                    )
                }
                SectionHeader(
                    title = stringResource(R.string.downloads_header_queue),
                    action = queueSummary,
                )
            }
            downloadDetailItems(
                items = activeQueueDownloads,
                queuePositionById = queuePositionById,
                retryingDownloadIds = retryingDownloadIds,
                selectionMode = selectionMode,
                selectedIds = selectedIds,
                onOpen = openDownload,
                onShare = shareDownload,
                onCopyLink = copyDownloadLink,
                onCancelDownload = onCancelDownload,
                onRetryDownload = onRetryDownload,
                onPromptYouTubeAuth = onPromptYouTubeAuth,
                hasYouTubeCookies = hasYouTubeCookies,
                onSelectionChanged = { id, checked ->
                    selectedIds = if (checked) selectedIds + id else selectedIds - id
                },
            )
            if (historyDownloads.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = stringResource(R.string.downloads_header_history),
                        action = pluralStringResource(
                            R.plurals.downloads_item_count,
                            historyDownloads.size,
                            historyDownloads.size,
                        ),
                    )
                }
                downloadDetailItems(
                    items = historyDownloads,
                    queuePositionById = emptyMap(),
                    retryingDownloadIds = retryingDownloadIds,
                    selectionMode = selectionMode,
                    selectedIds = selectedIds,
                    onOpen = openDownload,
                    onShare = shareDownload,
                    onCopyLink = copyDownloadLink,
                    onCancelDownload = onCancelDownload,
                    onRetryDownload = onRetryDownload,
                    onPromptYouTubeAuth = onPromptYouTubeAuth,
                    hasYouTubeCookies = hasYouTubeCookies,
                    onSelectionChanged = { id, checked ->
                        selectedIds = if (checked) selectedIds + id else selectedIds - id
                    },
                )
            }
        } else {
            downloadDetailItems(
                items = filtered,
                queuePositionById = queuePositionById,
                retryingDownloadIds = retryingDownloadIds,
                selectionMode = selectionMode,
                selectedIds = selectedIds,
                onOpen = openDownload,
                onShare = shareDownload,
                onCopyLink = copyDownloadLink,
                onCancelDownload = onCancelDownload,
                onRetryDownload = onRetryDownload,
                onPromptYouTubeAuth = onPromptYouTubeAuth,
                hasYouTubeCookies = hasYouTubeCookies,
                onSelectionChanged = { id, checked ->
                    selectedIds = if (checked) selectedIds + id else selectedIds - id
                },
            )
        }
    }
}

private fun LazyListScope.downloadDetailItems(
    items: List<DownloadEntry>,
    queuePositionById: Map<DownloadId, Int>,
    retryingDownloadIds: Set<DownloadId>,
    selectionMode: Boolean,
    selectedIds: Set<DownloadId>,
    onOpen: (DownloadEntry) -> Unit,
    onShare: (DownloadEntry) -> Unit,
    onCopyLink: (String) -> Unit,
    onCancelDownload: (DownloadId) -> Unit,
    onRetryDownload: (DownloadEntry) -> Unit,
    onPromptYouTubeAuth: (DownloadEntry) -> Unit,
    hasYouTubeCookies: Boolean,
    onSelectionChanged: (DownloadId, Boolean) -> Unit,
) {
    items(
        items = items,
        key = { it.id },
    ) { item ->
        DownloadDetailCard(
            download = item,
            queuePosition = queuePositionById[item.id],
            onOpen = onOpen,
            onShare = onShare,
            onCopyLink = onCopyLink,
            onCancel = { onCancelDownload(item.id) },
            onRetry = { onRetryDownload(item) },
            onPromptYouTubeAuth = { onPromptYouTubeAuth(item) },
            hasYouTubeCookies = hasYouTubeCookies,
            isRetrying = item.id in retryingDownloadIds,
            selectionMode = selectionMode,
            selected = item.id in selectedIds,
            onSelectionChanged = { checked -> onSelectionChanged(item.id, checked) },
        )
    }
}

@Composable
private fun DownloadDetailCard(
    download: DownloadEntry,
    queuePosition: Int? = null,
    onOpen: (DownloadEntry) -> Unit,
    onShare: (DownloadEntry) -> Unit = {},
    onCopyLink: (String) -> Unit = {},
    onCancel: () -> Unit,
    onRetry: () -> Unit = {},
    onPromptYouTubeAuth: () -> Unit = {},
    hasYouTubeCookies: Boolean = false,
    isRetrying: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onSelectionChanged: (Boolean) -> Unit = {},
) {
    val canOpen = download.state == DownloadState.Completed
    val isActive = download.state == DownloadState.Queued ||
        download.state == DownloadState.Downloading ||
        download.state == DownloadState.Paused
    NeonCard(
        modifier = when {
            selectionMode -> Modifier.clickable { onSelectionChanged(!selected) }
            canOpen -> Modifier.clickable { onOpen(download) }
            else -> Modifier
        },
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DownloadDetailCardHeader(
                title = download.title,
                description = download.description,
                kind = download.kind,
                state = download.state,
                selectionMode = selectionMode,
                selected = selected,
                onSelectionChanged = onSelectionChanged,
            )
            key(download.progress, download.downloadedBytes, download.totalBytes, download.state) {
                DownloadDetailCardProgress(
                    state = download.state,
                    progress = download.progress,
                    downloadedBytes = download.downloadedBytes,
                    totalBytes = download.totalBytes,
                    queuePosition = queuePosition,
                    selectionMode = selectionMode,
                    isActive = isActive,
                    sourceUrl = download.sourceUrl,
                    onCancel = onCancel,
                )
            }

            if (download.state == DownloadState.Failed) {
                if (needsYouTubeSignIn(download, hasYouTubeCookies)) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPromptYouTubeAuth() },
                        shape = RoundedCornerShape(12.dp),
                        color = LinkLiftYouTubeRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, LinkLiftYouTubeRed.copy(alpha = 0.45f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = LinkLiftYouTubeRed,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "YouTube Auth Required • Tap to Sign In",
                                style = MaterialTheme.typography.labelMedium,
                                color = LinkLiftYouTubeRedBright,
                            )
                        }
                    }
                }

                if (!selectionMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onRetry,
                            enabled = !isRetrying && !download.sourceUrl.isNullOrBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = 0.14f),
                                contentColor = Color.White,
                                disabledContainerColor = Color.White.copy(alpha = 0.06f),
                                disabledContentColor = LinkLiftTextMuted,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (!isRetrying && !download.sourceUrl.isNullOrBlank()) {
                                    Color.White.copy(alpha = 0.3f)
                                } else {
                                    Color.White.copy(alpha = 0.1f)
                                },
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            if (isRetrying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Retrying...",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Retry",
                                    tint = if (!download.sourceUrl.isNullOrBlank()) Color.White else LinkLiftTextMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Retry download",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (!download.sourceUrl.isNullOrBlank()) Color.White else LinkLiftTextMuted,
                                )
                            }
                        }

                        TextButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = LinkLiftTextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Dismiss",
                                style = MaterialTheme.typography.labelMedium,
                                color = LinkLiftTextMuted,
                            )
                        }
                    }
                }
            }

            if (download.state == DownloadState.Completed && !selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { onShare(download) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Share",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }

                    if (!download.sourceUrl.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onCopyLink(download.sourceUrl) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = "Copy link",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Copy link",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadDetailCardHeader(
    title: String,
    description: String,
    kind: MediaKind,
    state: DownloadState,
    selectionMode: Boolean,
    selected: Boolean,
    onSelectionChanged: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DownloadThumbnail(kind = kind, state = state, large = false)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ExpandableDescriptionText(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = LinkLiftTextSecondary,
            )
        }
        if (selectionMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { checked -> onSelectionChanged(checked) },
                colors = CheckboxDefaults.colors(
                    checkedColor = Color.White,
                    checkmarkColor = Color(0xFF0F0F0F),
                    uncheckedColor = LinkLiftTextSecondary,
                ),
            )
        }
    }
}

@Composable
private fun DownloadDetailCardProgress(
    state: DownloadState,
    progress: Float,
    downloadedBytes: Long,
    totalBytes: Long?,
    queuePosition: Int? = null,
    selectionMode: Boolean,
    isActive: Boolean,
    sourceUrl: String? = null,
    onCancel: () -> Unit,
) {
    val platform = getPlatformBrand(sourceUrl)
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (platform != null) {
            InfoChip(
                title = platform.name,
                value = "Platform",
                icon = platform.icon,
                compact = true,
            )
        }
        InfoChip(title = downloadStateLabel(state), value = "Status", compact = true)
        if (state == DownloadState.Queued && queuePosition != null) {
            InfoChip(
                title = stringResource(R.string.downloads_chip_queue_position, queuePosition),
                value = stringResource(R.string.downloads_chip_queue_label),
                compact = true,
            )
        }
        InfoChip(title = formatBytes(downloadedBytes), value = "Downloaded", compact = true)
        totalBytes?.let { InfoChip(title = formatBytes(it), value = "Total", compact = true) }
    }

    LinearProgressIndicator(
        progress = { if (state == DownloadState.Completed) 1f else progress },
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp),
        color = when (state) {
            DownloadState.Completed -> LinkLiftSuccess
            DownloadState.Failed -> LinkLiftError
            else -> Color.White
        },
        trackColor = Color.White.copy(alpha = 0.08f),
    )

    if (!selectionMode && isActive) {
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = LinkLiftError,
            )
            Text(
                text = "  Cancel download",
                color = LinkLiftError,
            )
        }
    }
}

@Composable
private fun DownloadedFileViewer(
    download: DownloadEntry,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val rawLocalUri = download.localUri ?: return
    val localUri = resolvableDownloadedUri(context, rawLocalUri).toString()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = LinkLiftBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Close",
                            tint = Color.White,
                        )
                    }
                    Text(
                        text = download.title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = {
                            shareDownloadedFile(
                                context = context,
                                localUri = rawLocalUri,
                                mimeType = download.mimeType,
                                title = download.title,
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share",
                            tint = Color.White,
                        )
                    }
                    if (!download.sourceUrl.isNullOrBlank()) {
                        IconButton(
                            onClick = {
                                copyTextToClipboard(context, download.sourceUrl, "Link")
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = "Copy original link",
                                tint = Color.White,
                            )
                        }
                    }
                    TextButton(
                        onClick = { openDownloadedFile(context, localUri, download.mimeType) },
                    ) {
                        Text("External", color = Color.White)
                    }
                }

                when (download.kind) {
                    MediaKind.Image -> {
                        Surface(
                            shape = RoundedCornerShape(30.dp),
                            color = LinkLiftCard.copy(alpha = 0.9f),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            ),
                        ) {
                            AsyncImage(
                                model = Uri.parse(localUri),
                                contentDescription = download.title,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 260.dp)
                                    .clip(RoundedCornerShape(30.dp)),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }

                    MediaKind.Video -> MediaPlayerSurface(
                        mediaUri = localUri,
                        height = 300.dp,
                    )

                    MediaKind.Audio -> NeonCard {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                text = "Audio playback",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White,
                            )
                            MediaPlayerSurface(
                                mediaUri = localUri,
                                height = 120.dp,
                            )
                        }
                    }

                    MediaKind.Unknown -> EmptyStateCard(
                        icon = Icons.Rounded.ErrorOutline,
                        title = "Preview unavailable",
                        subtitle = "This file type cannot be previewed in LinkLift yet. Use External to open it in another app.",
                    )
                }

                NeonCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExpandableDescriptionText(
                            text = download.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = LinkLiftTextSecondary,
                        )
                        val platform = getPlatformBrand(download.sourceUrl)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (platform != null) {
                                InfoChip(
                                    title = platform.name,
                                    value = "Platform",
                                    icon = platform.icon,
                                )
                            }
                            InfoChip(title = downloadStateLabel(download.state), value = "Status")
                            InfoChip(title = formatBytes(download.downloadedBytes), value = "Size")
                            download.mimeType?.let { InfoChip(title = it, value = "Type") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadThumbnail(
    kind: MediaKind,
    state: DownloadState,
    large: Boolean = false,
) {
    val icon = when (kind) {
        MediaKind.Video -> Icons.Rounded.PlayCircleOutline
        MediaKind.Audio -> Icons.Rounded.Audiotrack
        MediaKind.Image -> Icons.Rounded.Image
        MediaKind.Unknown -> Icons.Rounded.Download
    }
    val size = if (large) 52.dp else 42.dp

    Surface(
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(if (large) 14.dp else 10.dp),
        color = Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = when (state) {
                            DownloadState.Completed -> listOf(LinkLiftSuccess.copy(alpha = 0.25f), Color.White.copy(alpha = 0.10f))
                            DownloadState.Failed -> listOf(LinkLiftError.copy(alpha = 0.28f), LinkLiftCard)
                            else -> listOf(Color.White.copy(alpha = 0.20f), Color(0xFF272727))
                        }
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(if (large) 26.dp else 22.dp),
            )
        }
    }
}


