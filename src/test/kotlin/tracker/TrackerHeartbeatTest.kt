package com.stambulo.tracker.tracker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrackerHeartbeatTest {

    @Test
    fun `valid heartbeat has no validation error`() {
        val heartbeat = TrackerHeartbeat(
            deviceId = "test-phone",
            name = "Test phone",
            batteryLevel = 75,
            appVersion = "1.2.3"
        )

        assertNull(heartbeat.validate())
    }

    @Test
    fun `blank deviceId returns validation error`() {
        val heartbeat = TrackerHeartbeat(
            deviceId = "   ",
            name = "Test phone"
        )

        assertEquals("deviceId must not be blank", heartbeat.validate())
    }

    @Test
    fun `blank name returns validation error`() {
        val heartbeat = TrackerHeartbeat(
            deviceId = "test-phone",
            name = ""
        )

        assertEquals("name must not be blank", heartbeat.validate())
    }

    @Test
    fun `battery level below zero returns validation error`() {
        val heartbeat = TrackerHeartbeat(
            deviceId = "test-phone",
            name = "Test phone",
            batteryLevel = -1
        )

        assertEquals("batteryLevel must be between 0 and 100", heartbeat.validate())
    }

    @Test
    fun `battery level above 100 returns validation error`() {
        val heartbeat = TrackerHeartbeat(
            deviceId = "test-phone",
            name = "Test phone",
            batteryLevel = 101
        )

        assertEquals("batteryLevel must be between 0 and 100", heartbeat.validate())
    }

    @Test
    fun `blank app version returns validation error`() {
        val heartbeat = TrackerHeartbeat(
            deviceId = "test-phone",
            name = "Test phone",
            appVersion = ""
        )

        assertEquals("appVersion must not be blank", heartbeat.validate())
    }
}
