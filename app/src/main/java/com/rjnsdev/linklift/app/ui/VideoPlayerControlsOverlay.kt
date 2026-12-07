@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.rjnsdev.linklift.app.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionOff
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.ui.AspectRatioFrameLayout
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.ui.theme.LinkLiftAccentBright

@Composable
internal fun BoxScope.VideoPlayerControlsOverlay(
    isControlsVisible: Boolean,
    isFull: Boolean,
    onBack: (() -> Unit)?,
    onExitFullscreen: () -> Unit,
    availableSubtitles: List<SubtitleTrackOption>,
    selectedSubtitleIndex: Int,
    onSubtitleToggle: () -> Unit,
    resizeMode: Int,
    onResizeModeToggle: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val context = LocalContext.current

    // Top-left back action button overlay
    if (isFull || onBack != null) {
        AnimatedVisibility(
            visible = isControlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            IconButton(
                onClick = {
                    if (isFull) {
                        onExitFullscreen()
                    } else {
                        onBack?.invoke()
                    }
                },
                modifier = Modifier
                    .padding(if (isFull) 16.dp else 8.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(if (isFull) R.string.player_exit_fullscreen else R.string.player_back),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }

    // Top-right quick actions bar overlay
    AnimatedVisibility(
        visible = isControlsVisible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.TopEnd),
    ) {
        Row(
            modifier = Modifier
                .padding(if (isFull) 16.dp else 8.dp)
                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // CC Subtitle Quick Toggle
            val hasCc = availableSubtitles.isNotEmpty()
            val noCcMessage = stringResource(R.string.player_no_cc)
            IconButton(
                onClick = {
                    if (hasCc) {
                        onSubtitleToggle()
                    } else {
                        Toast.makeText(context, noCcMessage, Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = if (hasCc && selectedSubtitleIndex >= 0) Icons.Rounded.ClosedCaption else Icons.Rounded.ClosedCaptionOff,
                    contentDescription = stringResource(if (hasCc) R.string.player_cc else R.string.player_cc_unavailable),
                    tint = when {
                        !hasCc -> Color.White.copy(alpha = 0.35f)
                        selectedSubtitleIndex >= 0 -> LinkLiftAccentBright
                        else -> Color.White
                    },
                    modifier = Modifier.size(20.dp),
                )
            }

            // Aspect Ratio Quick Toggle
            IconButton(
                onClick = onResizeModeToggle,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AspectRatio,
                    contentDescription = stringResource(R.string.player_aspect_ratio),
                    tint = if (resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) LinkLiftAccentBright else Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }

            // Player Settings (Speed, Tracks, etc.)
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.player_settings),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }

            // Fullscreen Toggle
            IconButton(
                onClick = onToggleFullscreen,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = if (isFull) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = stringResource(R.string.player_toggle_fullscreen),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
