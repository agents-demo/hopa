package com.hopa.decision.anchor

/** The fields an app derives date tokens from (`dates.fields` in app.json). */
data class DatesSpec(val fields: List<String>)

/**
 * The send proof (app.json `verify_send`): before the draft is written and
 * again after Send, the matching rows are fingerprinted and a Send is proven
 * only when the rows changed. Two ways to reach the rows, both by buttons:
 *
 * - a search query (`query`): inbox -> search box -> typed query -> results;
 * - a folder (`folder`): inbox -> drawer -> the folder row -> the folder list
 *   itself is the results screen (the last path step equals [results]).
 *
 * Same defaults as `search_snapshot` in `anchor/anchor_replay.py`.
 */
data class SendVerify(
    /**
     * "list" (default): Gmail's Sent search/folder snapshot before and after
     * the send; "state": the outward action must land on [state], the screen
     * that proves it (WhatsApp's sent bubble or posted status).
     */
    val mode: String = "list",
    /** The proof state for mode "state". */
    val state: String? = null,
    val query: String? = null,
    val folder: String? = null,
    /**
     * The old Gmail row shape: a subject node with its own id. Current Gmail
     * merges recipient, subject, snippet and date into one clickable row and
     * exposes no subject id, so [rowTextContains] (a substring of the row's
     * whole text) is used when the id selector finds nothing.
     */
    val rowTextId: String? = null,
    val rowText: String = "",
    val rowTextContains: String? = null,
    val timeoutS: Int = 30,
    val path: List<String> = listOf("s1", "s10", "s11"),
    val results: String = "s12",
    val empty: String = "s14",
)

/** The endpoints of a drag/swipe transition, same shape as `move` in the graphs. */
data class Move(
    val fromX: Int?,
    val fromY: Int?,
    val toX: Int?,
    val toY: Int?,
    val deltaX: Int,
    val deltaY: Int,
    val durationMs: Int,
)
