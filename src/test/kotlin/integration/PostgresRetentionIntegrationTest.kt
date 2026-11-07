package com.stambulo.tracker.integration

import com.stambulo.tracker.repository.CommandRepository
import com.stambulo.tracker.repository.CommandTrackerNotFoundException
import com.stambulo.tracker.repository.deviceLockKey
import com.stambulo.tracker.repository.LocationRepository
import com.stambulo.tracker.repository.RetentionRepository
import com.stambulo.tracker.repository.TrackerRepository
import com.stambulo.tracker.service.RetentionService
import com.stambulo.tracker.service.RetentionSettings
import com.stambulo.tracker.table.LocationPoints
import com.stambulo.tracker.table.TrackerCommands
import com.stambulo.tracker.table.Trackers
import com.stambulo.tracker.tracker.TrackerCommandType
import com.stambulo.tracker.tracker.TrackerHeartbeat
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.lang.reflect.Proxy
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_INTEGRATION_TESTS", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresRetentionIntegrationTest {
    private val postgres = KPostgresContainer()
    private lateinit var dataSource: HikariDataSource
    private val now = Instant.parse("2027-08-31T12:00:00Z")
    private val cutoff = now.atZone(ZoneOffset.UTC).minusMonths(6).toInstant().toEpochMilli()

    @BeforeAll
    fun startDatabase() {
        postgres.start()

        dataSource = HikariDataSource(HikariConfig().apply {
            jdbcUrl = postgres.jdbcUrl
            username = postgres.username
            password = postgres.password
            driverClassName = postgres.driverClassName
            maximumPoolSize = 8
        })

        Database.connect(dataSource)

        transaction {
            SchemaUtils.create(LocationPoints, Trackers, TrackerCommands)
        }

        val flywayConfig = Flyway.configure()
            .dataSource(dataSource)
            .baselineOnMigrate(true)
            .baselineVersion("0")

        flywayConfig
            .getPluginRegister()
            .getPlugin(PostgreSQLConfigurationExtension::class.java)
            .setTransactionalLock(false)

        flywayConfig.load().migrate()
    }

    @AfterAll
    fun stopDatabase() {
        if (::dataSource.isInitialized) dataSource.close()
        postgres.stop()
    }

    @BeforeEach
    fun resetDatabase() {
        dataSource.connection.use { connection ->
            connection.createStatement().use { it.execute("TRUNCATE location_points, tracker_commands, trackers RESTART IDENTITY") }
        }
    }

    @Test
    fun `trackers list returns null one and latest location timestamps without N plus one`() {
        insertTracker("none", cutoff)
        insertTracker("one", cutoff)
        insertTracker("many", cutoff)
        insertPoint("one", 100)
        insertPoint("many", 100)
        insertPoint("many", 200)

        val countingDataSource = CountingDataSource(dataSource)
        Database.connect(countingDataSource)
        val trackers = TrackerRepository().findAll().associateBy { it.deviceId }

        assertNull(trackers.getValue("none").lastLocationAt)
        assertEquals(100, trackers.getValue("one").lastLocationAt)
        assertEquals(200, trackers.getValue("many").lastLocationAt)
        assertEquals(3, trackers.size)
        assertEquals(1, countingDataSource.trackerListQueries.get())
    }

    @Test
    fun `retention removes only eligible history and keeps dry run unchanged`() {
        insertTracker("active", now.toEpochMilli())
        insertPoint("active", cutoff - 1)
        insertPoint("active", cutoff)
        insertCommand("active", "EXECUTED", cutoff - 1)
        insertCommand("active", "SUPERSEDED", null)
        insertCommand("active", "PENDING", null)
        val repository = RetentionRepository(dataSource)
        val service = RetentionService(repository, Clock.fixed(now, ZoneOffset.UTC))

        service.run(RetentionSettings(dryRun = true, batchSize = 10, maxBatchesPerRun = 10))
        assertEquals(2, count("location_points"))
        assertEquals(3, count("tracker_commands"))

        service.run(RetentionSettings(dryRun = false, batchSize = 10, maxBatchesPerRun = 10))
        assertEquals(1, count("location_points"))
        assertEquals(2, count("tracker_commands"))
        assertTrue(commandExists("SUPERSEDED"))
        assertTrue(commandExists("PENDING"))
    }

    @Test
    fun `retention deletes stale tracker with all dependencies and heartbeat recreates it`() {
        insertTracker("stale", cutoff - 1)
        insertPoint("stale", now.toEpochMilli())
        insertCommand("stale", "PENDING", null)
        val repository = RetentionRepository(dataSource)

        repository.deleteTrackersBatch(cutoff, 10)
        assertEquals(0, count("trackers"))
        assertEquals(0, count("location_points"))
        assertEquals(0, count("tracker_commands"))

        TrackerRepository().heartbeat(TrackerHeartbeat("stale", "Recreated"))
        assertEquals(1, count("trackers"))
    }

    @Test
    fun `concurrent heartbeat survives retention and concurrent location leaves no orphan`() {
        insertTracker("race", cutoff - 1)
        val repository = RetentionRepository(dataSource)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val retention = executor.submit(Callable { repository.deleteTrackersBatch(cutoff, 10) })
            val heartbeat = executor.submit(Callable { TrackerRepository().heartbeat(TrackerHeartbeat("race", "Race")) })
            retention.get()
            heartbeat.get()
            assertEquals(1, count("trackers"))

            val remove = executor.submit(Callable { repository.deleteTrackersBatch(now.toEpochMilli() + 1, 10) })
            val location = executor.submit(Callable { LocationRepository().save(com.stambulo.tracker.model.LocationPoint("race", 1.0, 1.0, timestamp = now.toEpochMilli())) })
            remove.get()
            location.get()
            assertFalse(orphanLocationsExist())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `flyway migration creates the expected concurrent index`() {
        val exists = dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT 1 FROM pg_indexes WHERE indexname = ?").use { statement ->
                statement.setString(1, "idx_location_points_device_timestamp_desc")
                statement.executeQuery().use { it.next() }
            }
        }
        assertTrue(exists)
    }

    @Test
    fun `create rechecks tracker after concurrent deletion`() {
        insertTracker("race", cutoff - 1)
        val commands = CommandRepository()

        val rejected = runBehindDeviceLock(
            operation = {
                assertFailsWith<CommandTrackerNotFoundException> {
                    commands.create("race", TrackerCommandType.PRECISE)
                }
            },
            beforeUnlock = { executeUpdate("DELETE FROM trackers WHERE device_id = 'race'") },
        )

        assertNotNull(rejected)
        assertEquals(0, count("tracker_commands"))
    }

    @Test
    fun `poll selects replacement after concurrent supersession`() {
        insertTracker("race", cutoff)
        val commands = CommandRepository()
        val previous = commands.create("race", TrackerCommandType.PRECISE)

        val delivered = runBehindDeviceLock(
            operation = { commands.getPendingForDevice("race") },
            beforeUnlock = {
                executeUpdate("UPDATE tracker_commands SET status = 'SUPERSEDED' WHERE id = $previous")
                executeUpdate(
                    "INSERT INTO tracker_commands(device_id, type, status, created_at) " +
                        "VALUES ('race', 'STOP', 'PENDING', 0)"
                )
            },
        )

        assertEquals(TrackerCommandType.STOP, delivered?.type)
        assertTrue(commandExists("SUPERSEDED"))
        assertTrue(commandExists("DELIVERED"))
    }

    @Test
    fun `ack ignores command superseded while waiting for device lock`() {
        insertTracker("race", cutoff)
        val commands = CommandRepository()
        val id = commands.create("race", TrackerCommandType.PRECISE)
        assertEquals(id, commands.getPendingForDevice("race")?.id)

        val acknowledged = runBehindDeviceLock(
            operation = { commands.acknowledge(id, success = true) },
            beforeUnlock = {
                executeUpdate("UPDATE tracker_commands SET status = 'SUPERSEDED' WHERE id = $id")
            },
        )

        assertFalse(acknowledged)
        assertTrue(commandExists("SUPERSEDED"))
        assertEquals("IDLE", TrackerRepository().findAll().single().trackingMode.name)
    }

    @Test
    fun `ack accepts command delivered while waiting for device lock`() {
        insertTracker("race", cutoff)
        val commands = CommandRepository()
        val id = commands.create("race", TrackerCommandType.PRECISE)

        val acknowledged = runBehindDeviceLock(
            operation = { commands.acknowledge(id, success = true) },
            beforeUnlock = {
                executeUpdate("UPDATE tracker_commands SET status = 'DELIVERED' WHERE id = $id")
            },
        )

        assertTrue(acknowledged)
        assertTrue(commandExists("EXECUTED"))
        assertEquals("PRECISE", TrackerRepository().findAll().single().trackingMode.name)
    }

    @Test
    fun `safety stop leaves a concurrently queued stop active`() {
        insertTracker("race", cutoff)
        dataSource.connection.use {
            it.executeUpdate("UPDATE trackers SET tracking_mode = 'PRECISE' WHERE device_id = 'race'")
        }
        val commands = CommandRepository()

        val created = runBehindDeviceLock(
            operation = { commands.createSafetyStopIfStale("race", 60 * 60 * 1000L) },
            beforeUnlock = {
                executeUpdate(
                    "INSERT INTO tracker_commands(device_id, type, status, created_at) " +
                        "VALUES ('race', 'STOP', 'PENDING', 0)"
                )
            },
        )

        assertFalse(created)
        assertEquals(1, count("tracker_commands"))
        val stop = assertNotNull(commands.getPendingForDevice("race"))
        assertEquals(TrackerCommandType.STOP, stop.type)
        assertTrue(commands.acknowledge(assertNotNull(stop.id), success = true))
        assertEquals("IDLE", TrackerRepository().findAll().single().trackingMode.name)
    }

    private fun <T> runBehindDeviceLock(
        operation: () -> T,
        beforeUnlock: Connection.() -> Unit,
    ): T {
        val executor = Executors.newSingleThreadExecutor()
        try {
            dataSource.connection.use { blocker ->
                blocker.autoCommit = false
                try {
                    blocker.prepareStatement("SELECT pg_advisory_xact_lock(?)").use {
                        it.setLong(1, deviceLockKey("race"))
                        it.execute()
                    }
                    val blockerPid = blocker.unwrap(org.postgresql.PGConnection::class.java).backendPID
                    val result = executor.submit(Callable { operation() })
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    dataSource.connection.use { observer ->
                        observer.createStatement().use { statement ->
                            while (true) {
                                check(!result.isDone) { "Operation finished without waiting for the device lock" }
                                val waiting = statement.executeQuery(
                                    "SELECT EXISTS (SELECT 1 FROM pg_stat_activity " +
                                        "WHERE wait_event = 'advisory' AND " +
                                        "$blockerPid " +
                                        "= ANY(pg_blocking_pids(pid)))"
                                ).use { it.next(); it.getBoolean(1) }
                                if (waiting) break
                                check(System.nanoTime() < deadline) { "Operation did not wait for the device lock" }
                                Thread.sleep(10)
                            }
                        }
                    }
                    blocker.beforeUnlock()
                    blocker.commit()
                    return result.get(10, TimeUnit.SECONDS)
                } finally {
                    blocker.rollback()
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun Connection.executeUpdate(sql: String) {
        createStatement().use { it.executeUpdate(sql) }
    }

    private fun insertTracker(deviceId: String, lastSeenAt: Long) {
        dataSource.connection.use { connection ->
            connection.prepareStatement("INSERT INTO trackers(device_id, name, tracking_mode, connection_status, last_seen_at) VALUES (?, ?, 'IDLE', 'OFFLINE', ?)").use {
                it.setString(1, deviceId); it.setString(2, deviceId); it.setLong(3, lastSeenAt); it.executeUpdate()
            }
        }
    }

    private fun insertPoint(deviceId: String, timestamp: Long) {
        dataSource.connection.use { connection ->
            connection.prepareStatement("INSERT INTO location_points(device_id, latitude, longitude, timestamp) VALUES (?, 1, 1, ?)").use {
                it.setString(1, deviceId); it.setLong(2, timestamp); it.executeUpdate()
            }
        }
    }

    private fun insertCommand(deviceId: String, status: String, completedAt: Long?) {
        dataSource.connection.use { connection ->
            connection.prepareStatement("INSERT INTO tracker_commands(device_id, type, status, created_at, completed_at) VALUES (?, 'STOP', ?, ?, ?)").use {
                it.setString(1, deviceId); it.setString(2, status); it.setLong(3, now.toEpochMilli())
                if (completedAt == null) it.setNull(4, java.sql.Types.BIGINT) else it.setLong(4, completedAt)
                it.executeUpdate()
            }
        }
    }

    private fun count(table: String): Int = dataSource.connection.use { connection ->
        connection.createStatement().use { statement -> statement.executeQuery("SELECT COUNT(*) FROM $table").use { it.next(); it.getInt(1) } }
    }

    private fun commandExists(status: String): Boolean = dataSource.connection.use { connection ->
        connection.prepareStatement("SELECT 1 FROM tracker_commands WHERE status = ?").use { statement ->
            statement.setString(1, status); statement.executeQuery().use { it.next() }
        }
    }

    private fun orphanLocationsExist(): Boolean = dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT 1 FROM location_points l LEFT JOIN trackers t ON t.device_id = l.device_id WHERE t.device_id IS NULL").use { it.next() }
        }
    }
}

private class KPostgresContainer : PostgreSQLContainer<KPostgresContainer>("postgres:17")

private class CountingDataSource(
    private val delegate: DataSource,
) : DataSource by delegate {
    val trackerListQueries = AtomicInteger()

    override fun getConnection() = count(delegate.connection)

    override fun getConnection(username: String?, password: String?) = count(delegate.getConnection(username, password))

    private fun count(connection: java.sql.Connection): java.sql.Connection =
        Proxy.newProxyInstance(
            java.sql.Connection::class.java.classLoader,
            arrayOf(java.sql.Connection::class.java),
        ) { _, method, args ->
            if (method.name == "prepareStatement" && args?.firstOrNull() is String) {
                val sql = args.first() as String
                if (sql.contains("FROM trackers t")) trackerListQueries.incrementAndGet()
            }
            method.invoke(connection, *(args ?: emptyArray()))
        } as java.sql.Connection
}
