package com.rjnsdev.linklift.app.ui

import com.rjnsdev.linklift.app.*

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.NavigationBarItemDefaults
import com.rjnsdev.linklift.app.ui.YouTubeAuthActivity
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccent
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccentBright
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextMuted
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTheme
import com.rjnsdev.linklift.app.ui.theme.LinkLiftYouTubeRed

@Composable
internal fun LinkLiftRoot(
    viewModel: LinkLiftViewModel,
    /** Call before queueing a download to check storage (API <= 28) and notifications (API 33+). */
    ensureDownloadPermission: (onGranted: () -> Unit) -> Unit = { it() },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    val youTubeAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshCookieStatus()
            ensureDownloadPermission {
                viewModel.retryPendingAuthDownload()
            }
        }
    }

    val importCookiesFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importCookiesFromUri(uri)
        }
    }

    LaunchedEffect(uiState.message) {
        val message = uiState.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearMessage()
    }

    BackHandler(enabled = true) {
        if (!viewModel.handleBackPress()) {
            (context as? Activity)?.finish()
        }
    }

    val topBarTitle = when (uiState.currentScreen) {
        AppScreen.Home -> "Dashboard"
        AppScreen.Preview -> "Media Preview"
        AppScreen.Batch -> when (uiState.batch?.source) {
            BatchSource.Playlist -> "Playlist"
            BatchSource.BulkPaste -> "Bulk Links"
            null -> "Batch"
        }
        AppScreen.Downloads -> "Downloads"
        AppScreen.Settings -> "Settings"
        AppScreen.Processing,
        -> null
    }
    val topBarBackAction: (() -> Unit)? = when (uiState.currentScreen) {
        AppScreen.Preview,
        AppScreen.Batch -> {
            {
                viewModel.handleBackPress()
            }
        }
        else -> null
    }
    LinkLiftTheme(darkTheme = true) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                topBarTitle?.let { title ->
                    LinkLiftTopBar(
                        title = title,
                        showBack = topBarBackAction != null,
                        onBack = topBarBackAction,
                    )
                }
            },
            bottomBar = {
                if (uiState.currentScreen in setOf(AppScreen.Home, AppScreen.Downloads, AppScreen.Settings)) {
                    LinkLiftBottomBar(
                        currentScreen = uiState.currentScreen,
                        onNavigate = viewModel::openScreen,
                    )
                }
            },
        ) { innerPadding ->
            AppBackground {
                Crossfade(
                    targetState = uiState.currentScreen,
                    label = "linklift-screen",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) { screen ->
                    when (screen) {
                        AppScreen.Home -> HomeScreen(
                            uiState = uiState,
                            onUrlChanged = viewModel::onUrlChanged,
                            onAnalyze = viewModel::analyzeLink,
                        )
                        AppScreen.Processing -> ProcessingScreen(
                            uiState = uiState,
                            onCancel = viewModel::cancelAnalysis,
                        )
                        AppScreen.Preview -> PreviewScreen(
                            uiState = uiState,
                            onFormatSelected = viewModel::selectFormat,
                            onAudioOnlyToggled = viewModel::setAudioOnlyFilter,
                            onItemSelected = viewModel::selectPreviewItem,
                            onDownload = {
                                ensureDownloadPermission {
                                    viewModel.queueDownload()
                                }
                            },
                            onDownloadAll = {
                                ensureDownloadPermission {
                                    viewModel.queueAllDownloads()
                                }
                            },
                            onToggleItem = viewModel::toggleCarouselItem,
                            onSelectAllItems = viewModel::selectAllCarouselItems,
                            onClearItemSelection = viewModel::clearCarouselSelection,
                            onSelectTargetSubfolder = viewModel::setTargetSubfolder,
                            onCreateSubfolder = viewModel::addCustomSubfolder,
                        )
                        AppScreen.Batch -> BatchScreen(
                            uiState = uiState,
                            onToggleEntry = viewModel::toggleBatchEntry,
                            onSelectAll = viewModel::selectAllBatchEntries,
                            onClear = viewModel::clearBatchSelection,
                            onAudioOnlyToggled = viewModel::setBatchAudioOnly,
                            onOpenQualityDialog = { viewModel.openBatchQualityDialog(forPendingDownload = false) },
                            onSelectQualityPreset = { preset ->
                                if (uiState.pendingBatchDownloadAfterQuality) {
                                    ensureDownloadPermission {
                                        viewModel.confirmBatchQualityAndDownload(preset)
                                    }
                                } else {
                                    viewModel.setBatchQualityPreset(preset)
                                }
                            },
                            onDismissQualityDialog = viewModel::dismissBatchQualityDialog,
                            onCancel = {
                                if (uiState.batchProgress?.isActive == true) {
                                    viewModel.cancelBatchProcessing()
                                } else {
                                    viewModel.cancelBatch()
                                }
                            },
                            onDownload = {
                                ensureDownloadPermission {
                                    viewModel.downloadSelectedBatchEntries()
                                }
                            },
                            onSelectTargetSubfolder = viewModel::setTargetSubfolder,
                            onCreateSubfolder = viewModel::addCustomSubfolder,
                        )
                        AppScreen.Downloads -> DownloadsScreen(
                            downloads = uiState.downloads,
                            onDeleteDownloads = viewModel::deleteDownloads,
                            onRemoveTracked = viewModel::removeTrackedDownloads,
                            onRegenerateTracked = viewModel::regenerateTrackedDownload,
                            onCancelDownload = viewModel::cancelDownload,
                            onRetryDownload = { download ->
                                ensureDownloadPermission {
                                    viewModel.retryDownload(download)
                                }
                            },
                            onRetryAllFailed = {
                                ensureDownloadPermission {
                                    viewModel.retryAllFailedDownloads()
                                }
                            },
                            onRetrySelected = { selectedIds ->
                                ensureDownloadPermission {
                                    viewModel.retrySelectedDownloads(selectedIds)
                                }
                            },
                            onPromptYouTubeAuth = { download ->
                                viewModel.promptYouTubeAuth(
                                    reason = "A YouTube download was blocked. Sign in or import cookies to download this video.",
                                    retryDownload = download,
                                )
                            },
                            retryingDownloadIds = uiState.retryingDownloadIds,
                        )
                        AppScreen.Settings -> SettingsScreen(
                            preferences = uiState.settings,
                            onEvent = { event ->
                                when (event) {
                                    is SettingsEvent.WifiOnlyChanged -> viewModel.updateWifiOnly(event.enabled)
                                    is SettingsEvent.NotificationsChanged -> viewModel.updateCompletionNotifications(event.enabled)
                                    is SettingsEvent.OnlineVideoPreviewChanged -> viewModel.updateOnlineVideoPreview(event.enabled)
                                    is SettingsEvent.PreferredPresetChanged -> viewModel.updatePreferredQuality(event.preset)
                                    is SettingsEvent.PreferredVideoFormatChanged -> viewModel.updatePreferredVideoFormat(event.format)
                                    is SettingsEvent.PreferredAudioFormatChanged -> viewModel.updatePreferredAudioFormat(event.format)
                                    is SettingsEvent.FileConflictBehaviorChanged -> viewModel.updateFileConflictBehavior(event.behavior)
                                    is SettingsEvent.DownloadSubtitlesChanged -> viewModel.updateDownloadSubtitles(event.enabled)
                                    is SettingsEvent.DownloadThumbnailsChanged -> viewModel.updateDownloadThumbnails(event.enabled)
                                    is SettingsEvent.DownloadDescriptionsChanged -> viewModel.updateDownloadDescriptions(event.enabled)
                                    is SettingsEvent.PlaylistItemLimitChanged -> viewModel.updatePlaylistItemLimit(event.limit)
                                    SettingsEvent.SignInYouTube -> {
                                        youTubeAuthLauncher.launch(YouTubeAuthActivity.createIntent(context))
                                    }
                                    SettingsEvent.ImportCookiesFile -> {
                                        importCookiesFileLauncher.launch(arrayOf("text/plain", "*/*"))
                                    }
                                    SettingsEvent.ImportCookiesClipboard -> {
                                        val clipText = clipboardManager.getText()?.text.orEmpty()
                                        if (clipText.isNotBlank()) {
                                            viewModel.importCookiesFromText(clipText)
                                        } else {
                                            viewModel.showMessage("Clipboard is empty")
                                        }
                                    }
                                    SettingsEvent.ClearYouTubeCookies -> viewModel.clearYouTubeCookies()
                                    is SettingsEvent.DefaultSubfolderChanged -> viewModel.updateDefaultSubfolder(event.subfolder)
                                    is SettingsEvent.CreateSubfolder -> viewModel.addCustomSubfolder(event.name)
                                    is SettingsEvent.DeleteSubfolder -> viewModel.removeCustomSubfolder(event.name)
                                }
                            },
                        )
                    }
                }
            }

            if (uiState.showYouTubeAuthPrompt) {
                YouTubeAuthPromptDialog(
                    reason = uiState.youTubeAuthPromptReason,
                    onSignIn = {
                        viewModel.dismissYouTubeAuthPrompt(keepPendingRetry = true)
                        youTubeAuthLauncher.launch(YouTubeAuthActivity.createIntent(context))
                    },
                    onOpenSettings = {
                        viewModel.dismissYouTubeAuthPrompt(keepPendingRetry = true)
                        viewModel.openScreen(AppScreen.Settings)
                    },
                    onDismiss = viewModel::dismissYouTubeAuthPrompt,
                )
            }
        }
    }
}

