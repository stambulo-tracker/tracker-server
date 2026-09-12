package com.stambulo.tracker.tracker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommandAckTest {

    @Test
    fun `positive command id has no validation error`() {
        assertNull(CommandAck(commandId = 42, success = true).validate())
    }

    @Test
    fun `zero command id returns validation error`() {
        assertEquals(
            "commandId must be greater than 0",
            CommandAck(commandId = 0, success = true).validate()
        )
    }

    @Test
    fun `negative command id returns validation error`() {
        assertEquals(
            "commandId must be greater than 0",
            CommandAck(commandId = -1, success = false).validate()
        )
    }
}
