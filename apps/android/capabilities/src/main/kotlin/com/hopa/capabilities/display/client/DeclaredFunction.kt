package com.hopa.capabilities.display.client

/** One function an installed app declares to the system. */
data class DeclaredFunction(
    val packageName: String,
    val name: String,
    val functionId: String,
    val category: String = "",
    val version: Long = 0,
)
