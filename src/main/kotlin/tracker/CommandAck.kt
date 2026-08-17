package com.stambulo.tracker.tracker

import kotlinx.serialization.Serializable

@Serializable
data class CommandAck(
    val commandId: Long,
    val success: Boolean
) {
    fun validate(): String? {
        if (commandId <= 0) {
            return "commandId must be greater than 0"
        }

        return null
    }
}
