package com.stambulo.tracker.v2

import com.stambulo.tracker.configureRouting
import com.stambulo.tracker.config.*
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteReadChannel
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.*
import io.ktor.server.routing.routing
import java.time.Clock
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.test.*

@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_INTEGRATION_TESTS", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2ApiPostgresTest {
    private class Postgres : PostgreSQLContainer<Postgres>("postgres:17")
    private val pg = Postgres()
    private val json = Json { ignoreUnknownKeys = true }
    private val now get() = Instant.now().truncatedTo(ChronoUnit.SECONDS)

    @BeforeAll fun start() {
        pg.start()
        val schema = javaClass.getResource("/v2-schema.sql")!!.readText()
        sql { it.createStatement().use { s -> s.execute(schema) } }
    }
    @AfterAll fun stop() { pg.stop() }
    @BeforeEach fun reset() { sql { it.createStatement().use { s -> s.execute("TRUNCATE locations, devices CASCADE") } } }
    private fun <T> sql(block: (java.sql.Connection) -> T): T = DriverManager.getConnection(pg.jdbcUrl, pg.username, pg.password).use(block)
    private fun point(time: Instant = now, lat: Double = 47.0) = Point(UUID.randomUUID().toString(), lat, 28.8, 10f, time.toString())
    private fun server(clock: Clock = Clock.systemUTC(), retention: Boolean = false, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig("database.jdbcUrl" to pg.jdbcUrl, "database.driverClassName" to "org.postgresql.Driver", "database.username" to pg.username, "database.password" to pg.password, "database.maximumPoolSize" to "10") }
        application { configureDatabase(); configureSerialization(); configureStatusPages(); routing { v2Routes(clock) }; if (retention) configureV2Retention() }
        try { block() } finally { runCatching { dataSource.close() } }
    }
    private suspend fun HttpClient.sync(device: String = "phone", points: List<Point> = emptyList(), battery: Int? = 80, name: String = "Phone"): HttpResponse = post("/api/v2/sync") {
        contentType(ContentType.Application.Json); setBody(json.encodeToString(Sync(device, name, battery, points)))
    }
    private suspend fun HttpResponse.result() = json.decodeFromString<SyncResult>(bodyAsText())
    private suspend fun HttpClient.devices(): List<Device> = json.decodeFromString(get("/api/v2/trackers").bodyAsText())
    private suspend fun HttpClient.history(device: String, cursor: String? = null, limit: Int = 100): History {
        val response = get("/api/v2/trackers/$device/locations") { url { parameters.append("limit", limit.toString()); if (cursor != null) parameters.append("cursor", cursor) } }
        assertEquals(HttpStatusCode.OK, response.status)
        return json.decodeFromString(response.bodyAsText())
    }
    private fun count(table: String): Int = sql { c -> c.createStatement().use { s -> s.executeQuery("SELECT count(*) FROM $table").use { it.next(); it.getInt(1) } } }

    @Test fun `sync deduplicates batches rejects conflicts and handles partial errors`() = server {
        val one = point(); val two = point(); val invalid = point(lat = 100.0)
        val first = client.sync(points = listOf(one)); assertEquals(HttpStatusCode.OK, first.status); assertEquals(listOf(one.id), first.result().acknowledged)
        val batch = client.sync(points = listOf(one, two, invalid)).result()
        assertEquals(setOf(one.id, two.id), batch.acknowledged.toSet()); assertEquals("invalid_coordinates", batch.rejected[invalid.id]); assertEquals(2, count("locations"))
        assertEquals(listOf(one.id), client.sync(points = listOf(one, one)).result().acknowledged)
        assertEquals("id_conflict", client.sync(points = listOf(one.copy(latitude = 48.0))).result().rejected[one.id])
        val fresh = point(); val conflict = client.sync(points = listOf(fresh, fresh.copy(latitude = 48.0))).result()
        assertEquals("batch_id_conflict", conflict.rejected[fresh.id]); assertTrue(conflict.acknowledged.isEmpty()); assertEquals(2, count("locations"))
        // Discarding the first HTTP response models a lost response after commit.
        val lost = point(); client.sync(points = listOf(lost)); assertEquals(listOf(lost.id), client.sync(points = listOf(lost)).result().acknowledged)
        assertEquals(3, count("locations"))
    }

    @Test fun `empty sync updates metadata and parallel requests preserve latest contact`() = server {
        assertEquals(HttpStatusCode.OK, client.sync("empty", battery = 21).status)
        assertTrue(client.devices().isEmpty()); assertEquals(1, count("devices"))
        val before = sql { c -> c.createStatement().use { s -> s.executeQuery("SELECT last_seen_at FROM devices WHERE device_id='empty'").use { it.next(); it.getTimestamp(1).toInstant() } } }
        coroutineScope { (1..12).map { async { assertEquals(HttpStatusCode.OK, client.sync("empty", battery = 42).status) } }.awaitAll() }
        sql { c -> c.createStatement().use { s -> s.executeQuery("SELECT last_seen_at,battery_level FROM devices WHERE device_id='empty'").use { r -> r.next(); assertFalse(r.getTimestamp(1).toInstant().isBefore(before)); assertEquals(42, r.getInt(2)) } } }
        assertTrue(client.devices().isEmpty())
    }

    @Test fun `database error rolls back device and every point`() = server {
        sql { it.createStatement().use { s -> s.execute("ALTER TABLE locations ADD CONSTRAINT test_reject CHECK (latitude <> 12.5)") } }
        try {
            val response = client.sync("rollback", listOf(point(), point(lat = 12.5)))
            assertEquals(HttpStatusCode.InternalServerError, response.status)
            assertEquals(0, count("locations")); assertEquals(0, count("devices"))
        } finally { sql { it.createStatement().use { s -> s.execute("ALTER TABLE locations DROP CONSTRAINT test_reject") } } }
    }

    @Test fun `history pagination remains ordered and stable for equal times and new inserts`() = server {
        val t = now.minusSeconds(600); val points = listOf(point(t), point(t), point(t.minusSeconds(1)), point(t.minusSeconds(2)))
        client.sync(points = points)
        val first = client.history("phone", limit = 2)
        assertEquals(2, first.locations.size); assertNotNull(first.nextCursor)
        assertEquals(points.take(2).map { it.id }.sortedDescending(), first.locations.map { it.id })
        client.sync(points = listOf(point(now)))
        val second = client.history("phone", first.nextCursor, 2)
        assertEquals(points.drop(2).map { it.id }, second.locations.map { it.id }); assertNull(second.nextCursor)
        assertEquals(4, (first.locations + second.locations).map { it.id }.distinct().size)
    }

    @Test fun `rename persists sync delete cascades and sync registers default name`() = server {
        val p = point(); client.sync(points = listOf(p))
        assertEquals(HttpStatusCode.OK, client.patch("/api/v2/trackers/phone") { contentType(ContentType.Application.Json); setBody(json.encodeToString(Rename("Home"))) }.status)
        client.sync(name = "New phone", battery = 50)
        assertEquals("Home", client.devices().single().name); assertEquals(50, client.devices().single().batteryLevel)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v2/trackers/phone").status); assertEquals(0, count("locations")); assertEquals(0, count("devices"))
        client.sync(points = listOf(point()), name = "New phone")
        assertEquals("New phone", client.devices().single().name)
    }

    @Test fun `online threshold and device ordering use latest measurement`() = server {
        for (id in listOf("on-z", "on-a", "off-new", "off-old")) client.sync(id, listOf(point()), name = id)
        sql { c -> c.createStatement().use { s ->
            s.execute("UPDATE devices SET last_seen_at=now() - interval '24 minutes 59 seconds' WHERE device_id LIKE 'on-%'")
            s.execute("UPDATE devices SET last_seen_at=now() - interval '25 minutes 1 second' WHERE device_id LIKE 'off-%'")
            s.execute("UPDATE locations SET measured_at=now() - interval '1 day' WHERE device_id='off-old'")
        } }
        val result = client.devices(); assertEquals(listOf("on-a", "on-z", "off-new", "off-old"), result.map { it.deviceId }); assertEquals(listOf(true,true,false,false),result.map { it.online })
    }

    @Test fun `schema contains indexes and cascading foreign key`() {
        val indexes = sql { c -> c.createStatement().use { s -> s.executeQuery("SELECT indexname FROM pg_indexes WHERE tablename='locations'").use { r -> buildSet { while(r.next()) add(r.getString(1)) } } } }
        assertTrue(indexes.containsAll(setOf("locations_pkey", "locations_history", "locations_retention")))
        val action = sql { c -> c.createStatement().use { s -> s.executeQuery("SELECT confdeltype FROM pg_constraint WHERE conrelid='locations'::regclass AND contype='f'").use { r -> assertTrue(r.next()); r.getString(1) } } }
        assertEquals("c", action)
    }
    @Test fun `exact online threshold is inclusive`() {
        val fixed = Instant.parse("2026-11-24T12:00:00Z")
        server(Clock.fixed(fixed, ZoneOffset.UTC)) {
            client.sync("at", listOf(point(fixed)), name = "at")
            client.sync("before", listOf(point(fixed)), name = "before")
            sql { c -> c.createStatement().use { s ->
                s.execute("UPDATE devices SET last_seen_at='2026-11-24T11:35:00Z' WHERE device_id='at'")
                s.execute("UPDATE devices SET last_seen_at='2026-11-24T11:34:59.999999Z' WHERE device_id='before'")
            } }
            val devices = client.devices().associateBy { it.deviceId }
            assertTrue(devices.getValue("at").online); assertFalse(devices.getValue("before").online)
        }
    }

    @Test fun `retention respects calendar boundary preserves names and handles expired retries`() {
        val fixed = Instant.parse("2026-08-31T12:00:00Z")
        val cutoff = Instant.parse("2026-02-28T12:00:00Z")
        server(Clock.fixed(fixed, ZoneOffset.UTC)) {
            val boundary = point(cutoff); val fresh = point(cutoff.plusSeconds(1)); val old = point(cutoff.minusSeconds(1))
            val result = client.sync(points = listOf(boundary, fresh, old)).result()
            assertEquals(setOf(boundary.id, fresh.id), result.acknowledged.toSet()); assertEquals("expired",result.rejected[old.id])
            client.patch("/api/v2/trackers/phone") { contentType(ContentType.Application.Json); setBody(json.encodeToString(Rename("Saved name"))) }
            // Seed an old point as though it was accepted before the cutoff crossed it.
            sql { c -> c.prepareStatement("INSERT INTO locations(id,device_id,latitude,longitude,accuracy,measured_at) VALUES (?,'phone',?,?,?,?)").use { s ->
                s.setObject(1, UUID.fromString(old.id)); s.setDouble(2,old.latitude); s.setDouble(3,old.longitude); s.setFloat(4,old.accuracy!!); s.setTimestamp(5,java.sql.Timestamp.from(Instant.parse(old.measuredAt))); s.executeUpdate()
            } }
            assertEquals(listOf(old.id),client.sync(points = listOf(old)).result().acknowledged)
            assertEquals(1, cleanupV2Locations(fixed)); assertEquals(2, count("locations"))
            assertEquals("expired",client.sync(points = listOf(old)).result().rejected[old.id])
            assertEquals(2, cleanupV2Locations(fixed.plus(2, ChronoUnit.DAYS))); assertTrue(client.devices().isEmpty())
            val name = sql { c -> c.createStatement().use { s -> s.executeQuery("SELECT custom_name FROM devices WHERE device_id='phone'").use { r -> assertTrue(r.next()); r.getString(1) } } }
            assertEquals("Saved name",name)
        }
    }
    @Test fun `retention scheduler runs on startup`() {
        val old = now.atZone(ZoneOffset.UTC).minusMonths(7).toInstant()
        sql { c -> c.createStatement().use { s ->
            s.execute("INSERT INTO devices(device_id,default_name,custom_name,last_seen_at) VALUES ('scheduled','Phone','Saved',now())")
            s.execute("INSERT INTO locations(id,device_id,latitude,longitude,measured_at) VALUES ('${UUID.randomUUID()}','scheduled',47,28,'$old')")
        } }
        server(retention = true) {
            client.get("/health")
            withTimeout(5000) { while (count("locations") != 0) delay(25) }
            assertEquals(1, count("devices"))
        }
    }
    @Test fun `health checks required schema`() = server {
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
        sql { c -> c.createStatement().use { it.execute("ALTER TABLE locations RENAME COLUMN received_at TO missing_received_at") } }
        try { assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/health").status) }
        finally { sql { c -> c.createStatement().use { it.execute("ALTER TABLE locations RENAME COLUMN missing_received_at TO received_at") } } }
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
        sql { c -> c.createStatement().use { it.execute("DROP INDEX locations_retention") } }
        try { assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/health").status) }
        finally { sql { c -> c.createStatement().use { it.execute("CREATE INDEX locations_retention ON locations (measured_at)") } } }
    }

    @Test fun `oversized bodies receive 413 even without content length`() = server {
        val bytes = ByteArray(1_048_577) { 'x'.code.toByte() }
        val known = client.post("/api/v2/sync") { contentType(ContentType.Application.Json); setBody(bytes) }
        assertEquals(HttpStatusCode.PayloadTooLarge, known.status)
        val streamed = client.post("/api/v2/sync") {
            setBody(object : OutgoingContent.ReadChannelContent() {
                override val contentType = ContentType.Application.Json
                override fun readFrom() = ByteReadChannel(bytes)
            })
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, streamed.status)
        assertEquals(0, count("devices")); assertEquals(0, count("locations"))
        assertEquals(HttpStatusCode.OK, client.sync().status)
    }
}






