package com.stambulo.tracker.config

import com.stambulo.tracker.repository.RetentionRepository
import com.stambulo.tracker.service.RetentionService
import com.stambulo.tracker.service.RetentionSettings
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.config.propertyOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.Clock

private val logger = LoggerFactory.getLogger("RetentionScheduler")

fun Application.configureRetentionScheduler() {
    val config = this.environment.config
    val enabled = config.boolean("retention.enabled", false)
    if (!enabled) {
        logger.info("Retention scheduler is disabled")
        return
    }

    val settings = RetentionSettings(
        dryRun = config.boolean("retention.dryRun", true),
        batchSize = config.positiveInt("retention.batchSize", 1_000),
        maxBatchesPerRun = config.positiveInt("retention.maxBatchesPerRun", 100),
    )
    val intervalMillis = config.positiveLong("retention.intervalMillis", 24 * 60 * 60 * 1_000L)
    val runOnStartup = config.boolean("retention.runOnStartup", false)
    val service = RetentionService(RetentionRepository(dataSource), Clock.systemUTC())

    val job: Job = launch {
        if (!runOnStartup) delay(intervalMillis)
        while (isActive) {
            runCatching { service.run(settings) }
                .onFailure { logger.error("Retention run failed", it) }
            delay(intervalMillis)
        }
    }

    this.environment.monitor.subscribe(ApplicationStopped) { job.cancel() }
}

private fun io.ktor.server.config.ApplicationConfig.boolean(path: String, default: Boolean): Boolean =
    propertyOrNull(path)?.getString()?.toBooleanStrictOrNull() ?: default

private fun io.ktor.server.config.ApplicationConfig.positiveInt(path: String, default: Int): Int =
    propertyOrNull(path)?.getString()?.toIntOrNull()?.takeIf { it > 0 } ?: default

private fun io.ktor.server.config.ApplicationConfig.positiveLong(path: String, default: Long): Long =
    propertyOrNull(path)?.getString()?.toLongOrNull()?.takeIf { it > 0 } ?: default
