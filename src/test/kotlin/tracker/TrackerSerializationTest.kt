package com.stambulo.tracker.tracker

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackerSerializationTest {

    @Test
    fun `lastLocationAt is serialized when a tracker has a location`() {
        val tracker = Tracker(
            deviceId = "device-1",
            name = "Tracker",
            lastLocationAt = 1_700_000_000_000,
        )

        val json = Json.encodeToString(Tracker.serializer(), tracker)

        assertTrue(json.contains("\"lastLocationAt\":1700000000000"))
    }

    @Test
    fun `lastLocationAt is null when a tracker has no locations`() {
        val tracker = Tracker(deviceId = "device-1", name = "Tracker")

        val decoded = Json.decodeFromString(Tracker.serializer(), Json.encodeToString(Tracker.serializer(), tracker))

        assertEquals(null, decoded.lastLocationAt)
    }
}
