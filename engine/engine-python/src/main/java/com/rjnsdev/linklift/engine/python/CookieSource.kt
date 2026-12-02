package com.rjnsdev.linklift.engine.python

/**
 * Where the engine gets YouTube session cookies (Netscape cookies.txt) for yt-dlp. The app owns
 * how cookies are obtained and stored; apps without sign-in use [None].
 */
interface CookieSource {
    /** Absolute path of a non-empty cookies.txt, or null when there are no cookies. */
    fun cookieFilePath(): String?

    /** Whether the cookies include a signed-in YouTube session. */
    fun hasValidCookies(): Boolean

    companion object {
        val None: CookieSource = object : CookieSource {
            override fun cookieFilePath(): String? = null
            override fun hasValidCookies(): Boolean = false
        }
    }
}
