package com.stambulo.tracker.v2

import com.stambulo.tracker.config.dataSource
import io.ktor.server.application.*
import kotlinx.coroutines.*
import java.sql.Timestamp
import java.time.Instant

fun Application.configureV2Retention() {
    val job=launch {
        while(isActive) {
            try { cleanupV2Locations(Instant.now()) }
            catch(e: Exception) { log.error("Retention failed",e) }
            delay(86_400_000)
        }
    }
    environment.monitor.subscribe(ApplicationStopped) { job.cancel() }
}




internal fun cleanupV2Locations(now: Instant): Int = dataSource.connection.use { c ->
    c.prepareStatement("DELETE FROM locations WHERE measured_at < ?").use { s ->
        s.setTimestamp(1, Timestamp.from(retentionCutoff(now)))
        s.executeUpdate()
    }
}


