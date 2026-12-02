package com.rjnsdev.linklift.engine.instagram

import com.rjnsdev.linklift.engine.model.*
import com.rjnsdev.linklift.engine.util.*

import com.rjnsdev.linklift.engine.model.MediaKind
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #59: HTML extraction is now parse-once and testable without a Context. */
class InstagramHtmlExtractorTest {

    private val reelUrl = "https://www.instagram.com/reel/ABC123/"
    private val postUrl = "https://www.instagram.com/p/XYZ789/"

    private val ogVideoPage = """
        <html><head>
          <title>Sunset timelapse | Instagram</title>
          <meta property="og:title" content="Sunset timelapse • Instagram reel | Instagram">
          <meta property="og:video:secure_url" content="https://scontent.cdninstagram.com/v/reel.mp4?efg=1&amp;oh=abc">
          <meta property="og:image" content="https://scontent.cdninstagram.com/v/thumb.jpg">
        </head><body></body></html>
    """.trimIndent()

    @Test
    fun ogVideoWinsOverImageAndHtmlEntitiesAreDecoded() {
        val media = InstagramHtmlExtractor.extract(reelUrl, ogVideoPage, pageTitle = "Sunset")!!
        assertEquals(MediaKind.Video, media.kind)
        assertEquals("https://scontent.cdninstagram.com/v/reel.mp4?efg=1&oh=abc", media.mediaUrl)
        assertEquals("video/*", media.mimeType)
        assertEquals("Sunset", media.title)
        assertEquals("From a public Instagram reel", media.description)
        assertEquals("Instagram", media.platformLabel)
    }

    @Test
    fun embeddedJsonVideoWithEscapedSlashesIsFound() {
        val html = """<html><body><script>{"xdt_shortcode_media":{"id":"1","video_versions":[{"width":720,""" +
            """"url":"https:\/\/scontent.cdninstagram.com\/v\/clip.mp4?x=1&y=2"}]}}</script></body></html>"""
        val media = InstagramHtmlExtractor.extract(reelUrl, html, pageTitle = null)!!
        assertEquals(MediaKind.Video, media.kind)
        assertEquals("https://scontent.cdninstagram.com/v/clip.mp4?x=1&y=2", media.mediaUrl)
    }

    @Test
    fun postWithoutVideoFallsBackToImage() {
        val html = """<html><head><meta property="og:image" content="https://scontent.cdninstagram.com/p/photo.jpg"></head></html>"""
        val media = InstagramHtmlExtractor.extract(postUrl, html, pageTitle = null)!!
        assertEquals(MediaKind.Image, media.kind)
        assertEquals("image/*", media.mimeType)
        assertEquals("From a public Instagram post", media.description)
    }

    @Test
    fun pageWithoutMediaReturnsNull() {
        assertNull(InstagramHtmlExtractor.extract(postUrl, "<html><head><title>Login • Instagram</title></head></html>", null))
    }

    @Test
    fun parseOnceOverloadMatchesStringOverload() {
        val document = Jsoup.parse(ogVideoPage, reelUrl)
        assertEquals(
            InstagramHtmlExtractor.extract(reelUrl, ogVideoPage, "t"),
            InstagramHtmlExtractor.extract(reelUrl, ogVideoPage, document, "t"),
        )
    }

    @Test
    fun pageTitlePrefersOgTitleAndStripsSiteSuffix() {
        assertEquals("Sunset timelapse • Instagram reel", InstagramHtmlExtractor.pageTitle(Jsoup.parse(ogVideoPage, reelUrl)))
        val titleOnly = Jsoup.parse("<html><head><title>Beach day - Instagram</title></head></html>", postUrl)
        assertEquals("Beach day", InstagramHtmlExtractor.pageTitle(titleOnly))
    }
}
