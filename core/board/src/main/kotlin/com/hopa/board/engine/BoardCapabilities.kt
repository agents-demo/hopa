package com.hopa.board.engine

import com.hopa.board.namespace.Namespaces
import com.hopa.board.preferences.PreferencesNamespace
import com.hopa.board.rules.RulesNamespace
import com.hopa.board.shopping.ShoppingNamespace

/**
 * The capabilities this build of the board knows, beyond the board itself. A device that
 * meets one it does not know keeps its ops aside and carries on (amended D15); adding one here, with
 * its fixtures, is how a capability ships.
 */
object BoardCapabilities {
    val ALL: Namespaces = Namespaces(listOf(ShoppingNamespace(), PreferencesNamespace(), RulesNamespace()))
}
