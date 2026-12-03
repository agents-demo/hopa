package com.hopa.contracts.turn

/** The person declined a write; the executor records it as refused, not broken. */
class ProviderWriteRefusedException(
    message: String,
    val payment: Boolean = false,
) : Exception(message)
