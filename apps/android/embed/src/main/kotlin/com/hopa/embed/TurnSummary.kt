package com.hopa.embed

/** What a turn produced, delivered once to each listener. */
data class TurnSummary(
    val turnId: String,
    val answer: String,
    val steps: List<String>,
    val source: String,
    val error: TurnError? = null,
    val usage: TurnUsage = TurnUsage(),
)

data class TurnError(
    val code: String,
    val message: String,
)

data class TurnUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
)
