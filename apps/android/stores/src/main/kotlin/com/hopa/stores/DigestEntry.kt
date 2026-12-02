package com.hopa.stores

import kotlinx.serialization.Serializable

/** One notification as the digest keeps it: who, when, title and action labels. */
@Serializable
data class DigestEntry(
    val packageName: String,
    val app: String,
    val title: String,
    val postedAt: Long,
    val actions: List<String> = emptyList(),
    /** The notification key, so a tap can find the live action; never its body. */
    val key: String = "",
)
