package com.hopa.spaces

/** One entry in a Space's version list. The current version is included. */
data class SpaceVersion(
    val version: Int,
    val updatedAt: Long,
    val sizeBytes: Long,
)
