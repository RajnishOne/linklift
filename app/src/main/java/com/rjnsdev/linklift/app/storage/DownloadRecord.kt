package com.rjnsdev.linklift.app.storage

/**
 * Structured database entity representing a tracked download and its metadata.
 */
data class DownloadRecord(
    val id: Long,
    val sourceUrl: String,
    val subfolder: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)
