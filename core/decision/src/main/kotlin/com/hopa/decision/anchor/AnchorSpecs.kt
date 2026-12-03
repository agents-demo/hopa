package com.hopa.decision.anchor

/** The fields an app derives date tokens from (`dates.fields` in app.json). */
data class DatesSpec(val fields: List<String>)

/**
 * The Sent-search proof of sending (app.json `verify_send`): before the draft
 * is written and again after Send, the matching rows in Sent are fingerprinted;
 * a Send is proven only when the rows changed. Same defaults as
 * `search_snapshot` in `anchor/anchor_replay.py`.
 */
data class SendVerify(
    val query: String,
    val rowTextId: String,
    val rowText: String,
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
