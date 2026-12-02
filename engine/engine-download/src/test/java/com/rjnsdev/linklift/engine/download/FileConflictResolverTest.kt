package com.rjnsdev.linklift.engine.download


import com.rjnsdev.linklift.engine.model.*

import com.rjnsdev.linklift.engine.model.FileConflictBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the real decision logic (#69); before this the resolver itself was untested. */
class FileConflictResolverTest {

    private fun existing(vararg names: String): (String) -> Boolean = { it in names.toSet() }

    @Test
    fun noConflictProceedsWithOriginalNameForEveryPolicy() {
        FileConflictBehavior.entries.forEach { policy ->
            assertEquals(
                ConflictDecision.Proceed("video.mp4"),
                FileConflictResolver.decide("video.mp4", policy, existing()),
            )
        }
    }

    @Test
    fun skipPolicySkipsExistingFile() {
        assertEquals(
            ConflictDecision.Skip,
            FileConflictResolver.decide("video.mp4", FileConflictBehavior.Skip, existing("video.mp4")),
        )
    }

    @Test
    fun overwriteReplacesWithoutAnySideEffects() {
        // #44: the decision must not delete anything; it only asks the writer to replace.
        val lookedUp = mutableListOf<String>()
        val decision = FileConflictResolver.decide("video.mp4", FileConflictBehavior.Overwrite) {
            lookedUp += it
            it == "video.mp4"
        }
        assertEquals(ConflictDecision.Replace("video.mp4"), decision)
        assertEquals(listOf("video.mp4"), lookedUp)
    }

    @Test
    fun renamePicksFirstFreeNumberedName() {
        val decision = FileConflictResolver.decide(
            "video.mp4",
            FileConflictBehavior.Rename,
            existing("video.mp4", "video (1).mp4", "video (2).mp4"),
        )
        assertEquals(ConflictDecision.Proceed("video (3).mp4"), decision)
    }

    @Test
    fun renameKeepsOnlyTheLastExtension() {
        val decision = FileConflictResolver.decide(
            "song.final.mp3",
            FileConflictBehavior.Rename,
            existing("song.final.mp3"),
        )
        assertEquals(ConflictDecision.Proceed("song.final (1).mp3"), decision)
    }

    @Test
    fun renameHandlesNamesWithoutExtensionOrLeadingDot() {
        assertEquals(
            ConflictDecision.Proceed("README (1)"),
            FileConflictResolver.decide("README", FileConflictBehavior.Rename, existing("README")),
        )
        assertEquals(
            ConflictDecision.Proceed(".hidden (1)"),
            FileConflictResolver.decide(".hidden", FileConflictBehavior.Rename, existing(".hidden")),
        )
    }

    @Test
    fun renameStopsAtAttemptCapInsteadOfLoopingForever() {
        val decision = FileConflictResolver.decide("x.mp4", FileConflictBehavior.Rename) { true }
        assertTrue(decision is ConflictDecision.Proceed)
        assertEquals("x (1000).mp4", (decision as ConflictDecision.Proceed).fileName)
    }
}
