package com.rjnsdev.linklift.app.navigation

import com.rjnsdev.linklift.app.AppScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the back-stack behaviour the ViewModel relies on (#69, needed before #47). Each test
 * replays the navigator calls the ViewModel makes for one user flow.
 */
class ScreenNavigatorTest {

    private var now = 10_000L
    private val navigator = ScreenNavigator(clock = { now })

    @Test
    fun sharedLinkBackReturnsToDashboard() {
        // handleSharedText on a cold start: stack empty, seeds Home (#4 / #6).
        navigator.seedHomeForShare()
        // analyzeInput from Home: Home is already on top, not pushed again.
        navigator.pushOrigin(AppScreen.Home)
        assertEquals(listOf(AppScreen.Home), navigator.snapshot())
        // Processing -> Preview, then back from Preview.
        assertEquals(AppScreen.Home, navigator.pop())
        assertTrue(navigator.isEmpty())
    }

    @Test
    fun sharedLinkOnTopOfDownloadsKeepsExistingStack() {
        navigator.open(current = AppScreen.Home, target = AppScreen.Downloads)
        navigator.seedHomeForShare()
        assertEquals(listOf(AppScreen.Home), navigator.snapshot())
    }

    @Test
    fun analysisFailurePopsBackToOrigin() {
        navigator.open(current = AppScreen.Home, target = AppScreen.Downloads)
        // Re-analyse from Downloads ("regenerate"): Downloads is the origin.
        navigator.pushOrigin(AppScreen.Downloads)
        assertEquals(listOf(AppScreen.Home, AppScreen.Downloads), navigator.snapshot())
        // The error path of analyzeLink pops once.
        assertEquals(AppScreen.Downloads, navigator.pop())
        assertEquals(AppScreen.Home, navigator.pop())
    }

    @Test
    fun playlistFallbackToSingleVideoKeepsOneOriginEntry() {
        // watch?v=..&list=..: resolveAsPlaylist fails and falls back to analyzeLink(single) (#18).
        // Neither path pushes again from Processing, so one back press returns to Home.
        navigator.pushOrigin(AppScreen.Home)
        navigator.pushOrigin(AppScreen.Processing) // ignored: transient
        assertEquals(listOf(AppScreen.Home), navigator.snapshot())
        assertEquals(AppScreen.Home, navigator.pop())
        assertTrue(navigator.isEmpty())
    }

    @Test
    fun cancelProcessingReturnsToOriginScreen() {
        navigator.open(current = AppScreen.Home, target = AppScreen.Settings)
        navigator.pushOrigin(AppScreen.Settings)
        // cancelAnalysis pops.
        assertEquals(AppScreen.Settings, navigator.pop())
    }

    @Test
    fun transientScreensAreNeverRecorded() {
        listOf(AppScreen.Processing, AppScreen.Preview, AppScreen.Batch).forEach {
            navigator.pushOrigin(it)
            navigator.open(current = it, target = AppScreen.Downloads)
        }
        assertTrue(navigator.isEmpty())
    }

    @Test
    fun openingHomeClearsStackAndSameScreenIsNoOp() {
        navigator.open(AppScreen.Home, AppScreen.Downloads)
        navigator.open(AppScreen.Downloads, AppScreen.Settings)
        assertEquals(listOf(AppScreen.Home, AppScreen.Downloads), navigator.snapshot())
        assertFalse(navigator.open(AppScreen.Settings, AppScreen.Settings))
        assertTrue(navigator.open(AppScreen.Settings, AppScreen.Home))
        assertTrue(navigator.isEmpty())
    }

    @Test
    fun popOnEmptyStackReturnsHome() {
        assertEquals(AppScreen.Home, navigator.pop())
    }

    @Test
    fun doubleBackOnHomeExitsWithinWindow() {
        assertEquals(ScreenNavigator.HomeBack.ShowExitHint, navigator.backFromHome())
        now += 500
        assertEquals(ScreenNavigator.HomeBack.Exit, navigator.backFromHome())
    }

    @Test
    fun slowSecondBackShowsHintAgain() {
        assertEquals(ScreenNavigator.HomeBack.ShowExitHint, navigator.backFromHome())
        now += ScreenNavigator.EXIT_WINDOW_MS + 1
        assertEquals(ScreenNavigator.HomeBack.ShowExitHint, navigator.backFromHome())
    }

    @Test
    fun backOnHomeWithStackNavigatesInsteadOfExiting() {
        navigator.seedHomeForShare()
        assertEquals(ScreenNavigator.HomeBack.NavigateTo(AppScreen.Home), navigator.backFromHome())
        assertEquals(ScreenNavigator.HomeBack.ShowExitHint, navigator.backFromHome())
    }

    @Test
    fun concurrentPushAndPopDoNotCorruptStack() = runBlocking {
        val screens = listOf(AppScreen.Home, AppScreen.Downloads, AppScreen.Settings)
        val jobs = (0 until 64).map { worker ->
            async(Dispatchers.Default) {
                repeat(2_000) { i ->
                    if ((worker + i) % 2 == 0) {
                        navigator.pushOrigin(screens[(worker + i) % screens.size])
                    } else {
                        navigator.pop()
                    }
                }
            }
        }
        jobs.awaitAll()
        // Invariant: never two identical screens in a row, and the stack is still usable.
        navigator.snapshot().zipWithNext().forEach { (a, b) -> assertTrue(a != b) }
        while (!navigator.isEmpty()) navigator.pop()
        assertEquals(AppScreen.Home, navigator.pop())
    }
}
