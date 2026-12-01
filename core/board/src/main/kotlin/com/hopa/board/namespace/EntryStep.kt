package com.hopa.board.namespace

import com.hopa.board.board.RejectCode
import com.hopa.board.model.BoardState

/** What one log entry did on a device, across the board and every namespace. */
sealed interface EntryStep {
    data class Applied(val state: BoardState) : EntryStep

    data class Rejected(val code: RejectCode) : EntryStep

    /** A namespace this build does not know: keep the entry aside, apply nothing of it. */
    data class KeptAside(val namespace: String) : EntryStep

    /**
     * Stop [namespace] (and its readers) at this seq: an unknown kind or a newer `nsv`. A null
     * namespace stops everything: an envelope `v` this build does not know.
     */
    data class Stopped(val namespace: String?) : EntryStep
}
