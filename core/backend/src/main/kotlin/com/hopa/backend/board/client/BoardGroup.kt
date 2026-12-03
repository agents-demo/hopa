package com.hopa.backend.board.client

/**
 * One group as `GET /v1/groups` lists it. The board only needs [id] and [kind]:
 * it must pick a `shared` group for its ops, never the personal space or the
 * token's tenant (ADR-0034 §3.12).
 */
data class BoardGroup(
    val id: String,
    val kind: String,
    val type: String?,
    val name: String,
    val permissions: List<String> = emptyList(),
)
