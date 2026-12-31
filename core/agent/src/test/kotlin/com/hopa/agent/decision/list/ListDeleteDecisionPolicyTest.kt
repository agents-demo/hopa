package com.hopa.agent.decision.list

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ListDeleteDecisionPolicyTest {
    private fun observation(vararg children: ObservationNode): Observation = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        tree = ObservationNode(type = "root", children = children.toList()),
    )

    private fun row(name: String, date: String, amount: String, deleteRef: String): ObservationNode =
        ObservationNode(
            type = "View",
            clickable = true,
            bounds = listOf(0, 0, 1080, 180),
            children = listOf(
                ObservationNode(text = name),
                ObservationNode(text = date),
                ObservationNode(text = amount),
                ObservationNode(text = "$"),
                ObservationNode(
                    ref = deleteRef,
                    type = "ImageView",
                    description = "delete icon",
                    clickable = true,
                    bounds = listOf(925, 50, 1017, 140),
                ),
                ObservationNode(text = "Delete"),
            ),
        )

    private fun button(label: String, ref: String): ObservationNode =
        ObservationNode(ref = ref, type = "Button", text = label, clickable = true, bounds = listOf(0, 0, 100, 100))

    @Test
    fun deletes_one_exact_duplicate_and_confirms() = runBlocking {
        val policy = ListDeleteDecisionPolicy()
        val context = TurnContext(
            goal = "Delete all but one of any expenses that are exact duplicates, ensuring at least " +
                "one instance of each unique expense remains.",
        )
        val list = DecisionInput(
            context = context,
            observation = observation(
                row("Public Transit", "2023 Oct 1", "204.41", "del1"),
                row("Public Transit", "2023 Oct 1", "204.41", "del2"),
                row("Books", "2023 Oct 7", "350.4", "del3"),
            ),
            step = 0,
        )
        val delete = policy.decide(list).decision as Decision.Act
        assertEquals("del2", delete.action.ref)

        val dialog = DecisionInput(
            context = context,
            observation = observation(button("CONFIRM", "confirm")),
            step = 1,
        )
        val confirm = policy.decide(dialog).decision as Decision.Act
        assertEquals("confirm", confirm.action.ref)
        assertNotNull(confirm.then)
    }

    @Test
    fun multiple_duplicate_groups_finish_only_after_the_last_confirm() = runBlocking {
        val policy = ListDeleteDecisionPolicy()
        val context = TurnContext(
            goal = "Delete all but one of any expenses that are exact duplicates, ensuring at least " +
                "one instance of each unique expense remains.",
        )
        val firstList = DecisionInput(
            context = context,
            observation = observation(
                row("Public Transit", "2023 Oct 1", "204.41", "del1"),
                row("Public Transit", "2023 Oct 1", "204.41", "del2"),
                row("Books", "2023 Oct 7", "350.4", "del3"),
                row("Books", "2023 Oct 7", "350.4", "del4"),
            ),
            step = 0,
        )
        val firstDelete = policy.decide(firstList).decision as Decision.Act
        assertEquals("del2", firstDelete.action.ref)

        val dialog = DecisionInput(
            context = context,
            observation = observation(button("CONFIRM", "confirm")),
            step = 1,
        )
        val firstConfirm = policy.decide(dialog).decision as Decision.Act
        assertEquals(null, firstConfirm.then)

        val secondList = DecisionInput(
            context = context,
            observation = observation(
                row("Public Transit", "2023 Oct 1", "204.41", "del1"),
                row("Books", "2023 Oct 7", "350.4", "del3"),
                row("Books", "2023 Oct 7", "350.4", "del4"),
            ),
            step = 2,
        )
        val secondDelete = policy.decide(secondList).decision as Decision.Act
        assertEquals("del4", secondDelete.action.ref)

        val lastConfirm = policy.decide(dialog).decision as Decision.Act
        assertNotNull(lastConfirm.then)
    }

    @Test
    fun deletes_named_rows_and_finishes_after_the_last_confirm() = runBlocking {
        val policy = ListDeleteDecisionPolicy()
        val context = TurnContext(
            goal = "In Pro Expense delete the expenses",
            taskGoal = "Delete the following expenses from pro expense: Books, Seminars.",
        )
        val firstList = DecisionInput(
            context = context,
            observation = observation(
                row("Books", "2023 Oct 7", "350.4", "del1"),
                row("Seminars", "2023 Oct 4", "102.98", "del2"),
            ),
            step = 0,
        )
        val firstDelete = policy.decide(firstList).decision as Decision.Act
        assertEquals("del1", firstDelete.action.ref)

        val firstDialog = DecisionInput(
            context = context,
            observation = observation(button("CONFIRM", "confirm")),
            step = 1,
        )
        val firstConfirm = policy.decide(firstDialog).decision as Decision.Act
        assertEquals("confirm", firstConfirm.action.ref)
        assertEquals(null, firstConfirm.then)

        val secondList = DecisionInput(
            context = context,
            observation = observation(
                row("Seminars", "2023 Oct 4", "102.98", "del3"),
            ),
            step = 2,
        )
        val secondDelete = policy.decide(secondList).decision as Decision.Act
        assertEquals("del3", secondDelete.action.ref)

        val lastConfirm = policy.decide(firstDialog).decision as Decision.Act
        assertEquals("confirm", lastConfirm.action.ref)
        assertTrue(lastConfirm.then.orEmpty().contains("Deleted"))
    }

    @Test
    fun scrolls_a_long_list_when_the_named_row_is_not_visible() = runBlocking {
        val policy = ListDeleteDecisionPolicy()
        val context = TurnContext(
            goal = "Delete the following expenses from pro expense: Public Transit.",
        )
        val list = DecisionInput(
            context = context,
            observation = observation(
                row("Books", "2023 Oct 7", "350.4", "del1"),
                row("Seminars", "2023 Oct 4", "102.98", "del2"),
            ),
            step = 0,
        )
        val scroll = policy.decide(list).decision as Decision.Act
        assertEquals("ui.scroll", scroll.action.kind)
        assertEquals("down", scroll.action.direction)
    }

    @Test
    fun covers_named_delete_lists_and_duplicate_cleanup_only() {
        assertTrue(
            ListDeleteDecisionPolicy.covers(
                "Delete the following expenses from pro expense: Tuition Fees, Dinner Party.",
            ),
        )
        assertTrue(
            ListDeleteDecisionPolicy.covers(
                "Delete all but one of any expenses in Pro Expense that are exact duplicates.",
            ),
        )
        assertFalse(ListDeleteDecisionPolicy.covers("Open Pro Expense and read the log"))
        assertFalse(ListDeleteDecisionPolicy.covers("Delete the note named strong_jacket"))
    }
}
