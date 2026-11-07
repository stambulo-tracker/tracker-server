package com.stambulo.tracker.service

import com.stambulo.tracker.repository.CommandRepository
import com.stambulo.tracker.repository.TrackerRepository
import org.slf4j.LoggerFactory

class TrackingSafetyService(
    private val trackerRepository: TrackerRepository,
    private val commandRepository: CommandRepository
) {

    private val logger =
        LoggerFactory.getLogger(TrackingSafetyService::class.java)

    fun stopStaleTrackers(): Int {
        val olderThanMillis = 60 * 60 * 1000L
        val staleTrackers = trackerRepository.findStaleActiveTrackers(olderThanMillis)

        var createdCount = 0

        staleTrackers.forEach { tracker ->
            if (commandRepository.createSafetyStopIfStale(tracker.deviceId, olderThanMillis)) {

                logger.warn(
                    "Safety STOP created: deviceId={} reason=not_observed",
                    tracker.deviceId
                )

                createdCount++
            }
        }

        return createdCount
    }
}
