package com.hopa.decision.anchor

/** Build a regex alternation of UI labels for every day between two source day-number variables. */
data class RangeRegexSpec(val start: String, val end: String, val labels: Map<String, String>)
