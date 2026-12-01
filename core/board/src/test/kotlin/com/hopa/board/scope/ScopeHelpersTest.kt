package com.hopa.board.scope

import com.hopa.board.board.BoardReducer
import com.hopa.board.board.BoardStep
import com.hopa.board.board.FixtureLogs
import com.hopa.board.board.SeedPermissions
import com.hopa.board.model.BoardOp
import com.hopa.board.model.BoardState
import com.hopa.board.model.ItemStatus
import com.hopa.board.model.ItemType
import com.hopa.board.model.LogEntry
import com.hopa.board.model.NewItem
import com.hopa.board.model.Ownership
import com.hopa.board.model.OwnershipInput
import com.hopa.board.model.Scope
import com.hopa.board.model.Source
import com.hopa.board.model.SourceKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScopeHelpersTest {
    private val seed = FixtureLogs.seed
    private var counter = 0
    private val stamps = OpStamps {
        counter += 1
        OpStamp("op-test-$counter", "2026-11-11T13:%02d:00.000Z".format(counter))
    }

    @Test
    fun `a holder of board private holds both scopes, anyone else only shared`() {
        val held = seed.group.members.associate { it.id to ScopeAccess.heldBy(it) }
        assertEquals(setOf(Scope.SHARED, Scope.PRIVATE), held["mom"])
        assertEquals(setOf(Scope.SHARED), held["maya"])
        assertEquals(setOf(Scope.SHARED), held["noa"])
        val noa = seed.group.members.single { it.id == "noa" }
        assertFalse(ScopeAccess.mayWrite(noa, Scope.SHARED), "no account, no writes")
        assertEquals(listOf("mom", "dad"), ScopeAccess.eligibleOwners(seed.group, Scope.PRIVATE))
        assertEquals(listOf("mom", "dad", "maya"), ScopeAccess.eligibleOwners(seed.group, Scope.SHARED))
    }

    @Test
    fun `a holder's view has both scopes and a member's has no trace of private`() {
        val mom = MemberViews.viewFor(seed, "mom")!!
        assertEquals(setOf(Scope.SHARED, Scope.PRIVATE), mom.scopes)
        assertTrue(mom.items.any { it.scope == Scope.PRIVATE && it.item.id == "counselor-meeting" })

        val maya = MemberViews.viewFor(seed, "maya")!!
        assertEquals(setOf(Scope.SHARED), maya.scopes)
        assertTrue(maya.items.all { it.scope == Scope.SHARED })
        assertTrue(maya.items.none { it.item.id == "counselor-meeting" })

        assertNull(MemberViews.viewFor(seed, "grandma"))
    }

    @Test
    fun `a holder on a device without the private key sees shared only`() {
        val view = MemberViews.viewFor(seed.viewOf(setOf(Scope.SHARED)), "dad")!!
        assertEquals(setOf(Scope.SHARED), view.scopes)
    }

    @Test
    fun `the view drops undo patches and orders activity by time`() {
        val state = apply(seed, Scope.PRIVATE, "dad", assign("counselor-meeting", 1, "dad"))
        val withShared = apply(state, Scope.SHARED, "mom", assign("pickup-today", 1, "dad"))
        val view = MemberViews.viewFor(withShared, "mom")!!
        assertTrue(view.activity.isNotEmpty())
        assertTrue(view.activity.all { it.activity.undo == null })
        assertEquals(view.activity.sortedBy { it.activity.at }, view.activity)
        assertTrue(withShared.scopes.private!!.activity.last().undo != null, "the state keeps them")
    }

    @Test
    fun `an event moves with its open preparations, and every op applies`() {
        val plan = VisibilityMove.plan(seed, "dad", "family-dinner", Scope.SHARED, Scope.PRIVATE, { "$it-p" }, stamps)
        val ops = (plan as MovePlan.Ops).ops
        assertEquals(listOf(Scope.SHARED, Scope.PRIVATE, Scope.PRIVATE), ops.map { it.scope })
        val prep = (ops[2].op as BoardOp.Create).item
        assertEquals("family-dinner-p", prep.parentEventId)
        assertEquals(OwnershipInput.Open(candidateIds = listOf("mom", "dad")), prep.ownership)

        val after = applyAll(seed, "dad", ops)
        assertTrue(
            after.scopes.shared.items.filter {
                it.id.startsWith("family-dinner")
            }.all { it.status == ItemStatus.CANCELLED },
        )
        assertEquals(2, after.scopes.private!!.items.count { it.id.endsWith("-p") })
    }

    @Test
    fun `moving a private item to shared keeps its owner`() {
        val plan = VisibilityMove.plan(seed, "mom", "counselor-meeting", Scope.PRIVATE, Scope.SHARED, {
            "school-meeting"
        }, stamps)
        val ops = (plan as MovePlan.Ops).ops
        val after = applyAll(seed, "mom", ops)
        val moved = after.scopes.shared.items.single { it.id == "school-meeting" }
        assertEquals(Ownership.Assigned("mom", confirmed = true), moved.ownership)
        assertTrue(moved.sensitive)
        assertNull(moved.titleZh)
    }

    @Test
    fun `an approved item from a group stays approved after the move`() {
        val group = Source(SourceKind.GROUP, "Kindergarten parents group")
        val created =
            apply(seed, Scope.SHARED, "mom", create(NewItem("apples", ItemType.TASK, "Bring apples", source = group)))
        val approved = apply(created, Scope.SHARED, "mom", BoardOp.Approve(1, "op-approve", AT, "apples", 1))
        val plan = VisibilityMove.plan(approved, "mom", "apples", Scope.SHARED, Scope.PRIVATE, { "apples-p" }, stamps)
        val ops = (plan as MovePlan.Ops).ops
        assertEquals(listOf("cancel", "create", "approve"), ops.map { kindOf(it.op) })
        val moved = applyAll(approved, "mom", ops).scopes.private!!.items.single { it.id == "apples-p" }
        assertEquals(ItemStatus.OPEN, moved.status)
        assertEquals(group, moved.source)
    }

    @Test
    fun `a proposal moves as a proposal`() {
        val created = apply(seed, Scope.SHARED, "mom", create(NewItem("idea", ItemType.TASK, "Idea", proposed = true)))
        val ops = (
            VisibilityMove.plan(created, "mom", "idea", Scope.SHARED, Scope.PRIVATE, {
                "idea-p"
            }, stamps) as MovePlan.Ops
            ).ops
        val moved = applyAll(created, "mom", ops).scopes.private!!.items.single { it.id == "idea-p" }
        assertEquals(ItemStatus.PROPOSED, moved.status)
    }

    @Test
    fun `refusals`() {
        fun plan(state: BoardState, by: String, id: String, from: Scope, to: Scope) =
            (VisibilityMove.plan(state, by, id, from, to, { "$it-x" }, stamps) as MovePlan.Refused).reason

        assertEquals(MoveRefusal.NOT_ALLOWED, plan(seed, "maya", "pickup-today", Scope.SHARED, Scope.PRIVATE))
        assertEquals(MoveRefusal.NOT_ALLOWED, plan(seed, "mom", "pickup-today", Scope.SHARED, Scope.SHARED))
        assertEquals(
            MoveRefusal.NOT_ALLOWED,
            plan(seed.viewOf(setOf(Scope.SHARED)), "mom", "pickup-today", Scope.SHARED, Scope.PRIVATE),
        )
        assertEquals(MoveRefusal.NOT_FOUND, plan(seed, "mom", "counselor-meeting", Scope.SHARED, Scope.PRIVATE))
        assertEquals(MoveRefusal.PREPARATION, plan(seed, "mom", "family-dinner-flowers", Scope.SHARED, Scope.PRIVATE))
        val done = apply(seed, Scope.SHARED, "mom", BoardOp.Done(1, "op-done", AT, "swim-today", 1))
        assertEquals(MoveRefusal.CLOSED, plan(done, "mom", "swim-today", Scope.SHARED, Scope.PRIVATE))
    }

    @Test
    fun `a busy event is derived only from a private event that makes someone unavailable`() {
        val stamp = OpStamp("op-busy", AT)
        assertNull(BusyDerivation.derive(seed, "mom", "counselor-meeting", "busy", stamp), "nobody unavailable")
        assertNull(BusyDerivation.derive(seed, "mom", "pickup-today", "busy", stamp), "not a private event")
        val doctor = NewItem(
            "doctor",
            ItemType.EVENT,
            "Doctor",
            notes = "private",
            start = "2026-11-12T08:00:00.000Z",
            end = "2026-11-12T09:00:00.000Z",
            unavailableMemberIds = listOf("dad"),
        )
        val state = apply(seed, Scope.PRIVATE, "dad", create(doctor))
        assertNull(
            BusyDerivation.derive(state, "maya", "doctor", "busy", stamp),
            "a member without board.private holds no private event",
        )
        val derived = BusyDerivation.derive(state, "dad", "doctor", "busy", stamp)!!
        val item = (derived.op as BoardOp.Create).item
        assertEquals(Scope.SHARED, derived.scope)
        assertEquals(BusyDerivation.DEFAULT_TITLE, item.title)
        assertNull(item.notes)
        assertEquals(listOf("dad"), item.unavailableMemberIds)
        val after = applyAll(state, "dad", listOf(derived))
        assertTrue(after.scopes.shared.items.any { it.id == "busy" })
    }

    private fun kindOf(op: BoardOp): String = encode(op)["kind"].toString().trim('"')

    private fun encode(op: BoardOp): JsonObject =
        com.hopa.board.board.BoardJson.json.encodeToJsonElement(BoardOp.serializer(), op).jsonObject

    private fun create(item: NewItem) = BoardOp.Create(1, "op-create-${item.id}", AT, item)

    private fun assign(id: String, version: Int, owner: String) = BoardOp.Assign(
        1,
        "op-assign-$id",
        AT,
        id,
        version,
        owner,
    )

    private var seq = 0L

    private fun apply(state: BoardState, scope: Scope, by: String, op: BoardOp): BoardState {
        seq += 1
        val step = BoardReducer.apply(state, LogEntry(seq, scope, by, "$by-device", SeedPermissions.of(by), encode(op)))
        return (step as? BoardStep.Applied)?.state ?: error("seq $seq ${kindOf(op)}: $step")
    }

    private fun applyAll(state: BoardState, by: String, ops: List<ScopedOp>): BoardState =
        ops.fold(state) { acc, scoped -> apply(acc, scoped.scope, by, scoped.op) }

    private companion object {
        const val AT = "2026-11-11T12:45:00.000Z"
    }
}