@Composable
private fun LinkLiftBottomBar(
    currentScreen: AppScreen,
    onNavigate: (AppScreen) -> Unit,
) {
    NavigationBar(
        modifier = Modifier.navigationBarsPadding(),
        containerColor = LinkLiftCard.copy(alpha = 0.95f),
        tonalElevation = 0.dp,
    ) {
        listOf(
            Triple(AppScreen.Home, "Home", Icons.Rounded.Home),
            Triple(AppScreen.Downloads, "Downloads", Icons.Rounded.CloudDownload),
            Triple(AppScreen.Settings, "Settings", Icons.Rounded.Settings),
        ).forEach { item ->
            NavigationBarItem(
                selected = currentScreen == item.first,
                onClick = { onNavigate(item.first) },
                icon = { Icon(imageVector = item.third, contentDescription = item.second) },
                label = { Text(item.second) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Color(0xFF0F0F0F),
                    selectedTextColor = Color.White,
                    indicatorColor = Color.White,
                    unselectedIconColor = LinkLiftTextSecondary,
                    unselectedTextColor = LinkLiftTextSecondary,
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkLiftTopBar(
    title: String,
    showBack: Boolean = false,
    onBack: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    TopAppBar(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "LinkLift",
                    style = MaterialTheme.typography.labelMedium,
                    color = LinkLiftTextSecondary,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            if (showBack && onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                    )
                }
            }
        },
        actions = {
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel, color = Color.White)
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = LinkLiftCard.copy(alpha = 0.96f),
            titleContentColor = Color.White,
            navigationIconContentColor = Color.White,
            actionIconContentColor = Color.White,
        ),
    )
}

@Composable
internal fun YouTubeAuthPromptDialog(
    reason: String?,
    onSignIn: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Surface(
                shape = CircleShape,
                color = LinkLiftYouTubeRed.copy(alpha = 0.16f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = LinkLiftYouTubeRed,
                    modifier = Modifier
                        .padding(12.dp)
                        .size(28.dp),
                )
            }
        },
        title = {
            Text(
                text = "YouTube Authentication",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = reason ?: "YouTube blocked extraction or download due to bot verification, age restriction, or missing cookies.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinkLiftTextSecondary,
                )
                Text(
                    text = "Authenticate via the in-app browser or import session cookies to unlock clean downloads.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LinkLiftTextMuted,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onSignIn,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color(0xFF0F0F0F),
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Login,
                    contentDescription = null,
                    tint = Color(0xFF0F0F0F),
                    modifier = Modifier
                        .size(18.dp)
                        .padding(end = 4.dp),
                )
                Text("Sign In", color = Color(0xFF0F0F0F))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = LinkLiftTextMuted)
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                ) {
                    Text("Open Settings", color = Color.White)
                }
            }
        },
    )
}
