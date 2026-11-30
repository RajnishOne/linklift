package com.rjnsdev.linklift.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.ui.theme.LinkLiftError
import com.rjnsdev.linklift.app.ui.theme.LinkLiftSurface
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextMuted
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary

@Composable
internal fun DeleteDownloadsConfirmationDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (deleteFilesFromStorage: Boolean) -> Unit,
) {
    var deleteFilesFromStorage by rememberSaveable { mutableStateOf(true) }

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
                    imageVector = Icons.Rounded.Delete,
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
                text = if (count == 1) {
                    stringResource(R.string.dialog_delete_title_single)
                } else {
                    stringResource(R.string.dialog_delete_title_multiple, count)
                },
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (count == 1) {
                        "Are you sure you want to remove this download?"
                    } else {
                        "Are you sure you want to remove these $count downloads?"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = LinkLiftTextSecondary,
                )
                Surface(
                    onClick = { deleteFilesFromStorage = !deleteFilesFromStorage },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(
                        1.dp,
                        if (deleteFilesFromStorage) LinkLiftError.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.1f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(
                            checked = deleteFilesFromStorage,
                            onCheckedChange = { deleteFilesFromStorage = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = LinkLiftError,
                                checkmarkColor = Color.White,
                                uncheckedColor = LinkLiftTextMuted,
                            ),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.dialog_delete_from_storage),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                            Text(
                                text = if (deleteFilesFromStorage) {
                                    "Permanently removes files from storage to free up space."
                                } else {
                                    "Files will remain in Download/LinkLift."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkLiftTextMuted,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(deleteFilesFromStorage) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (deleteFilesFromStorage) LinkLiftError else Color.White.copy(alpha = 0.14f),
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    if (deleteFilesFromStorage) {
                        stringResource(R.string.dialog_delete_confirm)
                    } else {
                        stringResource(R.string.dialog_delete_remove_list)
                    }
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(stringResource(R.string.dialog_cancel), color = LinkLiftTextSecondary)
            }
        },
    )
}
