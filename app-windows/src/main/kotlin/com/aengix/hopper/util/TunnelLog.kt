package com.aengix.hopper.util

import java.util.logging.Level
import java.util.logging.Logger

object TunnelLog {
    private val logger = Logger.getLogger("Hopper")

    fun info(message: String) {
        logger.info(message)
    }

    fun error(message: String) {
        logger.log(Level.SEVERE, message)
    }
}
