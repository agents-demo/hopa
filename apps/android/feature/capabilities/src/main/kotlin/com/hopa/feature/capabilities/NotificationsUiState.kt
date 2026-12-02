package com.hopa.feature.capabilities

import com.hopa.stores.DigestEntry

/** One installed app and whether the person allows its alerts in the digest. */
data class AllowedApp(
    val packageName: String,
    val label: String,
    val allowed: Boolean,
)

data class NotificationsUiState(
    val entries: List<DigestEntry> = emptyList(),
    val apps: List<AllowedApp> = emptyList(),
    /** Live actions per notification key; empty when the notification is gone. */
    val live: Map<String, List<NotificationAction>> = emptyMap(),
    val notice: String = "",
    val loading: Boolean = true,
)
