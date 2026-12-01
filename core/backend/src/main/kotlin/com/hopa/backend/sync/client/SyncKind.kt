package com.hopa.backend.sync.client

/** The two op kinds sync v0 knows. */
enum class SyncKind(val wire: String) {
    THREAD_UPSERT("thread.upsert"),
    TURN_APPEND("turn.append"),
    ;

    companion object {
        /** The kind whose [wire] value is [value], or null for a kind this build does not know. */
        fun fromWire(value: String): SyncKind? = entries.firstOrNull { it.wire == value }
    }
}
