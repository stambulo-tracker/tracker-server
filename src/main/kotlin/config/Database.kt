package com.stambulo.tracker.config

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.server.application.*

lateinit var dataSource: HikariDataSource
    private set

fun Application.configureDatabase() {
    val config = environment.config
    dataSource = HikariDataSource(HikariConfig().apply {
        jdbcUrl = config.property("database.jdbcUrl").getString()
        driverClassName = config.property("database.driverClassName").getString()
        username = config.property("database.username").getString()
        password = config.property("database.password").getString()
        maximumPoolSize = config.property("database.maximumPoolSize").getString().toInt()
    })
    monitor.subscribe(ApplicationStopped) { dataSource.close() }
}

fun isDatabaseHealthy(): Boolean = try {
    dataSource.connection.use { c ->
        c.createStatement().use { s ->
            s.executeQuery("SELECT device_id, default_name, custom_name, last_seen_at, battery_level FROM devices LIMIT 0").close()
            s.executeQuery("SELECT id, device_id, latitude, longitude, accuracy, measured_at, received_at FROM locations LIMIT 0").close()
            s.executeQuery("""SELECT
                to_regclass('locations_history') IS NOT NULL AND
                to_regclass('locations_retention') IS NOT NULL AND
                EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='devices'::regclass AND contype='p' AND pg_get_constraintdef(oid) = 'PRIMARY KEY (device_id)') AND
                EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='locations'::regclass AND contype='p' AND pg_get_constraintdef(oid) = 'PRIMARY KEY (id)') AND
                EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='locations'::regclass AND confrelid='devices'::regclass AND contype='f' AND confdeltype='c' AND pg_get_constraintdef(oid) LIKE 'FOREIGN KEY (device_id) REFERENCES %')""").use { r ->
                check(r.next() && r.getBoolean(1))
            }
        }
    }
    true
} catch (_: Exception) { false }

