package com.rjnsdev.linklift.engine.python

import com.rjnsdev.linklift.engine.instagram.InstagramResolverPlugin
import com.rjnsdev.linklift.engine.model.MediaPreview

/** Plugs Instaloader (by shortcode) and yt-dlp (generic fallback) into the Instagram extractor. */
class PythonInstagramResolver(private val resolver: PythonMediaResolver) : InstagramResolverPlugin {

    override fun resolveShortcode(url: String, shortcode: String, defaultDescription: String): MediaPreview? =
        resolver.buildPreviewFromPythonPayload(
            sourceUrl = url,
            payload = resolver.resolveInstagramShortcode(shortcode),
            defaultDescription = defaultDescription,
            hostLabelOverride = "Instagram",
        )

    override fun resolveUrl(url: String): MediaPreview? = resolver.invokePythonResolver(url)
}
