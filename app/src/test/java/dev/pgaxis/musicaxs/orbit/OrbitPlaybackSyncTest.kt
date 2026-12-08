package dev.pgaxis.musicaxs.orbit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrbitPlaybackSyncTest {
    @Test
    fun clockOffsetExcludesHostProcessingTimeAndPrefersFastTrips() {
        val calibration = OrbitClockCalibration()
        // Both directions take 10 ms; the host clock is 5,000 ms ahead.
        calibration.record(1_000, 6_010, 6_090, 1_100)
        // The reply takes 100 ms longer than the request, biasing this slower sample.
        calibration.record(2_000, 7_010, 7_010, 2_120)
        assertEquals(5_000L, calibration.offsetMs)
    }

    @Test
    fun clockFilterForgetsOldSamplesAndResetsBetweenSessions() {
        val calibration = OrbitClockCalibration()
        calibration.record(1_000, 6_001, 6_001, 1_002)
        repeat(10) { sample ->
            val sent = 2_000L + sample * 100
            calibration.record(sent, sent + 6_010, sent + 6_010, sent + 20)
        }
        assertEquals(6_000L, calibration.offsetMs)
        calibration.clear()
        assertNull(calibration.offsetMs)
    }

    @Test
    fun impossibleClockSamplesDoNotSetAnOffset() {
        val calibration = OrbitClockCalibration()
        calibration.record(1_000, 6_000, 6_100, 1_050)
        calibration.record(1_000, 6_100, 6_000, 1_050)
        assertNull(calibration.offsetMs)
    }

    @Test
    fun driftCorrectionSpeedsUpLateGuestsAndSlowsEarlyGuests() {
        assertEquals(1.02f, orbitSpeedForDrift(80, 1f), 0.001f)
        assertEquals(0.98f, orbitSpeedForDrift(-80, 1f), 0.001f)
        assertEquals(1f, orbitSpeedForDrift(25, 1f), 0f)
    }

    @Test
    fun correctionIsBoundedRelativeToTheHostsSpeed() {
        assertEquals(1.03f, orbitSpeedForDrift(400, 1f), 0.001f)
        assertEquals(0.97f, orbitSpeedForDrift(-400, 1f), 0.001f)
        assertEquals(1.53f, orbitSpeedForDrift(80, 1.5f), 0.001f)
    }

    @Test
    fun playbackSampleCanUseTheMonotonicClockAndHostSpeed() {
        val state = OrbitMessage.QueuePlayback(
            revision = 0, currentId = "song", positionMs = 132_000, playing = true,
            advancing = true, repeatMode = 0, shuffled = false, seekSerial = 0,
            sampledAtMs = 1_700_000_000_000, sampledAtElapsedMs = 8_000, speed = 1.5f
        )
        assertEquals(132_150L, state.positionAt(8_100, checkNotNull(state.sampledAtElapsedMs)))
        assertEquals(132_000L, state.copy(playing = false, advancing = false)
            .positionAt(8_100, checkNotNull(state.sampledAtElapsedMs)))
    }
}
