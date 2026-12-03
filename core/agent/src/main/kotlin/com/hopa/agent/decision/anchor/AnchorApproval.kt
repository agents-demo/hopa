package com.hopa.agent.decision.anchor

import com.hopa.decision.anchor.AnchorTransition

/**
 * The transition a person has to green-light before the anchors may execute it
 * (a destructive step, an outward Send), together with everything the resume
 * turn needs to run exactly that step again. The store (AnchorApprovalStore)
 * holds one at a time; the semantics mirror the approval checkpoint in
 * `anchor/anchor_replay.py`.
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
)
