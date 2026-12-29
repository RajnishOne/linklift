@file:OptIn(ExperimentalLayoutApi::class)

package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.app.*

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.ui.FolderSelectionDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccent
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccentBright
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary
import java.util.Locale
import com.rjnsdev.linklift.engine.util.extractYouTubeThumbnailUrl
import com.rjnsdev.linklift.app.util.formatBytes
import com.rjnsdev.linklift.app.util.formatDuration
import com.rjnsdev.linklift.engine.util.selectedPreviewItem

@Composable
internal fun PreviewScreen(
    uiState: LinkLiftUiState,
    onFormatSelected: (itemIndex: Int, formatId: String) -> Unit,
    onAudioOnlyToggled: (Boolean) -> Unit,
    onItemSelected: (Int) -> Unit,
    onDownload: () -> Unit,
    onDownloadAll: () -> Unit,
    onToggleItem: (Int) -> Unit,
    onSelectAllItems: () -> Unit,
    onClearItemSelection: () -> Unit,
    onSelectTargetSubfolder: (String) -> Unit,
    onCreateSubfolder: (String) -> Unit,
    onRetryLimited: () -> Unit,
) {
    val preview = uiState.preview ?: return
    var showFolderDialog by remember { mutableStateOf(false) }

    if (showFolderDialog) {
        FolderSelectionDialog(
            title = stringResource(R.string.preview_choose_folder),
            selectedSubfolder = uiState.targetSubfolder,
            availableSubfolders = uiState.settings.customSubfolders,
            onSelectSubfolder = onSelectTargetSubfolder,
            onCreateSubfolder = onCreateSubfolder,
            onDismissRequest = { showFolderDialog = false },
        )
    }

    val currentIndex = uiState.selectedPreviewIndex
    val currentItem = selectedPreviewItem(preview, currentIndex)
    val hasMultipleItems = preview.items.size > 1
    val selectedIndices = uiState.selectedItemIndices
    val selectedCount = selectedIndices.size
    val allFormats = currentItem.formats
    val videoFormats = allFormats.filter { !it.isAudioOnly }
    val audioFormats = allFormats.filter { it.isAudioOnly }
    val hasFormats = allFormats.isNotEmpty()
    val hasVideo = videoFormats.isNotEmpty()
    val hasAudioOnly = audioFormats.isNotEmpty()
    val displayFormats = if (uiState.showAudioOnly) {
        audioFormats
    } else {
        if (hasVideo) videoFormats else allFormats
    }
    val selectedFormatId = uiState.selectedFormatIdsByItem[currentIndex]
    val selectedFormat = allFormats.firstOrNull { it.formatId == selectedFormatId }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            MediaHero(
                item = currentItem,
                selectedFormat = selectedFormat,
                enableOnlineVideoPreview = uiState.settings.enableOnlineVideoPreview,
                onFormatSelected = { fmt -> onFormatSelected(currentIndex, fmt.formatId) },
            )
        }

        item {
            NeonCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = currentItem.title,
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                    )
                    ExpandableDescriptionText(
                        text = currentItem.description,
                        suffix = if (hasMultipleItems) "Item ${uiState.selectedPreviewIndex + 1} of ${preview.items.size}" else null,
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val platform = getPlatformBrand(preview.sourceUrl, preview.host)
                        if (platform != null) {
                            InfoChip(
                                title = platform.name,
                                value = stringResource(R.string.preview_platform),
                                icon = platform.icon,
                            )
                        } else {
                            InfoChip(title = preview.host, value = stringResource(R.string.preview_source))
                        }
                        InfoChip(title = formatBytes(currentItem.fileSizeBytes), value = stringResource(R.string.preview_size))
                        currentItem.durationMs?.let { InfoChip(title = formatDuration(it), value = stringResource(R.string.preview_duration)) }
                        currentItem.resolution?.let { InfoChip(title = it, value = stringResource(R.string.preview_resolution)) }
                    }
                }
            }
        }

        if (hasMultipleItems) {
            item {
                NeonCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TitleActionRow(
                            title = stringResource(R.string.preview_post_items),
                            action = stringResource(R.string.preview_items_selected, selectedCount, preview.items.size),
                        )
                        Text(
                            text = stringResource(R.string.preview_tap_to_preview),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LinkLiftTextSecondary,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            preview.items.forEachIndexed { index, item ->
                                FilterChip(
                                    selected = index == uiState.selectedPreviewIndex,
                                    onClick = { onItemSelected(index) },
                                    label = {
                                        Text(
                                            text = when (item.kind) {
                                                MediaKind.Video -> "Video ${index + 1}"
                                                MediaKind.Image -> "Photo ${index + 1}"
                                                MediaKind.Audio -> "Audio ${index + 1}"
                                                MediaKind.Unknown -> "Item ${index + 1}"
                                            }
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = when (item.kind) {
                                                MediaKind.Video -> Icons.Rounded.PlayArrow
                                                MediaKind.Image -> Icons.Rounded.Image
                                                MediaKind.Audio -> Icons.Rounded.GraphicEq
                                                MediaKind.Unknown -> Icons.Rounded.Collections
                                            },
                                            contentDescription = null,
                                        )
                                    },
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            preview.items.forEachIndexed { index, item ->
                                CarouselItemRow(
                                    index = index,
                                    item = item,
                                    isActive = index == uiState.selectedPreviewIndex,
                                    isChecked = index in selectedIndices,
                                    onCheckedChange = { onToggleItem(index) },
                                    onRowClick = { onItemSelected(index) },
                                )
                            }
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                onClick = onSelectAllItems,
                                enabled = selectedCount < preview.items.size,
                            ) {
                                Text(stringResource(R.string.preview_select_all))
                            }
                            TextButton(
                                onClick = onClearItemSelection,
                                enabled = selectedCount > 0,
                            ) {
                                Text(stringResource(R.string.preview_clear))
                            }
                        }
                    }
                }
            }
        }

        if (preview.limitedFormats) {
            item { LimitedFormatsCard(onRetry = onRetryLimited) }
        }

        item {
            FormatPickerCard(
                preview = preview,
                formats = displayFormats,
                hasAudioOnly = hasAudioOnly,
                hasVideo = hasVideo,
                videoFormatsCount = videoFormats.size,
                audioFormatsCount = audioFormats.size,
                hasAnyFormats = hasFormats,
                audioOnlyEnabled = uiState.showAudioOnly,
                selectedFormatId = selectedFormatId,
                onAudioOnlyToggled = onAudioOnlyToggled,
                onFormatSelected = { fmt -> onFormatSelected(currentIndex, fmt.formatId) },
                preferredPreset = uiState.settings.preferredQuality,
            )
        }

        item {
            val destinationPath = if (uiState.targetSubfolder.isBlank()) {
                "Download/LinkLift"
            } else {
                "Download/LinkLift/${uiState.targetSubfolder}"
            }
            DownloadDestinationChip(
                destinationPath = destinationPath,
                onClick = { showFolderDialog = true },
            )
        }

        if (selectedFormat?.isPlayableOnDevice == false) {
            item { UnplayableFormatCard() }
        }

        item {
            Button(
                onClick = onDownload,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color(0xFF0F0F0F),
                ),
            ) {
                Icon(
                    imageVector = if (selectedFormat?.isAudioOnly == true) {
                        Icons.Rounded.Audiotrack
                    } else {
                        Icons.Rounded.Download
                    },
                    contentDescription = null,
                    tint = Color(0xFF0F0F0F),
                )
                Spacer(modifier = Modifier.width(8.dp))
                val baseLabel = if (hasMultipleItems) stringResource(R.string.preview_download_current) else stringResource(R.string.preview_download)
                val sizeHint = selectedFormat?.fileSizeBytes
                    ?.let { formatBytes(it) }
                    ?.takeIf { it != "Unknown" }
                Text(
                    text = if (sizeHint != null) "$baseLabel • $sizeHint" else baseLabel,
                    color = Color(0xFF0F0F0F),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }

        if (hasMultipleItems) {
            item {
                OutlinedButton(
                    onClick = onDownloadAll,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    enabled = selectedCount > 0,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Collections,
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (selectedCount > 0) {
                            pluralStringResource(R.plurals.preview_download_selected, selectedCount, selectedCount)
                        } else {
                            stringResource(R.string.preview_select_items_to_download)
                        }
                    )
                }
            }
        }
    }
}

