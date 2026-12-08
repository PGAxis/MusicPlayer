package dev.pgaxis.musicaxs.orbit

data class OrbitJoinRequest(val id: String, val deviceName: String)

internal enum class OrbitJoinStatus { ACCEPTED, DECLINED, COOLDOWN, BLOCKED, PENDING, EXPIRED, UPDATE_REQUIRED, CONNECTION_LOST }

internal data class OrbitJoinFailure(val status: OrbitJoinStatus, val retryAtMs: Long)

internal class OrbitAdmission {
    private data class Declines(val count: Int, val retryAtMs: Long)

    private val declines = mutableMapOf<String, Declines>()

    fun check(deviceId: String, nowMs: Long): OrbitMessage.JoinResult? {
        val history = declines[deviceId] ?: return null
        if (history.count >= 3) return OrbitMessage.JoinResult(OrbitJoinStatus.BLOCKED)
        val remaining = history.retryAtMs - nowMs
        return if (remaining > 0) OrbitMessage.JoinResult(OrbitJoinStatus.COOLDOWN, remaining) else null
    }

    fun decline(deviceId: String, nowMs: Long): OrbitMessage.JoinResult {
        val count = (declines[deviceId]?.count ?: 0) + 1
        declines[deviceId] = Declines(count, nowMs + 5_000)
        return if (count >= 3) OrbitMessage.JoinResult(OrbitJoinStatus.BLOCKED)
        else OrbitMessage.JoinResult(OrbitJoinStatus.DECLINED, 5_000)
    }

    fun reset() = declines.clear()
}
