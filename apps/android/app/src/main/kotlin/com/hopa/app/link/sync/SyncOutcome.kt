package com.hopa.app.link.sync

/** What one [BackendSync] pass did, in terms the sync sheet can show. */
sealed interface SyncOutcome {
    /** No gateway identity or no household key: nothing was sent. */
    data object SignedOut : SyncOutcome

    /**
     * [applied] remote ops reached the store; [pushed] local ops were new to the
     * server; [skippedTurns] local turns were too large for one op and stayed
     * on this phone; [skippedRemote] remote ops were unusable, so the cursor
     * stepped over them and their content never arrived.
     */
    data class Done(
        val applied: Int,
        val pushed: Int,
        val skippedTurns: Int = 0,
        val skippedRemote: Int = 0,
    ) : SyncOutcome

    /**
     * The pass stopped. [code] is the server's safe error code (`E_AUTH`, ...)
     * or a local one (`E_KEY`, `E_SYNC`); it never carries payload text.
     */
    data class Failed(val code: String) : SyncOutcome
}
