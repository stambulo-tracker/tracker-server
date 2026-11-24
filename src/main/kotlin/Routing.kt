package com.stambulo.tracker
import com.stambulo.tracker.v2.v2Routes
import io.ktor.server.application.*
import io.ktor.server.routing.*
fun Application.configureRouting() { routing { v2Routes() } }
