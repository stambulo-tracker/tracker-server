package com.stambulo.tracker.config

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*

fun Application.configureStatusPages() {
    install(StatusPages) {
        exception<UnsupportedJsonContentTypeException> { call, _ -> call.respond(HttpStatusCode.UnsupportedMediaType, mapOf("error" to "Unsupported media type")) }
        exception<RequestTooLargeException> { call, _ -> call.respond(HttpStatusCode.PayloadTooLarge, mapOf("error" to "Request body too large")) }
        exception<InvalidJsonException> { call, _ -> call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid request")) }
        exception<BadRequestException> { call, _ -> call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid request")) }
        exception<Throwable> { call, cause ->
            call.application.log.error("Request failed", cause)
            call.respond(HttpStatusCode.InternalServerError, mapOf("error" to "Internal server error"))
        }
    }
}


