package com.hopa.board.scope

import com.hopa.board.model.Group
import com.hopa.board.model.Member
import com.hopa.board.model.Scope

/**
 * Who reads and writes which scope (D3, D11, D17). The private key is wrapped only for devices of
 * members holding `board.private`, so this is what the cryptography already enforces, written down
 * once for the client: screens, the engine and the helpers in this package ask here instead of
 * checking permissions themselves. It reads today's roster; a reducer judges an op's author by the
 * permissions the server attested for that op instead.
 */
object ScopeAccess {
    /** The scopes a device of [member] holds: a holder of `board.private` both, anyone else `shared` only. */
    fun heldBy(member: Member): Set<Scope> =
        if (member.holdsPrivate) setOf(Scope.SHARED, Scope.PRIVATE) else setOf(Scope.SHARED)

    /** Whether [member] may write ops in [scope]: they need an account and must hold the scope. */
    fun mayWrite(member: Member, scope: Scope): Boolean = member.hasAccount && scope in heldBy(member)

    /** Members who could own an item in [scope]: everyone with an account, only holders in `private`. */
    fun eligibleOwners(group: Group, scope: Scope): List<String> =
        group.members.filter { it.hasAccount && scope in heldBy(it) }.map { it.id }
}
