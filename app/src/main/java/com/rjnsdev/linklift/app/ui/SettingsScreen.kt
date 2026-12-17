package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.app.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.linkLiftListContentPadding
import com.rjnsdev.linklift.app.ui.FolderSelectionDialog
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccent
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccentBright
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextMuted
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary
import com.rjnsdev.linklift.app.ui.theme.LinkLiftYouTubeRed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SettingsScreen(
    preferences: UserPreferences,
    onEvent: (SettingsEvent) -> Unit,
) {
    var showHelpDialog by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }

    if (showFolderDialog) {
        FolderSelectionDialog(
            title = "Default Download Location",
            selectedSubfolder = preferences.downloadSubfolder,
            availableSubfolders = preferences.customSubfolders,
            onSelectSubfolder = { onEvent(SettingsEvent.DefaultSubfolderChanged(it)) },
            onCreateSubfolder = { onEvent(SettingsEvent.CreateSubfolder(it)) },
            onDeleteSubfolder = { onEvent(SettingsEvent.DeleteSubfolder(it)) },
            onDismissRequest = { showFolderDialog = false },
        )
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = LinkLiftYouTubeRed,
                )
            },
            title = {
                Text(
                    text = "YouTube & Cookies Authentication",
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "YouTube enforces bot-detection (Proof-of-Origin / PoToken) on stream endpoints, causing 403 Forbidden errors for unauthenticated downloads.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )
                    Text(
                        text = "Signing in creates a local session cookie file on your device that lets LinkLift download high-resolution video and audio cleanly.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )
                    Text(
                        text = "🔒 Privacy Guarantee: Your cookies stay strictly inside LinkLift's private sandbox on your phone. Nothing is ever sent to any third-party server.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LinkLiftTextSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) {
                    Text("Got it")
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = linkLiftListContentPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            YouTubeAuthSettingCard(
                hasCookies = preferences.hasYouTubeCookies,
                lastModified = preferences.youtubeCookiesLastModified,
                onSignInClick = { onEvent(SettingsEvent.SignInYouTube) },
                onImportFileClick = { onEvent(SettingsEvent.ImportCookiesFile) },
                onImportClipboardClick = { onEvent(SettingsEvent.ImportCookiesClipboard) },
                onClearClick = { onEvent(SettingsEvent.ClearYouTubeCookies) },
                onHelpClick = { showHelpDialog = true },
            )
        }

        item {
            SettingToggleCard(
                icon = Icons.Rounded.Folder,
                title = stringResource(R.string.settings_download_location),
                subtitle = preferences.effectiveDownloadPath,
                onClick = { showFolderDialog = true },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.Wifi,
                title = stringResource(R.string.settings_wifi_only),
                subtitle = stringResource(R.string.settings_wifi_only_desc),
                checked = preferences.wifiOnly,
                onCheckedChange = { onEvent(SettingsEvent.WifiOnlyChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.Notifications,
                title = stringResource(R.string.settings_notifications),
                subtitle = stringResource(R.string.settings_notifications_desc),
                checked = preferences.completionNotifications,
                onCheckedChange = { onEvent(SettingsEvent.NotificationsChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.PlayCircleOutline,
                title = stringResource(R.string.settings_video_preview),
                subtitle = stringResource(R.string.settings_video_preview_desc),
                checked = preferences.enableOnlineVideoPreview,
                onCheckedChange = { onEvent(SettingsEvent.OnlineVideoPreviewChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.ClosedCaption,
                title = stringResource(R.string.settings_subtitles),
                subtitle = stringResource(R.string.settings_subtitles_desc),
                checked = preferences.downloadSubtitles,
                onCheckedChange = { onEvent(SettingsEvent.DownloadSubtitlesChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.Image,
                title = stringResource(R.string.settings_thumbnails),
                subtitle = stringResource(R.string.settings_thumbnails_desc),
                checked = preferences.downloadThumbnails,
                onCheckedChange = { onEvent(SettingsEvent.DownloadThumbnailsChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.Description,
                title = stringResource(R.string.settings_descriptions),
                subtitle = stringResource(R.string.settings_descriptions_desc),
                checked = preferences.downloadDescriptions,
                onCheckedChange = { onEvent(SettingsEvent.DownloadDescriptionsChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.PlayCircleOutline,
                title = stringResource(R.string.settings_number_playlist_items),
                subtitle = stringResource(R.string.settings_number_playlist_items_desc),
                checked = preferences.numberPlaylistItems,
                onCheckedChange = { onEvent(SettingsEvent.NumberPlaylistItemsChanged(it)) },
            )
        }

        item {
            SettingSwitchCard(
                icon = Icons.Rounded.Folder,
                title = stringResource(R.string.settings_use_playlist_subfolder),
                subtitle = stringResource(R.string.settings_use_playlist_subfolder_desc),
                checked = preferences.usePlaylistSubfolder,
                onCheckedChange = { onEvent(SettingsEvent.UsePlaylistSubfolderChanged(it)) },
            )
        }

        item {
            NeonCard {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.settings_default_format_quality),
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                        )
                        Text(
                            text = stringResource(R.string.settings_default_format_quality_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LinkLiftTextSecondary,
                        )
                    }

                    // Section 1: Target Video Resolution
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_target_video_quality),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        QualityPreset.entries.forEach { preset ->
                            PresetRow(
                                preset = preset,
                                isSelected = preferences.preferredQuality == preset,
                                onClick = { onEvent(SettingsEvent.PreferredPresetChanged(preset)) },
                            )
                        }
                    }

                    // Section 2: Preferred Video Codec
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_preferred_video_codec),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Text(
                            text = stringResource(R.string.settings_preferred_video_codec_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = LinkLiftTextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            VideoFormatPreference.entries.forEach { pref ->
                                val isSelected = preferences.preferredVideoFormat == pref
                                Surface(
                                    onClick = { onEvent(SettingsEvent.PreferredVideoFormatChanged(pref)) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSelected) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = pref.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isSelected) Color.White else LinkLiftTextSecondary,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section 3: Preferred Audio Codec & Quality
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_preferred_audio_codec),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Text(
                            text = stringResource(R.string.settings_preferred_audio_codec_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = LinkLiftTextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AudioFormatPreference.entries.forEach { pref ->
                                val isSelected = preferences.preferredAudioFormat == pref
                                Surface(
                                    onClick = { onEvent(SettingsEvent.PreferredAudioFormatChanged(pref)) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSelected) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = pref.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isSelected) Color.White else LinkLiftTextSecondary,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section 3b: Target Audio Quality
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_target_audio_quality),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Text(
                            text = stringResource(R.string.settings_target_audio_quality_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = LinkLiftTextSecondary,
                        )
                        AudioQualityPreset.entries.forEach { quality ->
                            val isSelected = preferences.preferredAudioQuality == quality
                            Surface(
                                onClick = { onEvent(SettingsEvent.PreferredAudioQualityChanged(quality)) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = quality.icon(),
                                        contentDescription = null,
                                        tint = if (isSelected) Color.White else LinkLiftTextSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(quality.labelRes),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) Color.White else LinkLiftTextSecondary,
                                        )
                                        Text(
                                            text = stringResource(quality.descriptionRes),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LinkLiftTextMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section 4: When file already exists
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_file_exists),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Text(
                            text = stringResource(R.string.settings_file_exists_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = LinkLiftTextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FileConflictBehavior.entries.forEach { pref ->
                                val isSelected = preferences.fileConflictBehavior == pref
                                Surface(
                                    onClick = { onEvent(SettingsEvent.FileConflictBehaviorChanged(pref)) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSelected) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = pref.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isSelected) Color.White else LinkLiftTextSecondary,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section 5: Playlist item limit
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_playlist_limit),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Text(
                            text = stringResource(R.string.settings_playlist_limit_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = LinkLiftTextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PlaylistItemLimit.entries.forEach { pref ->
                                val isSelected = preferences.playlistItemLimit == pref
                                Surface(
                                    onClick = { onEvent(SettingsEvent.PlaylistItemLimitChanged(pref)) },
                                    modifier = Modifier.weight(
                                        if (pref == PlaylistItemLimit.Unlimited) 1.65f else 1f
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isSelected) Color.White.copy(alpha = 0.15f) else LinkLiftCard.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                    ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = pref.label,
                                            style = if (pref == PlaylistItemLimit.Unlimited) {
                                                MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp)
                                            } else {
                                                MaterialTheme.typography.bodyMedium
                                            },
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isSelected) Color.White else LinkLiftTextSecondary,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            val uriHandler = LocalUriHandler.current
            NeonCard {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = CircleShape, color = Color(0xFFFF424D).copy(alpha = 0.16f)) {
                            Icon(
                                imageVector = Icons.Rounded.Favorite,
                                contentDescription = null,
                                tint = Color(0xFFFF424D),
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        Column {
                            Text(
                                text = "Support & Donate",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White,
                            )
                            Text(
                                text = "Patreon, GitHub Sponsors & Ko-fi",
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextSecondary,
                            )
                        }
                    }

                    Text(
                        text = "LinkLift is completely free, open-source, and tracker-free. If you find the app helpful, consider supporting ongoing development:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SupportLinkRow(
                            icon = Icons.Rounded.VolunteerActivism,
                            title = "Patreon",
                            subtitle = "Become a patron on Patreon",
                            tint = Color(0xFFF96854),
                            onClick = { uriHandler.openUri(PATREON_URL) },
                        )
                        SupportLinkRow(
                            icon = Icons.Rounded.Favorite,
                            title = "GitHub Sponsors",
                            subtitle = "Sponsor @RajnishOne on GitHub",
                            tint = Color(0xFFEA4AAA),
                            onClick = { uriHandler.openUri(GITHUB_SPONSORS_URL) },
                        )
                        SupportLinkRow(
                            icon = Icons.Rounded.LocalCafe,
                            title = "Ko-fi",
                            subtitle = "Buy a coffee on Ko-fi",
                            tint = Color(0xFFF16061),
                            onClick = { uriHandler.openUri(KOFI_URL) },
                        )
                    }
                }
            }
        }

        item {
            val uriHandler = LocalUriHandler.current
            NeonCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "About LinkLift",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = LinkLiftAccentBright,
                        )
                    }
                    Text(
                        text = "Save files from direct links and supported public posts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LinkLiftTextSecondary,
                    )
                    Text(
                        text = "MERGE rows combine video and audio streams to unlock 1080p, 2K, and 4K resolutions on supported platforms.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LinkLiftTextMuted,
                    )
                    OutlinedButton(
                        onClick = { uriHandler.openUri(GITHUB_REPO_URL) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = "GitHub Repository & Issues",
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeAuthSettingCard(
    hasCookies: Boolean,
    lastModified: Long,
    onSignInClick: () -> Unit,
    onImportFileClick: () -> Unit,
    onImportClipboardClick: () -> Unit,
    onClearClick: () -> Unit,
    onHelpClick: () -> Unit,
) {
    NeonCard {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = CircleShape, color = LinkLiftYouTubeRed.copy(alpha = 0.16f)) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            tint = LinkLiftYouTubeRed,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "YouTube Authentication",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (hasCookies) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF4CAF50),
                                    modifier = Modifier.size(16.dp),
                                )
                                val dateStr = remember(lastModified) {
                                    if (lastModified > 0L) {
                                        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(lastModified))
                                    } else "Active"
                                }
                                Text(
                                    text = "Session Active ($dateStr)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF81C784),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = Color(0xFFFFB74D),
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "Not Configured",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFFB74D),
                                )
                            }
                        }
                    }
                }

                IconButton(onClick = onHelpClick) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = "Help",
                        tint = LinkLiftTextSecondary,
                    )
                }
            }

            Text(
                text = if (hasCookies) {
                    "YouTube session cookies are active. Protected, age-restricted, and members-only videos will use these credentials when needed."
                } else {
                    "Sign in or import cookies to download age-restricted, members-only, or protected YouTube content without bot blocks."
                },
                style = MaterialTheme.typography.bodySmall,
                color = LinkLiftTextSecondary,
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AuthOptionTile(
                    icon = Icons.Rounded.Lock,
                    title = if (hasCookies) "Re-authenticate in Browser" else "Sign In with Browser",
                    subtitle = "Log into YouTube via secure in-app browser session",
                    isPrimary = true,
                    onClick = onSignInClick,
                )

                AuthOptionTile(
                    icon = Icons.Rounded.FileUpload,
                    title = "Import Cookies File",
                    subtitle = "Select a cookies.txt file from device storage",
                    isPrimary = false,
                    onClick = onImportFileClick,
                )

                AuthOptionTile(
                    icon = Icons.Rounded.ContentPaste,
                    title = "Paste Cookies from Clipboard",
                    subtitle = "Import Netscape-formatted cookie text",
                    isPrimary = false,
                    onClick = onImportClipboardClick,
                )

                if (hasCookies) {
                    OutlinedButton(
                        onClick = onClearClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0xFFE57373).copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Color(0xFFE57373),
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = null,
                            tint = Color(0xFFE57373),
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Text(
                            text = "Clear YouTube Session Cookies",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthOptionTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isPrimary: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = if (isPrimary) Color.White.copy(alpha = 0.12f) else LinkLiftCard.copy(alpha = 0.75f),
        border = BorderStroke(
            1.dp,
            if (isPrimary) Color.White.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (isPrimary) Color.White else Color.White.copy(alpha = 0.10f),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isPrimary) Color(0xFF0F0F0F) else Color.White,
                    modifier = Modifier
                        .padding(9.dp)
                        .size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LinkLiftTextSecondary,
                )
            }
        }
    }
}

@Composable
private fun PresetRow(
    preset: QualityPreset,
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
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = when (preset) {
                    QualityPreset.BestQuality -> Icons.Rounded.Bolt
                    QualityPreset.Res1080p, QualityPreset.Res720p -> Icons.Rounded.Hd
                    QualityPreset.Res480p, QualityPreset.Res360p -> Icons.Rounded.PlayCircleOutline
                    QualityPreset.SmallestFile -> Icons.Rounded.Speed
                    QualityPreset.AskEveryTime -> Icons.Rounded.GraphicEq
                },
                contentDescription = null,
                tint = Color.White,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Text(
                    text = preset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = LinkLiftTextSecondary,
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = "Selected",
                    tint = Color.White,
                )
            }
        }
    }
}

@Composable
private fun SettingToggleCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
) {
    NeonCard(
        modifier = if (onClick != null) Modifier.clickable { onClick() } else Modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = Color.White.copy(alpha = 0.10f)) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinkLiftTextSecondary,
                )
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = LinkLiftTextMuted,
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    NeonCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(shape = CircleShape, color = Color.White.copy(alpha = 0.10f)) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinkLiftTextSecondary,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF0F0F0F),
                    checkedTrackColor = Color.White,
                    checkedBorderColor = Color.White,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                    uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                ),
            )
        }
    }
}

@Composable
private fun SupportLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = LinkLiftCard.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = tint.copy(alpha = 0.16f),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier
                        .padding(9.dp)
                        .size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LinkLiftTextSecondary,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open $title",
                tint = LinkLiftTextMuted,
            )
        }
    }
}

private const val PATREON_URL =
    "https://patreon.com/bluematterdev?utm_medium=unknown&utm_source=join_link&utm_campaign=creatorshare_creator&utm_content=copyLink"
private const val GITHUB_SPONSORS_URL = "https://github.com/sponsors/RajnishOne"
private const val KOFI_URL = "https://ko-fi.com/rajnishone"
private const val GITHUB_REPO_URL = "https://github.com/RajnishOne/linklift"

