package com.hopa.decision.anchor

/**
 * Scalar values of a finished screen: slot name -> the selectors to try, in
 * order. The first selector that resolves wins; a slot whose selectors all
 * miss is absent, never guessed. A list lets one slot read both interface
 * generations of an app (maps' ETA: `trip_card_primary_detail` on the new
 * trip cards, `consistent_trip_card_eta_summary` on the old trip list).
 */
data class ValueSpec(
    val states: Set<String>,
    val fields: Map<String, List<Selector>>,
)
