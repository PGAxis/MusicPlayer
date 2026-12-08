package dev.pgaxis.musicaxs.orbit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrbitAdmissionTest {
    @Test
    fun declineBlocksRetriesForFiveSeconds() {
        val admission = OrbitAdmission()
        val declined = admission.decline("guest", 1_000)
        assertEquals(OrbitJoinStatus.DECLINED, declined.status)
        assertEquals(5_000L, declined.retryAfterMs)

        val retry = checkNotNull(admission.check("guest", 5_999))
        assertEquals(OrbitJoinStatus.COOLDOWN, retry.status)
        assertEquals(1L, retry.retryAfterMs)
        assertNull(admission.check("guest", 6_000))
    }

    @Test
    fun onlyExplicitDeclinesCountTowardBlock() {
        val admission = OrbitAdmission()
        repeat(5) { assertNull(admission.check("guest", 0)) }
        admission.decline("guest", 0)
        repeat(5) { assertEquals(OrbitJoinStatus.COOLDOWN, admission.check("guest", 1)?.status) }
        assertEquals(OrbitJoinStatus.DECLINED, admission.decline("guest", 5_000).status)
        assertEquals(OrbitJoinStatus.BLOCKED, admission.decline("guest", 10_000).status)
        assertEquals(OrbitJoinStatus.BLOCKED, admission.check("guest", Long.MAX_VALUE)?.status)
    }

    @Test
    fun blocksArePerDeviceAndClearWhenTheSessionRestarts() {
        val admission = OrbitAdmission()
        repeat(3) { admission.decline("first", it * 5_000L) }
        admission.decline("second", 10_000)
        assertEquals(OrbitJoinStatus.BLOCKED, admission.check("first", 10_001)?.status)
        assertEquals(OrbitJoinStatus.COOLDOWN, admission.check("second", 10_001)?.status)
        assertNull(admission.check("third", 10_001))

        admission.reset()
        assertNull(admission.check("first", 10_002))
        assertNull(admission.check("second", 10_002))
        assertEquals(OrbitJoinStatus.DECLINED, admission.decline("first", 10_002).status)
    }
}
