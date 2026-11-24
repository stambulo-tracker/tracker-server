package com.stambulo.tracker.v2

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.sql.Timestamp
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_INTEGRATION_TESTS", matches = "true")
class V2LastSeenPostgresTest {
    private class Postgres : PostgreSQLContainer<Postgres>("postgres:17")

    @Test fun `last seen remains latest regardless of arrival order`() {
        Postgres().use { pg ->
            pg.start()
            DriverManager.getConnection(pg.jdbcUrl, pg.username, pg.password).use { c ->
                c.createStatement().use { it.execute("CREATE TABLE devices (device_id text PRIMARY KEY, default_name text NOT NULL, last_seen_at timestamptz NOT NULL, battery_level integer)") }
                fun update(timestamp: String) {
                    c.prepareStatement(UPSERT_DEVICE_SQL).use { s ->
                        s.setString(1, "phone"); s.setString(2, "Phone"); s.setTimestamp(3, Timestamp.from(Instant.parse(timestamp))); s.setObject(4, null); s.executeUpdate()
                    }
                }
                val older = "2026-11-24T11:00:00Z"
                val newer = "2026-11-24T12:00:00Z"
                for (order in listOf(listOf(older, newer), listOf(newer, older))) {
                    c.createStatement().use { it.execute("DELETE FROM devices") }
                    order.forEach(::update)
                    c.createStatement().use { s -> s.executeQuery("SELECT last_seen_at FROM devices").use { r -> r.next(); assertEquals(Instant.parse(newer), r.getTimestamp(1).toInstant()) } }
                }
            }
        }
    }
}

