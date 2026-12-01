package com.hopa.backend.devices

/**
 * A refused device list: the server's own code when it answered with one, so a
 * composer can show the stable code and never an English message.
 */
class DeviceListException(
    val code: String,
    val status: Int = 0,
    message: String = code,
) : Exception(message)
