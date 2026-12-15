package com.hopa.agent.decision.anchor

import com.hopa.decision.anchor.AnchorTransition

/**
 * The transition a person has to green-light before the anchors may execute it
 * (a destructive step, an outward Send), together with everything the resume
 * turn needs to run exactly that step again. [yes] and [no] are the exact
 * option texts the question offered: the answer the person sends IS one of
 * these strings, so they carry the approval id - a bare "Yes" typed in another
 * conversation matches nothing. The semantics mirror the approval checkpoint
 * in `anchor/anchor_replay.py`.
 */
data class AnchorApproval(
    val appName: String,
    /** The original mission the turn ran with, for the record. */
    val mission: String,
    val kind: String,
    val variables: Map<String, String>,
    /** The state whose transition is pending; the screen must still be this one. */
    val state: String,
    /** The transition to execute once the person says yes. */
    val transition: AnchorTransition,
    /** The pre-send Sent fingerprint, when the transition is an outward Send. */
    val sentBefore: List<String>?,
    /** The exact option texts the person answers with. */
    val yes: String,
    val no: String,
)
