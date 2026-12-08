package dev.pgaxis.musicaxs.orbit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class OrbitQueueTest {
    @Test
    fun twoMovesOfTheSameEntryApplyToThatEntry() {
        val queue = mutableListOf("first", "song", "middle", "last")
        queue.applyMove(OrbitQueueMove("song", "first", null, preferAfter = false))
        queue.applyMove(OrbitQueueMove("song", null, "last", preferAfter = true))
        assertEquals(listOf("first", "middle", "last", "song"), queue)
    }

    @Test
    fun movesUseEntryIdsWhenIndicesShiftAndSongsAreDuplicated() {
        val queue = mutableListOf("song-copy-1", "other", "song-copy-2", "target", "last")
        queue.applyMove(OrbitQueueMove("other", null, "last", preferAfter = true))
        queue.applyMove(OrbitQueueMove("song-copy-2", "last", "target", preferAfter = true))
        assertEquals(listOf("song-copy-1", "target", "song-copy-2", "last", "other"), queue)
    }

    @Test
    fun deletedDestinationUsesTheOtherNeighbor() {
        val queue = mutableListOf("first", "song", "last")
        queue.applyMove(OrbitQueueMove("song", "first", "deleted", preferAfter = true))
        assertEquals(listOf("song", "first", "last"), queue)
    }

    @Test
    fun moveCannotBringBackDeletedEntry() {
        assertNull(OrbitQueueMove("removed", "last", "first", preferAfter = false)
            .destination(listOf("first", "last")))
    }

    @Test
    fun playingExtrapolatesFromLatestSampleIncludingAfterSeek() {
        val beforeSeek = playback(position = 27, sampledAt = 27)
        val afterSeek = beforeSeek.copy(positionMs = 3_000, sampledAtMs = 35, seekSerial = 1)
        assertEquals(29L, beforeSeek.positionAt(29))
        assertEquals(3_005L, afterSeek.positionAt(40))
    }

    @Test
    fun pausedAndBufferingPositionsDoNotAdvance() {
        val sample = playback(position = 29, sampledAt = 100)
        assertEquals(29L, sample.copy(playing = false, advancing = false).positionAt(900))
        assertEquals(29L, sample.copy(advancing = false).positionAt(900))
    }

    @Test
    fun pausedSeekUsesTheNewPositionBeforePlaybackResumes() {
        val paused = playback(position = 163_000, sampledAt = 100)
            .copy(playing = false, advancing = false)
        val seek = paused.copy(positionMs = 132_000, sampledAtMs = 200, seekSerial = 1)
        assertEquals(132_000L, seek.positionAt(600))
    }

    @Test
    fun previousRestartsOnlyAfterFiveSeconds() {
        assertFalse(shouldRestartSharedTrack(0))
        assertFalse(shouldRestartSharedTrack(5_000))
        assertTrue(shouldRestartSharedTrack(5_001))
    }

    private fun playback(position: Long, sampledAt: Long) = OrbitMessage.QueuePlayback(
        revision = 0, currentId = "song", positionMs = position, playing = true,
        advancing = true, repeatMode = 0, shuffled = false, seekSerial = 0, sampledAtMs = sampledAt
    )

    private fun MutableList<String>.applyMove(move: OrbitQueueMove) {
        val target = checkNotNull(move.destination(this))
        add(target, removeAt(indexOf(move.id)))
    }
}
