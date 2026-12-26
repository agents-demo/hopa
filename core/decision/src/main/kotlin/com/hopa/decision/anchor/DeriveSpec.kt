package com.hopa.decision.anchor

/** Derived variables: target -> source field + lookup values (category -> swipe group). */
data class DeriveSpec(
    val source: String,
    val values: Map<String, String>,
)
