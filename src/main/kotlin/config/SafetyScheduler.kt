package com.stambulo.tracker.config

import com.stambulo.tracker.repository.CommandRepository
import com.stambulo.tracker.repository.TrackerRepository
import com.stambulo.tracker.service.TrackingSafetyService
import io.ktor.server.application.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes

fun Application.configureSafetyScheduler() {
    val trackerRepository = TrackerRepository()
    val commandRepository = CommandRepository()

    val trackingSafetyService = TrackingSafetyService(
        trackerRepository = trackerRepository,
        commandRepository = commandRepository
    )

    launch {
        while (isActive) {
            trackingSafetyService.stopStaleTrackers()

            delay(1.minutes)
        }
    }
}