/** Shown when YouTube only offered a basic quality, so it doesn't look like that's all there is (#119). */
@Composable
internal fun LimitedFormatsCard(onRetry: () -> Unit) {
    NeonCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.preview_limited_title),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            Text(
                text = stringResource(R.string.preview_limited_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = LinkLiftTextSecondary,
            )
            OutlinedButton(onClick = onRetry) {
                Text(stringResource(R.string.preview_limited_retry))
            }
        }
    }
}

/** Shown when the phone has no decoder for the selected quality: the saved file may not open (#119). */
@Composable
internal fun UnplayableFormatCard() {
    NeonCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.preview_unplayable_title),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            Text(
                text = stringResource(R.string.preview_unplayable_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = LinkLiftTextSecondary,
            )
        }
    }
}

@Composable
internal fun FormatPickerCard(
    preview: MediaPreview,
    formats: List<MediaFormat>,
    hasAudioOnly: Boolean,
    hasVideo: Boolean = true,
    videoFormatsCount: Int = 0,
    audioFormatsCount: Int = 0,
    hasAnyFormats: Boolean,
    audioOnlyEnabled: Boolean,
    selectedFormatId: String?,
    preferredPreset: QualityPreset,
    onAudioOnlyToggled: (Boolean) -> Unit,
    onFormatSelected: (MediaFormat) -> Unit,
) {
    NeonCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TitleActionRow(
                title = stringResource(R.string.preview_format),
                action = preferredPreset.label,
            )

            when {
                !hasAnyFormats -> {
                    Text(
                        text = if (preview.isDirectLink) {
                            stringResource(R.string.preview_direct_link_desc)
                        } else {
                            stringResource(R.string.preview_single_quality_desc)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )
                }
                else -> {
                    Text(
                        text = stringResource(R.string.preview_choose_stream),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )

                    if (hasAudioOnly && hasVideo) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val isVideoActive = !audioOnlyEnabled
                            val isAudioActive = audioOnlyEnabled

                            // Video tab
                            Surface(
                                onClick = { onAudioOnlyToggled(false) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                color = if (isVideoActive) {
                                    Color.White.copy(alpha = 0.15f)
                                } else {
                                    LinkLiftCard.copy(alpha = 0.6f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isVideoActive) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Videocam,
                                        contentDescription = stringResource(R.string.preview_video),
                                        tint = if (isVideoActive) Color.White else LinkLiftTextSecondary,
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.preview_video),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = if (isVideoActive) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isVideoActive) Color.White else LinkLiftTextSecondary,
                                        )
                                        if (videoFormatsCount > 0) {
                                            Text(
                                                text = pluralStringResource(R.plurals.preview_video_qualities_count, videoFormatsCount, videoFormatsCount),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = LinkLiftTextSecondary,
                                            )
                                        }
                                    }
                                }
                            }

                            // Audio tab
                            Surface(
                                onClick = { onAudioOnlyToggled(true) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                color = if (isAudioActive) {
                                    Color.White.copy(alpha = 0.15f)
                                } else {
                                    LinkLiftCard.copy(alpha = 0.6f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isAudioActive) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Audiotrack,
                                        contentDescription = stringResource(R.string.preview_audio),
                                        tint = if (isAudioActive) Color.White else LinkLiftTextSecondary,
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.preview_audio),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = if (isAudioActive) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isAudioActive) Color.White else LinkLiftTextSecondary,
                                        )
                                        if (audioFormatsCount > 0) {
                                            Text(
                                                text = pluralStringResource(R.plurals.preview_audio_streams_count, audioFormatsCount, audioFormatsCount),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = LinkLiftTextSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (hasAudioOnly) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color.White),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Audiotrack,
                                    contentDescription = null,
                                    tint = Color.White,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.preview_audio_only),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White,
                                    )
                                    Text(
                                        text = stringResource(R.string.preview_audio_only_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LinkLiftTextSecondary,
                                    )
                                }
                            }
                        }
                    }

                    if (formats.isEmpty()) {
                        Text(
                            text = stringResource(R.string.preview_no_matching_formats),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LinkLiftTextSecondary,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            formats.forEach { format ->
                                FormatRow(
                                    format = format,
                                    isSelected = format.formatId == selectedFormatId,
                                    onClick = { onFormatSelected(format) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FormatRow(
    format: MediaFormat,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val backgroundColor = if (isSelected) Color.White.copy(alpha = 0.12f) else LinkLiftCard.copy(alpha = 0.7f)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(18.dp),
        color = backgroundColor,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (format.isAudioOnly) Icons.Rounded.Audiotrack else Icons.Rounded.PlayCircleOutline,
                contentDescription = null,
                tint = if (isSelected) Color.White else LinkLiftTextSecondary,
                modifier = Modifier.padding(top = 2.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = format.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                val subtitleParts = buildList {
                    format.fileSizeBytes
                        ?.let { formatBytes(it) }
                        ?.takeIf { it != "Unknown" }
                        ?.let { size ->
                            add(if (format.fileSizeApprox) "~$size" else size)
                        }
                    if (!format.isAudioOnly) {
                        format.fps?.takeIf { it >= 50 }?.let { add("${it}fps") }
                    } else {
                        format.abr?.let { add("${it} kbps") }
                    }
                    if (format.ext.isNotBlank()) add(format.ext.uppercase(Locale.ROOT))
                }
                val subtitle = subtitleParts.joinToString(" • ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = LinkLiftTextSecondary,
                    )
                }
                if (!format.isPlayableOnDevice) {
                    Text(
                        text = stringResource(R.string.preview_unplayable_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                    )
                }
                if (format.requiresMerge) {
                    Text(
                        text = stringResource(R.string.preview_mux_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = LinkLiftTextSecondary.copy(alpha = 0.85f),
                    )
                }
            }
            if (format.requiresMerge) {
                MergeBadge()
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = stringResource(R.string.preview_selected),
                    tint = Color.White,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun CarouselItemRow(
    index: Int,
    item: PreviewMediaItem,
    isActive: Boolean,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onRowClick: () -> Unit,
) {
    val accentBorder = if (isActive) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onRowClick() },
        shape = RoundedCornerShape(20.dp),
        color = if (isActive) Color.White.copy(alpha = 0.12f) else LinkLiftCard.copy(alpha = 0.7f),
        border = androidx.compose.foundation.BorderStroke(1.dp, accentBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = when (item.kind) {
                    MediaKind.Video -> Icons.Rounded.PlayArrow
                    MediaKind.Image -> Icons.Rounded.Image
                    MediaKind.Audio -> Icons.Rounded.GraphicEq
                    MediaKind.Unknown -> Icons.Rounded.Collections
                },
                contentDescription = null,
                tint = if (isActive) Color.White else LinkLiftTextSecondary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (item.kind) {
                        MediaKind.Video -> "Video ${index + 1}"
                        MediaKind.Image -> "Photo ${index + 1}"
                        MediaKind.Audio -> "Audio ${index + 1}"
                        MediaKind.Unknown -> "Item ${index + 1}"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                val subtitle = buildList {
                    item.resolution?.takeIf { it.isNotBlank() }?.let { add(it) }
                    item.durationMs?.let { add(formatDuration(it)) }
                    item.fileSizeBytes?.let { add(formatBytes(it)) }
                }.joinToString(" • ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = LinkLiftTextSecondary,
                    )
                }
            }
            Checkbox(
                checked = isChecked,
                onCheckedChange = onCheckedChange,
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
internal fun MediaHero(
    item: PreviewMediaItem,
    selectedFormat: MediaFormat? = null,
    enableOnlineVideoPreview: Boolean = true,
    onFormatSelected: ((MediaFormat) -> Unit)? = null,
) {
    var showPlayerOverride by remember(item.resolvedUrl) { mutableStateOf<Boolean?>(null) }
    val showPlayer = showPlayerOverride ?: enableOnlineVideoPreview

    when (item.kind) {
        MediaKind.Image -> {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = LinkLiftCard.copy(alpha = 0.9f),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            ) {
                AsyncImage(
                    model = item.resolvedUrl,
                    contentDescription = item.title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 260.dp)
                        .clip(RoundedCornerShape(30.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
        }

        MediaKind.Video -> {
            if (showPlayer) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoPreviewCard(
                        item = item,
                        selectedFormat = selectedFormat,
                        onFormatSelected = onFormatSelected,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = { showPlayerOverride = false },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VisibilityOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = LinkLiftTextSecondary,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.preview_hide_video),
                                style = MaterialTheme.typography.labelMedium,
                                color = LinkLiftTextSecondary,
                            )
                        }
                    }
                }
            } else {
                VideoThumbnailCard(
                    item = item,
                    onPlayPreview = { showPlayerOverride = true },
                )
            }
        }
        MediaKind.Audio -> AudioPreviewCard(item = item)
        MediaKind.Unknown -> EmptyStateCard(
            icon = Icons.Rounded.ErrorOutline,
            title = stringResource(R.string.preview_unavailable_title),
            subtitle = stringResource(R.string.preview_unavailable_desc),
        )
    }
}

@Composable
private fun VideoThumbnailCard(
    item: PreviewMediaItem,
    onPlayPreview: () -> Unit,
) {
    val thumbnailModel = item.thumbnailUrl
        ?: extractYouTubeThumbnailUrl(item.resolvedUrl)
        ?: item.resolvedUrl

    Surface(
        shape = RoundedCornerShape(30.dp),
        color = LinkLiftCard.copy(alpha = 0.9f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPlayPreview() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .requiredHeight(300.dp),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = thumbnailModel,
                contentDescription = item.title,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(30.dp)),
                contentScale = ContentScale.Crop,
            )

            // Dim gradient overlay
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f)),
            )

            // Frosted Play Button in center
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.preview_play_video_preview),
                    tint = Color.White,
                    modifier = Modifier
                        .padding(18.dp)
                        .size(38.dp),
                )
            }

            // Duration badge at bottom right
            item.durationMs?.let { dur ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.75f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(14.dp),
                ) {
                    Text(
                        text = formatDuration(dur),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoPreviewCard(
    item: PreviewMediaItem,
    selectedFormat: MediaFormat? = null,
    onFormatSelected: ((MediaFormat) -> Unit)? = null,
) {
    val activeFormat = selectedFormat ?: item.formats.firstOrNull { !it.isAudioOnly }
    val previewFormat = remember(activeFormat, item.formats) {
        if (activeFormat != null && (activeFormat.height ?: 0) > 1080) {
            // Find highest quality <= 1080p stream for safe mobile hardware decoding
            item.formats.filter { !it.isAudioOnly && (it.height ?: 0) <= 1080 }
                .maxByOrNull { (it.height ?: 0) * 100_000L + (it.tbr ?: 0) } ?: activeFormat
        } else {
            activeFormat
        }
    }
    val mediaUri = previewFormat?.mediaUrl ?: item.resolvedUrl
    val audioUri = previewFormat?.mergeAudio?.mediaUrl
    val previewHeaders = previewFormat?.httpHeaders
        ?: item.formats.firstOrNull { it.mediaUrl == item.resolvedUrl }?.httpHeaders
        ?: emptyMap()

    MediaPlayerSurface(
        mediaUri = mediaUri,
        audioUri = audioUri,
        height = 300.dp,
        httpHeaders = previewHeaders,
        availableFormats = item.formats.filter { !it.isAudioOnly },
        currentFormatId = activeFormat?.formatId,
        onFormatSelected = onFormatSelected,
    )
}

@Composable
internal fun MediaPlayerSurface(
    mediaUri: String,
    audioUri: String? = null,
    height: Dp,
    httpHeaders: Map<String, String> = emptyMap(),
    availableFormats: List<MediaFormat> = emptyList(),
    currentFormatId: String? = null,
    onFormatSelected: ((MediaFormat) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    LinkLiftVideoPlayer(
        mediaUri = mediaUri,
        audioUri = audioUri,
        height = height,
        httpHeaders = httpHeaders,
        availableFormats = availableFormats,
        currentFormatId = currentFormatId,
        onFormatSelected = onFormatSelected,
        onBack = onBack,
    )
}

@Composable
private fun AudioPreviewCard(item: PreviewMediaItem) {
    NeonCard {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.12f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .padding(22.dp)
                        .size(38.dp),
                )
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
            )
            Text(
                text = stringResource(R.string.preview_audio_ready),
                style = MaterialTheme.typography.bodyMedium,
                color = LinkLiftTextSecondary,
            )
        }
    }
}

@Composable
internal fun DownloadDestinationChip(
    destinationPath: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = LinkLiftCard.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.10f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .padding(6.dp)
                        .size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.preview_save_location),
                    style = MaterialTheme.typography.labelSmall,
                    color = LinkLiftTextSecondary,
                )
                Text(
                    text = destinationPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.preview_change),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = LinkLiftTextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

