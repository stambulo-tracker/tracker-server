package com.stambulo.tracker.v2

import java.time.Instant
import kotlin.test.*

class V2LogicTest {
    private val id = "4eec12be-6e13-4b68-a8bd-41a835a28731"
    private val now = Instant.parse("2026-11-24T12:00:00Z")
    private val cutoff = Instant.parse("2026-05-24T12:00:00Z")
    private val point = Point(id, 47.0, 28.8, 10f, "2026-06-01T12:00:00Z")

    @Test fun `identical duplicates are processed once and acknowledged once`() {
        var calls = 0
        val result = processPoints(listOf(point, point.copy(id = id.uppercase()))) { calls++; null }
        assertEquals(1, calls)
        assertEquals(listOf(id), result.acknowledged)
        assertTrue(result.rejected.isEmpty())
    }

    @Test fun `conflicting duplicates are rejected before persistence`() {
        var calls = 0
        val result = processPoints(listOf(point, point.copy(latitude = 48.0))) { calls++; null }
        assertEquals(0, calls)
        assertTrue(result.acknowledged.isEmpty())
        assertEquals("batch_id_conflict", result.rejected[id])
    }

    @Test fun `same uuid content repeats acknowledge and conflicting stored content rejects`() {
        assertNull(processPoint(point, now, cutoff, { "acknowledged" }, { fail("unexpected insert") }))
        assertEquals("id_conflict", processPoint(point, now, cutoff, { "id_conflict" }, { fail("unexpected insert") }))
    }

    @Test fun `expired existing point is acknowledged but missing point is rejected`() {
        val expired = point.copy(measuredAt = "2026-05-24T11:59:59Z")
        assertNull(processPoint(expired, now, cutoff, { "acknowledged" }, { fail("unexpected insert") }))
        assertEquals("expired", processPoint(expired, now, cutoff, { null }, { fail("unexpected insert") }))
    }

    @Test fun `new point must exist after insertion before acknowledgement`() {
        var saved = false
        assertNull(processPoint(point, now, cutoff, { if (saved) "acknowledged" else null }, { saved = true }))
        assertFailsWith<IllegalStateException> { processPoint(point, now, cutoff, { null }, {}) }
    }

    @Test fun `temporary storage failure propagates rather than acknowledging`() {
        assertFailsWith<IllegalStateException> { processPoint(point, now, cutoff, { null }, { error("database failure") }) }
    }

    @Test fun `devices sort online by name and offline by instant with deterministic ties`() {
        fun device(id: String, name: String, online: Boolean, timestamp: String) = Device(id, name, null, timestamp, online, timestamp)
        val devices = listOf(
            device("old", "X", false, "2026-11-24T12:00:00Z"),
            device("new-b", "X", false, "2026-11-24T12:00:00.100Z"),
            device("new-a", "X", false, "2026-11-24T12:00:00.100Z"),
            device("online-z", "Z", true, "2026-11-24T12:00:00Z"),
            device("online-a", "A", true, "2026-11-24T12:00:00Z")
        )
        assertEquals(listOf("online-a", "online-z", "new-a", "new-b", "old"), sortDevices(devices).map { it.deviceId })
    }
}
