package com.rjnsdev.linklift.engine.instagram

import com.rjnsdev.linklift.engine.model.MediaPreview

/**
 * Optional extra resolvers for [InstagramExtractor] (e.g. Instaloader and yt-dlp via the
 * engine-python module). Apps that ship without Python pass none and use the Kotlin-only path:
 * page HTML, embed/JSON endpoints and GraphQL.
 */
interface InstagramResolverPlugin {
    /** Tried first: resolve a post/reel by [shortcode]. Return null if it can't. */
    fun resolveShortcode(url: String, shortcode: String, defaultDescription: String): MediaPreview?

    /** Tried last, after the Kotlin extractors: a generic resolver for [url]. */
    fun resolveUrl(url: String): MediaPreview?
}
