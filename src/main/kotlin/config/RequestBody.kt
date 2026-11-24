package com.stambulo.tracker.config

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal const val MAX_REQUEST_BYTES = 1_048_576L
internal class RequestTooLargeException : RuntimeException()
internal class UnsupportedJsonContentTypeException : RuntimeException()
internal class InvalidJsonException(cause: Throwable) : RuntimeException(cause)

internal suspend inline fun <reified T> ApplicationCall.receiveBoundedJson(): T {
    if (!request.contentType().match(ContentType.Application.Json)) throw UnsupportedJsonContentTypeException()
    if (request.headers["Content-Length"]?.toLongOrNull()?.let { it > MAX_REQUEST_BYTES } == true) throw RequestTooLargeException()
    val bytes = receiveChannel().readRemaining(MAX_REQUEST_BYTES + 1).readByteArray()
    if (bytes.size > MAX_REQUEST_BYTES) throw RequestTooLargeException()
    return try { Json.decodeFromString<T>(bytes.toString(Charsets.UTF_8)) }
    catch (e: SerializationException) { throw InvalidJsonException(e) }
    catch (e: IllegalArgumentException) { throw InvalidJsonException(e) }
}

