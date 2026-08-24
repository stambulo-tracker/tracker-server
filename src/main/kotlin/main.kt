package com.stambulo.tracker

import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("TrackerServer")

fun main(args: Array<String>) {
    logger.info("Tracker server starting")
    io.ktor.server.netty.EngineMain.main(args)
}
