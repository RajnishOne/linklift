package com.rjnsdev.linklift.app.extractor

import com.rjnsdev.linklift.app.MediaKind

data class ExtractedPageMedia(
    val mediaUrl: String,
    val mimeType: String?,
    val kind: MediaKind,
    val title: String?,
    val description: String?,
    val platformLabel: String?,
    val thumbnailUrl: String? = null,
)
