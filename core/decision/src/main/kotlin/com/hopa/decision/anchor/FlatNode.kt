package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode

/** A tree node with its parent, so a matched label can tap its clickable row. */
data class FlatNode(val node: ObservationNode, val index: Int, val parent: Int)
