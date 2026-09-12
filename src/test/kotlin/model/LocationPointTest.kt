package com.stambulo.tracker.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationPointTest {

    @Test
    fun `valid location point has no validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 47.7617,
            longitude = 27.9289,
            accuracy = 5.0f,
            timestamp = 1_700_000_000_000
        )

        assertNull(point.validate())
    }

    @Test
    fun `invalid latitude returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 120.0,
            longitude = 27.9289,
            accuracy = 5.0f,
            timestamp = 1_700_000_000_000
        )

        assertEquals(
            "latitude must be between -90 and 90",
            point.validate()
        )
    }

    @Test
    fun `latitude below minus 90 returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = -90.1,
            longitude = 27.9289,
            accuracy = 5.0f,
            timestamp = 1_700_000_000_000
        )

        assertEquals(
            "latitude must be between -90 and 90",
            point.validate()
        )
    }

    @Test
    fun `longitude below minus 180 returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 47.7617,
            longitude = -180.1,
            accuracy = 5.0f,
            timestamp = 1_700_000_000_000
        )

        assertEquals(
            "longitude must be between -180 and 180",
            point.validate()
        )
    }

    @Test
    fun `longitude above 180 returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 47.7617,
            longitude = 180.1,
            accuracy = 5.0f,
            timestamp = 1_700_000_000_000
        )

        assertEquals(
            "longitude must be between -180 and 180",
            point.validate()
        )
    }

    @Test
    fun `negative accuracy returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 47.7617,
            longitude = 27.9289,
            accuracy = -0.1f,
            timestamp = 1_700_000_000_000
        )

        assertEquals(
            "accuracy must be greater than or equal to 0",
            point.validate()
        )
    }

    @Test
    fun `zero timestamp returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 47.7617,
            longitude = 27.9289,
            accuracy = 5.0f,
            timestamp = 0
        )

        assertEquals(
            "timestamp must be greater than 0",
            point.validate()
        )
    }

    @Test
    fun `negative timestamp returns validation error`() {
        val point = LocationPoint(
            deviceId = "test-phone",
            latitude = 47.7617,
            longitude = 27.9289,
            accuracy = 5.0f,
            timestamp = -1
        )

        assertEquals(
            "timestamp must be greater than 0",
            point.validate()
        )
    }

    @Test
    fun `blank deviceId returns validation error`() {
        val point = LocationPoint(
            deviceId = "",
            latitude = 47.7617,
            longitude = 27.9289,
            accuracy = 5.0f,
            timestamp = 1_700_000_000_000
        )

        assertEquals(
            "deviceId must not be blank",
            point.validate()
        )
    }
}
