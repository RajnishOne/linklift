package com.rjnsdev.linklift.app.util

import com.rjnsdev.linklift.app.DownloadEntry
import com.rjnsdev.linklift.app.DownloadState
import com.rjnsdev.linklift.engine.util.isYouTubeAuthRequired
import com.rjnsdev.linklift.engine.util.isYouTubeUrl

/**
 * Whether a failed download should offer YouTube sign-in. Only when its error points at sign-in:
 * other failures (network, storage, muxing) aren't fixed by signing in again (#119).
 */
internal fun needsYouTubeSignIn(download: DownloadEntry, hasCookies: Boolean): Boolean =
    download.state == DownloadState.Failed && isYouTubeAuthRequired(
        isYt = download.sourceUrl?.let { isYouTubeUrl(it) } == true,
        hasCookies = hasCookies,
        errMsg = "${download.description} ${download.dmFailureCode ?: ""}",
    )
