package com.hopa.board.reminders

data class Routed(
    val send: List<Notification>,
    val held: List<HeldAlert>,
)
