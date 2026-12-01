package com.hopa.app.link.sync

/** Which engine merges this phone's chats. */
internal enum class SyncOwner {
    /** The backend op log; the bridge must not also merge. */
    BACKEND,

    /** The paired PC's bridge snapshot. */
    BRIDGE,

    /** No sync is configured. */
    NONE,
}
