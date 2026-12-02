package com.rjnsdev.linklift.engine.model

import com.rjnsdev.linklift.engine.model.MediaKind

data class ExtractedPageMedia(
    val mediaUrl: String,
    val mimeType: String?,
    val kind: MediaKind,
    val title: String?,
    val description: String?,
    val platformLabel: String?,
    val thumbnailUrl: String? = null,
)
