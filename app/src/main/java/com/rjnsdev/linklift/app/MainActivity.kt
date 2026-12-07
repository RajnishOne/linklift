package com.rjnsdev.linklift.app


import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.rjnsdev.linklift.app.ui.LinkLiftRoot

class MainActivity : ComponentActivity() {
    private val viewModel: LinkLiftViewModel by viewModels()

    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (!viewModel.handleBackPress()) {
                finish()
            }
        }
    }

    /**
     * Android 13+ requires [Manifest.permission.POST_NOTIFICATIONS] at runtime
     * or the system hides **all** notifications from this app — including
     * DownloadManager's in-progress and finished download notifications.
     */
    private val requestPostNotificationsPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    private var pendingDownloadAction: (() -> Unit)? = null

    /**
     * Android 9 and lower (API <= 28) requires [Manifest.permission.WRITE_EXTERNAL_STORAGE]
     * to save to public Download/LinkLift directory.
     */
    private val requestStoragePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        if (isGranted) {
            pendingDownloadAction?.invoke()
        } else {
            viewModel.showMessage("Storage permission is required to save downloads on Android 9 and below.")
        }
        pendingDownloadAction = null
    }

    /** Android 13+ (API 33): runtime permission or no DownloadManager / app notifications. */
    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        requestPostNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun ensureDownloadPermissions(onGranted: () -> Unit) {
        requestPostNotificationsIfNeeded()
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                onGranted()
            } else {
                pendingDownloadAction = onGranted
                requestStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        } else {
            onGranted()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        onBackPressedDispatcher.addCallback(this, backPressedCallback)
        setContent {
            LinkLiftRoot(
                viewModel = viewModel,
                ensureDownloadPermission = ::ensureDownloadPermissions,
            )
        }
        handleIncomingShareIntent(intent)
        handleIncomingNotificationIntent(intent)
        // After the first frame, start Python in the background (#57). Posting to the decor
        // view defers it past the initial layout/draw so it doesn't compete with startup.
        window.decorView.post { viewModel.warmUpEngine() }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForeground()
    }

    override fun onResume() {
        super.onResume()
        // Start merge jobs Android refused to start while the app was in the background (#49).
        // onResume rather than onStart: by now the app is certainly foreground, so the start isn't
        // refused again (a refused job would otherwise wait for the next return to the app).
        MergeDownloadService.startDeferred(applicationContext)
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
        handleIncomingNotificationIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.clipData?.getItemAt(0)?.text?.toString()
            ?: intent.dataString

        val handled = viewModel.handleSharedText(sharedText, isFromShare = true)
        if (handled) {
            setIntent(Intent())
        }
    }

    private fun handleIncomingNotificationIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val targetScreen = intent.getStringExtra(EXTRA_TARGET_SCREEN)
        if (action == ACTION_VIEW_DOWNLOADS || targetScreen == AppScreen.Downloads.name) {
            val downloadId = if (intent.hasExtra(EXTRA_DOWNLOAD_ID)) {
                intent.getStringExtra(EXTRA_DOWNLOAD_ID)?.let { DownloadId.fromString(it) }
                    ?: intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L).takeIf { it != -1L }?.let { DownloadId.fromLong(it) }
            } else {
                null
            }
            viewModel.handleNotificationNavigation(downloadId)
            setIntent(Intent())
        }
    }
}

