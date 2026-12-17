package com.rjnsdev.linklift.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import com.rjnsdev.linklift.app.R
import com.rjnsdev.linklift.app.AudioQualityPreset
import com.rjnsdev.linklift.app.ui.theme.LinkLiftCard
import com.rjnsdev.linklift.app.ui.theme.LinkLiftSurface
import com.rjnsdev.linklift.app.ui.theme.LinkLiftTextSecondary
import com.rjnsdev.linklift.engine.model.AudioFormatPreference

@Composable
internal fun BatchAudioDialog(
    selectedFormat: AudioFormatPreference,
    selectedQuality: AudioQualityPreset,
    onConfirm: (AudioFormatPreference, AudioQualityPreset) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var activeFormat by remember(selectedFormat) { mutableStateOf(selectedFormat) }
    var activeQuality by remember(selectedQuality) { mutableStateOf(selectedQuality) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(24.dp),
        containerColor = LinkLiftSurface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.batch_audio_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.batch_audio_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = LinkLiftTextSecondary,
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.batch_audio_dialog_format),
                        style = MaterialTheme.typography.labelMedium,
                        color = LinkLiftTextSecondary,
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AudioFormatPreference.entries.forEach { format ->
                            val isSelected = format == activeFormat
                            Surface(
                                onClick = { activeFormat = format },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) Color.White.copy(alpha = 0.14f) else LinkLiftCard.copy(alpha = 0.7f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                ),
                            ) {
                                Text(
                                    text = format.label,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) Color.White else LinkLiftTextSecondary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                if (activeFormat == AudioFormatPreference.Mp3) {
                    item {
                        Text(
                            text = stringResource(R.string.batch_audio_dialog_mp3_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = LinkLiftTextSecondary,
                        )
                    }
                }
                item {
                    Text(
                        text = stringResource(R.string.batch_audio_dialog_quality),
                        style = MaterialTheme.typography.labelMedium,
                        color = LinkLiftTextSecondary,
                    )
                }
                items(AudioQualityPreset.entries) { preset ->
                    val isSelected = preset == activeQuality
                    val borderColor = if (isSelected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                    val backgroundColor = if (isSelected) Color.White.copy(alpha = 0.12f) else LinkLiftCard.copy(alpha = 0.7f)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { activeQuality = preset },
                        shape = RoundedCornerShape(16.dp),
                        color = backgroundColor,
                        border = BorderStroke(1.dp, borderColor),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = preset.icon(),
                                contentDescription = null,
                                tint = Color.White,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(preset.labelRes),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                )
                                Text(
                                    text = stringResource(preset.descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LinkLiftTextSecondary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(activeFormat, activeQuality) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color(0xFF0F0F0F),
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
        },
    )
}

/** Shared by the settings screen and the batch audio dialog so both show the same icon per preset. */
internal fun AudioQualityPreset.icon(): ImageVector = when (this) {
    AudioQualityPreset.BestQuality -> Icons.Rounded.Bolt
    AudioQualityPreset.High -> Icons.Rounded.GraphicEq
    AudioQualityPreset.Medium -> Icons.Rounded.Audiotrack
    AudioQualityPreset.SmallestFile -> Icons.Rounded.Speed
}
