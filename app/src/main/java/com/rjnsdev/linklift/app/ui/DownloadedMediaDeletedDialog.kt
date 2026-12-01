package com.rjnsdev.linklift.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.DownloadEntry
import com.rjnsdev.linklift.app.ui.theme.LinkLiftError
import com.rjnsdev.linklift.app.ui.theme.LinkLiftSurface
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextMuted
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary

@Composable
internal fun DownloadedMediaDeletedDialog(
    download: DownloadEntry,
    onDismiss: () -> Unit,
    onReanalyze: () -> Unit,
) {
    val hasSourceUrl = !download.sourceUrl.isNullOrBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = LinkLiftSurface,
        icon = {
            Surface(
                shape = CircleShape,
                color = LinkLiftError.copy(alpha = 0.16f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = LinkLiftError,
                    modifier = Modifier
                        .padding(12.dp)
                        .size(28.dp),
                )
            }
        },
        title = {
            Text(
                text = stringResource(R.string.dialog_file_deleted_title),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "\"${download.title}\" is no longer available on your device storage. It may have been deleted or moved.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinkLiftTextSecondary,
                )
                if (hasSourceUrl) {
                    Text(
                        text = "Would you like to re-analyze the link to download it again?",
                        style = MaterialTheme.typography.bodySmall,
                        color = LinkLiftTextMuted,
                    )
                }
            }
        },
        confirmButton = {
            if (hasSourceUrl) {
                Button(
                    onClick = onReanalyze,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF0F0F0F),
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 4.dp),
                    )
                    Text(stringResource(R.string.dialog_file_deleted_reanalyze), fontWeight = FontWeight.SemiBold)
                }
            } else {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF0F0F0F),
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.dialog_ok), fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = if (hasSourceUrl) {
            {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.dialog_cancel), color = LinkLiftTextMuted)
                }
            }
        } else null,
    )
}
