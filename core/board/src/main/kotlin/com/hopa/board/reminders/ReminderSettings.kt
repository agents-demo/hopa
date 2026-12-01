package com.hopa.board.reminders

/** The group's reminder settings, kept on the devices (not on the board in v1). */
data class ReminderSettings(
    /** Whether the group set a backup contact for unanswered critical reminders. */
    val backupContact: Boolean = false,
)
