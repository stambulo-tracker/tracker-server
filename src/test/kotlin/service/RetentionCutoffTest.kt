package com.stambulo.tracker.service

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class RetentionCutoffTest {

    @Test
    fun `cutoff uses six calendar months across year boundary in UTC`() {
        val clock = Clock.fixed(Instant.parse("2027-01-31T10:15:00Z"), ZoneOffset.UTC)

        assertEquals(
            Instant.parse("2026-07-31T10:15:00Z").toEpochMilli(),
            retentionCutoffMillis(clock),
        )
    }

    @Test
    fun `cutoff clamps a longer day to the target month length`() {
        val clock = Clock.fixed(Instant.parse("2026-08-31T00:00:00Z"), ZoneOffset.UTC)

        assertEquals(
            Instant.parse("2026-02-28T00:00:00Z").toEpochMilli(),
            retentionCutoffMillis(clock),
        )
    }
}
