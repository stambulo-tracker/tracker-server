
package com.stambulo.tracker.config

import com.stambulo.tracker.table.LocationPoints
import com.stambulo.tracker.table.TrackerCommands
import com.stambulo.tracker.table.Trackers
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.server.application.*
import org.flywaydb.core.Flyway
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

lateinit var dataSource: HikariDataSource
    private set

fun Application.configureDatabase() {
    val config = environment.config

    val hikariConfig = HikariConfig().apply {
        jdbcUrl = config.property("database.jdbcUrl").getString()
        driverClassName = config.property("database.driverClassName").getString()
        username = config.property("database.username").getString()
        password = config.property("database.password").getString()
        maximumPoolSize = config.property("database.maximumPoolSize").getString().toInt()
    }

    dataSource = HikariDataSource(hikariConfig)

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

fun isDatabaseHealthy(): Boolean {
    return try {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT 1").use { result ->
                    result.next() && result.getInt(1) == 1
                }
            }
        }
    } catch (_: Exception) {
        false
    }
}
