package com.hopa.embed.overlay

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * The on-screen node a guide highlight sits on. Pure over the wire types, no
 * Android imports, so it is unit-testable on the host. The caller derives a
 * point highlight as `[x-48, y-48, x+48, y+48]`; this object only resolves a
 * ref to a node (or reports a point is in play).
 */
object GuideTarget {
    /**
     * When [Action.x] and [Action.y] are both set the caller highlights a point,
     * so there is no node to return. Otherwise walk the tree, including the
     * root, for the node whose [ObservationNode.ref] equals [Action.ref].
     */
    fun find(action: Action, observation: Observation): ObservationNode? {
        if (action.x != null && action.y != null) return null
        val ref = action.ref?.takeIf { it.isNotBlank() } ?: return null
        return findRef(observation.tree, ref)
    }

    private fun findRef(node: ObservationNode, ref: String): ObservationNode? {
        if (node.ref == ref) return node
        for (child in node.children) {
            findRef(child, ref)?.let { return it }
        }
        return null
    }

    fun bounds(node: ObservationNode?): List<Int>? = node?.bounds
}
