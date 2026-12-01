package com.hopa.board.namespace

import com.hopa.board.model.Group
import com.hopa.board.model.Partition
import com.hopa.board.model.Scope
import kotlinx.serialization.json.JsonObject

/**
 * What a namespace sees for one op: the roster, the scope, the actor, its own state (null before
 * its first op in this scope), the board of this scope when it declared `board` among its reads,
 * and the state of the other namespaces it declared. Nothing of the other scope (D11). Whether the
 * actor holds `board.private` is what the server attested for this op ([actorHoldsPrivate], ADR-0033
 * Amendment 3), never the roster's answer today.
 */
data class NamespaceContext(
    val group: Group,
    val scope: Scope,
    val actorId: String,
    val actorHoldsPrivate: Boolean,
    val nsv: Int,
    val own: JsonObject?,
    val board: Partition?,
    val reads: Map<String, JsonObject>,
)
