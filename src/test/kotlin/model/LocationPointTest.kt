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
