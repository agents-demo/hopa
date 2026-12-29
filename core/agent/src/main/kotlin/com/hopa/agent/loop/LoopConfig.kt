package com.hopa.agent.loop

data class LoopConfig(
    val maxSteps: Int = 50,
    val settleMillis: Long = 1_500,
)
