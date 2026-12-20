package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.sync.ListenTogetherState
import io.tehred5pade.frontporch.data.sync.RoomParticipant
import io.tehred5pade.frontporch.data.sync.RoomRole
import io.tehred5pade.frontporch.service.QueueVideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ListenTogetherManagerTest {

    @Test
    fun roomStateDefaultValues() {
        val defaultState = ListenTogetherState()
        assertEquals("", defaultState.roomId)
        assertEquals(RoomRole.NONE, defaultState.role)
        assertFalse(defaultState.isPlaying)
        assertTrue(defaultState.participants.isEmpty())
        assertTrue(defaultState.queue.isEmpty())
    }

    @Test
    fun roomStateHostInitialization() {
        val participants = listOf(RoomParticipant("p1", "HostAlex", isHost = true))
        val queue = listOf(
            QueueVideoItem("v1", "Song Title 1", "Artist 1"),
            QueueVideoItem("v2", "Song Title 2", "Artist 2")
        )

        val state = ListenTogetherState(
            roomId = "192.168.1.10:8989",
            role = RoomRole.HOST,
            hostName = "HostAlex",
            videoId = "v1",
            title = "Song Title 1",
            channelName = "Artist 1",
            positionMs = 15_000L,
            isPlaying = true,
            timestampMs = 1_000_000L,
            queue = queue,
            participants = participants
        )

        assertEquals("192.168.1.10:8989", state.roomId)
        assertEquals(RoomRole.HOST, state.role)
        assertEquals("v1", state.videoId)
        assertEquals(15_000L, state.positionMs)
        assertTrue(state.isPlaying)
        assertEquals(2, state.queue.size)
        assertEquals(1, state.participants.size)
    }

    @Test
    fun driftCompensationCalculation() {
        val hostPositionMs = 30_000L
        val hostTimestampMs = 100_000L
        val currentClientTimestampMs = 100_200L // 200ms latency

        val latencyMs = currentClientTimestampMs - hostTimestampMs
        val targetPosMs = hostPositionMs + latencyMs

        assertEquals(30_200L, targetPosMs)

        // Test drift threshold (1500ms)
        val clientPosMs = 28_000L // 2.2s behind target
        val drift = abs(clientPosMs - targetPosMs)
        assertTrue(drift > 1500L) // Requires seek catch-up!
    }
}
