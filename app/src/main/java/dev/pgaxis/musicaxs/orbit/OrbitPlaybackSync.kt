package dev.pgaxis.musicaxs.orbit

import kotlin.math.abs

internal const val ORBIT_MAX_PLAYBACK_SAMPLE_AGE_MS = 2_500L
internal const val ORBIT_HARD_SEEK_THRESHOLD_MS = 500L

internal class OrbitClockCalibration {
    private data class Sample(val offsetMs: Long, val roundTripMs: Long)

    private val samples = ArrayDeque<Sample>()

    val offsetMs: Long?
        get() = samples.asReversed().minByOrNull { it.roundTripMs }?.offsetMs

    fun clear() = samples.clear()

    fun record(guestSentMs: Long, hostReceivedMs: Long, hostSentMs: Long, guestReceivedMs: Long) {
        if (guestReceivedMs < guestSentMs || hostSentMs < hostReceivedMs) return
        val roundTrip = (guestReceivedMs - guestSentMs) - (hostSentMs - hostReceivedMs)
        if (roundTrip !in 0..500) return

        // The host's receive and send times exclude its time spent handling the probe.
        val offset = ((hostReceivedMs - guestSentMs) + (hostSentMs - guestReceivedMs)) / 2
        if (samples.size == 10) samples.removeFirst()
        samples.addLast(Sample(offset, roundTrip))
    }
}

internal fun orbitSpeedForDrift(errorMs: Long, hostSpeed: Float): Float {
    if (abs(errorMs) <= 25) return hostSpeed

    // Aim to close the gap over four seconds, with a maximum change of 3%.
    val correction = (errorMs / 4000f).coerceIn(-0.03f, 0.03f)
    return hostSpeed * (1f + correction)
}
