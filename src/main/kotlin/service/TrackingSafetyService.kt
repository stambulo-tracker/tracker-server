package com.stambulo.tracker.service

import com.stambulo.tracker.repository.CommandRepository
import com.stambulo.tracker.repository.TrackerRepository
import com.stambulo.tracker.tracker.TrackerCommandType
import org.slf4j.LoggerFactory

class TrackingSafetyService(
    private val trackerRepository: TrackerRepository,
    private val commandRepository: CommandRepository
) {

    private val logger =
        LoggerFactory.getLogger(TrackingSafetyService::class.java)

    fun stopStaleTrackers(): Int {
        val staleTrackers = trackerRepository.findStaleActiveTrackers(
            olderThanMillis = 60 * 60 * 1000
        )

        var createdCount = 0

        staleTrackers.forEach { tracker ->
            if (!commandRepository.hasActiveStop(tracker.deviceId)) {
                commandRepository.create(
                    deviceId = tracker.deviceId,
                    type = TrackerCommandType.STOP
                )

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
