package com.stambulo.tracker.service

import com.stambulo.tracker.repository.RetentionCounts
import com.stambulo.tracker.repository.RetentionRepository
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.ZoneOffset
import kotlin.system.measureTimeMillis

data class RetentionSettings(
    val dryRun: Boolean,
    val batchSize: Int,
    val maxBatchesPerRun: Int,
)

class RetentionService(
    private val repository: RetentionRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val logger = LoggerFactory.getLogger(RetentionService::class.java)

    fun run(settings: RetentionSettings): RetentionCounts {
        val cutoffMillis = retentionCutoffMillis(clock)
        var counts = RetentionCounts()
        val durationMillis = measureTimeMillis {
            logger.info("Retention started: cutoff={} dryRun={}", cutoffMillis, settings.dryRun)
            counts = if (settings.dryRun) {
                repository.countCandidates(cutoffMillis)
            } else {
                deleteInBatches(cutoffMillis, settings)
            }
        }
        logger.info(
            "Retention finished: cutoff={} dryRun={} locationPoints={} commands={} trackers={} durationMs={}",
            cutoffMillis,
            settings.dryRun,
            counts.locationPoints,
            counts.commands,
            counts.trackers,
            durationMillis,
        )
        return counts
    }

    private fun deleteInBatches(cutoffMillis: Long, settings: RetentionSettings): RetentionCounts {
        var totals = RetentionCounts()
        repeat(settings.maxBatchesPerRun) {
            val locations = repository.deleteLocationPointsBatch(cutoffMillis, settings.batchSize)
            val commands = repository.deleteCompletedCommandsBatch(cutoffMillis, settings.batchSize)
            val trackers = repository.deleteTrackersBatch(cutoffMillis, settings.batchSize)
            val batch = RetentionCounts(
                locationPoints = locations.toLong() + trackers.locationPoints,
                commands = commands.toLong() + trackers.commands,
                trackers = trackers.trackers,
            )
            totals = totals + batch
            if (locations < settings.batchSize && commands < settings.batchSize && trackers.trackers < settings.batchSize) {
                return totals
            }
        }
        logger.warn("Retention stopped after configured maxBatchesPerRun={}", settings.maxBatchesPerRun)
        return totals
    }
}

fun retentionCutoffMillis(clock: Clock): Long =
    clock.instant().atZone(ZoneOffset.UTC).minusMonths(6).toInstant().toEpochMilli()
