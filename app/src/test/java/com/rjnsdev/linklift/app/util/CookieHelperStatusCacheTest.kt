package com.rjnsdev.linklift.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CookieHelperStatusCacheTest {

    private fun tempCookieFile(): File =
        File(Files.createTempDirectory("cookies").toFile(), CookieHelper.COOKIE_FILE_NAME)

    private fun netscape(vararg names: String): String = buildString {
        append(CookieHelper.NETSCAPE_HEADER).append('\n')
        names.forEach { append(".youtube.com\tTRUE\t/\tTRUE\t2147483647\t$it\tvalue\n") }
    }

    @Test
    fun missingOrEmptyFileIsNotValid() {
        val file = tempCookieFile()
        assertFalse(CookieHelper.hasValidCookies(file))
        file.writeText("")
        assertFalse(CookieHelper.hasValidCookies(file))
    }

    @Test
    fun rescansWhenFileContentChanges() {
        val file = tempCookieFile()
        file.writeText(netscape("PREF"))
        assertFalse(CookieHelper.hasValidCookies(file))

        // Different length -> cache key changes even if mtime resolution is coarse.
        file.writeText(netscape("PREF", "SAPISID"))
        assertTrue(CookieHelper.hasValidCookies(file))

        file.delete()
        assertFalse(CookieHelper.hasValidCookies(file))
    }

    @Test
    fun cacheIsNotSharedAcrossDifferentFiles() {
        val valid = tempCookieFile().apply { writeText(netscape("SID")) }
        val invalid = tempCookieFile().apply { writeText(netscape("PRF")) } // same length as "SID"
        invalid.setLastModified(valid.lastModified())

        assertTrue(CookieHelper.hasValidCookies(valid))
        assertFalse(CookieHelper.hasValidCookies(invalid))
        assertTrue(CookieHelper.hasValidCookies(valid))
    }
}
