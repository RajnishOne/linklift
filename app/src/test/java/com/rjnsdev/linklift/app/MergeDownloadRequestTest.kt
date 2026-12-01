package com.rjnsdev.linklift.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MergeDownloadRequestTest {

    @Test
    fun mergeDownloadRequestPreservesAllProperties() {
        val request = MergeDownloadRequest(
            jobId = "test_job_1",
            sourceUrl = "https://example.com/video",
            title = "Sample Video",
            description = "Sample Description",
            outputFileName = "Sample_Video.mp4",
            mimeType = "video/mp4",
            videoUrl = "https://example.com/video.mp4",
            videoExt = "mp4",
            videoHeaders = mapOf("Authorization" to "Bearer token"),
            videoSize = 1000L,
            audioUrl = "https://example.com/audio.m4a",
            audioExt = "m4a",
            audioHeaders = emptyMap(),
            audioSize = 200L,
            subfolder = "Music",
            isPriority = true,
            conflictBehavior = "Overwrite",
            subtitleUrl = null,
            subtitleExt = null,
            downloadSubtitles = false,
            thumbnailUrl = null,
            downloadThumbnails = false,
            videoDescription = null,
            downloadDescriptions = false,
        )

        assertEquals("test_job_1", request.jobId)
        assertEquals("https://example.com/video", request.sourceUrl)
        assertEquals("Sample Video", request.title)
        assertEquals("https://example.com/video.mp4", request.videoUrl)
        assertEquals("mp4", request.videoExt)
        assertEquals("Music", request.subfolder)
        assertEquals("Overwrite", request.conflictBehavior)
        assertNull(request.subtitleUrl)
    }
}
