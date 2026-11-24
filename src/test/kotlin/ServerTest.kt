package com.stambulo.tracker

import com.stambulo.tracker.config.configureSerialization
import com.stambulo.tracker.config.configureStatusPages
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.*

class ServerTest {

    @Test
    fun `legacy root is unavailable`() = testApplication {
        application {
            configureSerialization()
            configureStatusPages()
            configureRouting()
        }
        // verify server root returns 200
        assertEquals(HttpStatusCode.NotFound, client.get("/").status)
    }

}

