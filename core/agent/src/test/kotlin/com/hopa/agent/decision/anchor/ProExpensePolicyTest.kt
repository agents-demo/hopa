package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pro Expense add, view and approval-gated delete on the shipped graph. */
class ProExpensePolicyTest {
    private val app = AnchorCatalog.load(listOf("pro_expense")).single()
    private val add = "Add the following expenses expense:\n" +
        "name|amount_dollars|category_name|note\n" +
        "Restaurant Meal|$24.5|Food|Paid by card"
    private val addOffscreen = "Add the following expenses expense:\n" +
        "name|amount_dollars|category_name|note\n" +
        "Dentist|80|Health Care|Checkup"
    private val delete = "Delete the following expense : Restaurant"
    private val viewMeal = "Show the following expense: Meal."
    private val viewRestaurant = "Show the following expense: Restaurant"

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2179),
        app = "com.arduia.expense",
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun node(
        ref: String,
        text: String = "",
        id: String = "",
        type: String = "android.widget.TextView",
        clickable: Boolean = false,
        checked: Boolean = false,
        bounds: List<Int>? = null,
    ) = ObservationNode(
        ref = ref,
        type = type,
        text = text,
        id = if (id.isBlank()) "" else "com.arduia.expense:id/$id",
        bounds = bounds,
        clickable = clickable,
        checked = checked,
    )

    private fun decide(
        goal: String,
        observation: Observation,
        policy: AnchorDecisionPolicy = AnchorDecisionPolicy(goal, listOf(app)),
        step: Int = 0,
    ): Decision {
        var current = step
        while (true) {
            val decision = runBlocking {
                policy.decide(
                    DecisionInput(context = TurnContext(goal = goal), observation = observation, step = current),
                ).decision
            }
            if (decision is Decision.Act && decision.action.kind == "ui.observe") {
                current++
                continue
            }
            return decision
        }
    }

    private fun home() = screen(
        node("title", text = "Home"),
        node("ml_home", id = "ml_home"),
        node("abl_home", id = "abl_home"),
        node("ln_home", id = "ln_home"),
        node("in_out", id = "layout_in_out"),
        node("recent_card", id = "layout_recent_lists"),
        node("more", id = "btn_more_logs", text = "MORE", clickable = true),
        node("fab", id = "fb_main_add", clickable = true),
        node("nav", type = "android.widget.ImageButton", clickable = true, bounds = listOf(0, 91, 154, 245)),
        node("recent_row", id = "cd_expense", clickable = true),
    )

    private fun language() = screen(
        node("welcome", text = "Hello! Welcome to Pro Expense", id = "tv_welcome"),
        node("lang_title", text = "Choose Language", id = "tv_lang"),
        node("languages", id = "rv_languages"),
        node("continue", text = "NEXT", id = "btn_continue", clickable = true),
    )

    private fun currency() = screen(
        node("welcome", text = "Hello! Welcome to Pro Expense", id = "tv_welcome"),
        node("curr_title", text = "Choose Currency", id = "tv_lang"),
        node("currencies", id = "rv_currencies"),
        node("continue", text = "CONTINUE", id = "btn_continue", clickable = true),
    )

    private fun entryBlank() = screen(
        node("title", text = "Expense Entry"),
        node("abl_entry", id = "abl_entry"),
        node("name", text = "Name", id = "edt_name", type = "android.widget.EditText", clickable = true),
        node("amount", text = "Amount", id = "edt_amount", type = "android.widget.EditText"),
        node("note", text = "Note", id = "edt_note", type = "android.widget.EditText"),
        node("rv_category", id = "rv_category"),
        node("food", text = "Food", id = "tv_name"),
        node("save", text = "SAVE", id = "btn_save", clickable = true),
    )

    private fun entry(name: String, amount: String, note: String, chips: List<String>) = screen(
        node("title", text = "Expense Entry"),
        node("abl_entry", id = "abl_entry"),
        node("name", text = name, id = "edt_name", type = "android.widget.EditText"),
        node("amount", text = amount, id = "edt_amount", type = "android.widget.EditText"),
        node("note", text = note, id = "edt_note", type = "android.widget.EditText"),
        node("rv_category", id = "rv_category"),
        *chips.map { node("chip_$it", text = it, id = "tv_name") }.toTypedArray(),
        node("save", text = "SAVE", id = "btn_save", clickable = true),
    )

    private fun drawer() = screen(
        node("nv_main", id = "nv_main"),
        node("nav_view", id = "design_navigation_view"),
        node("dest_home", id = "dest_home", clickable = true),
        node("dest_logs", id = "dest_expense_logs", clickable = true),
        node("dest_stats", id = "dest_statistics", clickable = true),
        node("app_name", text = "Pro Expense", id = "tv_app_name"),
        node("stats", text = "Statistics", id = "design_menu_item_text", type = "android.widget.CheckedTextView", clickable = true),
        node(
            "menu_logs",
            text = "Expense Logs",
            id = "design_menu_item_text",
            type = "android.widget.CheckedTextView",
            clickable = true,
        ),
    )

    private fun logs(rows: List<Pair<String, String>> = listOf("meal" to "row_meal")) = screen(
        node("title", text = "Expense Logs"),
        node("ml_expense", id = "ml_expense"),
        node("tb_expense", id = "tb_expense"),
        node("rv_expense", id = "rv_expense"),
        node("filter", id = "filter", clickable = true),
        *rows.map { (name, ref) -> node(ref, text = name, id = "tv_name") }.toTypedArray(),
    )

    private fun detail() = screen(
        node("sheet", id = "design_bottom_sheet"),
        node("detail_title", text = "Expense Detail", id = "tv_expense_detail"),
        node("edit", id = "btn_edit", clickable = true),
        node("delete", id = "btn_delete", clickable = true),
        node("info", id = "cd_info"),
        node("name_value", text = "meal", id = "tv_name_value"),
        node("amount_value", text = "24.5", id = "tv_amount_value"),
        node("okay", text = "OKAY", id = "btn_okay", clickable = true),
    )

    private fun confirm() = screen(
        node("sheet", id = "design_bottom_sheet"),
        node("delete_title", text = "Delete Items", id = "tv_delete_item"),
        node("close", id = "imv_drop_close", clickable = true),
        node("description", text = "will be deleted!", id = "tv_delete_description"),
        node("confirm", text = "CONFIRM", id = "btn_confirm", clickable = true),
    )

    @Test
    fun `add expense fills the form, picks Food, saves and finishes on Home`() {
        val policy = AnchorDecisionPolicy(add, listOf(app))
        val fab = decide(add, home(), policy, 0) as Decision.Act
        assertEquals("fab", fab.action.ref)

        val name = decide(add, entryBlank(), policy, 1) as Decision.Act
        assertEquals("ui.type", name.action.kind)
        assertEquals("Restaurant Meal", name.action.text)

        val amount = decide(add, entry("Restaurant Meal", "Amount", "Note", listOf("Food")), policy, 2) as Decision.Act
        assertEquals("24.5", amount.action.text)

        val note = decide(
            add,
            entry("Restaurant Meal", "24.5", "Note", listOf("Food")),
            policy,
            3,
        ) as Decision.Act
        assertEquals("Paid by card", note.action.text)

        val pick = decide(
            add,
            entry("Restaurant Meal", "24.5", "Paid by card", listOf("Food", "Income")),
            policy,
            4,
        ) as Decision.Act
        assertEquals("ui.tap", pick.action.kind)
        assertEquals("chip_Food", pick.action.ref)

        val save = decide(
            add,
            entry("Restaurant Meal", "24.5", "Paid by card", listOf("Food", "Income")),
            policy,
            5,
        ) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)

        val done = decide(add, home(), policy, 6)
        assertTrue(done is Decision.Say)
        assertTrue((done as Decision.Say).answer.startsWith("Done:"))
    }

    @Test
    fun `add expense scrolls the category strip when the requested chip is off-screen`() {
        val policy = AnchorDecisionPolicy(addOffscreen, listOf(app))
        decide(addOffscreen, home(), policy, 0)
        decide(addOffscreen, entryBlank(), policy, 1)
        decide(addOffscreen, entry("Dentist", "Amount", "Note", listOf("Food")), policy, 2)
        decide(addOffscreen, entry("Dentist", "80", "Note", listOf("Food")), policy, 3)
        val swipe = decide(addOffscreen, entry("Dentist", "80", "Checkup", listOf("Food")), policy, 4) as Decision.Act
        assertEquals("ui.swipe", swipe.action.kind)
        val pick = decide(
            addOffscreen,
            entry("Dentist", "80", "Checkup", listOf("Entertainment", "Health Care")),
            policy,
            5,
        ) as Decision.Act
        assertEquals("ui.tap", pick.action.kind)
        assertEquals("chip_Health Care", pick.action.ref)
    }

    @Test
    fun `delete expense finds a unique prefix row and asks approval at CONFIRM`() {
        val policy = AnchorDecisionPolicy(delete, listOf(app))
        val more = decide(delete, home(), policy, 0) as Decision.Act
        assertEquals("more", more.action.ref)

        val rows = listOf("meal" to "row_meal", "Restaurant Meal" to "row_rest")
        val open = decide(delete, logs(rows), policy, 1) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("row_rest", open.action.ref)

        val confirmStep = decide(delete, detail(), policy, 2) as Decision.Act
        assertEquals("ui.tap", confirmStep.action.kind)
        assertEquals("delete", confirmStep.action.ref)

        val ask = decide(delete, confirm(), policy, 3)
        assertTrue(ask is Decision.Ask)
        ask as Decision.Ask
        assertTrue(ask.needsApproval)
        assertTrue(ask.answer.contains("CONFIRM"))
        assertTrue(ask.answer.contains("Nothing was done"))
    }

    @Test
    fun `show expense log opens the drawer, logs and finishes on them`() {
        val goal = "Show expense log"
        val policy = AnchorDecisionPolicy(goal, listOf(app))
        val nav = decide(goal, home(), policy, 0) as Decision.Act
        assertEquals("nav", nav.action.ref)

        val logsItem = decide(goal, drawer(), policy, 1) as Decision.Act
        assertEquals("menu_logs", logsItem.action.ref)

        val done = decide(goal, logs(), policy, 2)
        assertTrue(done is Decision.Say)
        assertTrue((done as Decision.Say).answer.startsWith("Done:"))
    }

    @Test
    fun `first-run choose language and currency screens reach home before the mission`() {
        val goal = "Show expense log"
        val policy = AnchorDecisionPolicy(goal, listOf(app))

        val next = decide(goal, language(), policy, 0) as Decision.Act
        assertEquals("ui.tap", next.action.kind)
        assertEquals("continue", next.action.ref)

        val cont = decide(goal, currency(), policy, 1) as Decision.Act
        assertEquals("ui.tap", cont.action.kind)
        assertEquals("continue", cont.action.ref)

        val nav = decide(goal, home(), policy, 2) as Decision.Act
        assertEquals("nav", nav.action.ref)

        val logsItem = decide(goal, drawer(), policy, 3) as Decision.Act
        assertEquals("menu_logs", logsItem.action.ref)

        val done = decide(goal, logs(), policy, 4)
        assertTrue(done is Decision.Say)
        assertTrue((done as Decision.Say).answer.startsWith("Done:"))
    }

    @Test
    fun `view expense prefers a case-insensitive exact name over a longer containing name`() {
        val rows = listOf("meal" to "row_meal", "Restaurant Meal" to "row_rest")
        val policy = AnchorDecisionPolicy(viewMeal, listOf(app))
        decide(viewMeal, home(), policy, 0)
        val openMeal = decide(viewMeal, logs(rows), policy, 1) as Decision.Act
        assertEquals("ui.tap", openMeal.action.kind)
        assertEquals("row_meal", openMeal.action.ref)

        val prefixPolicy = AnchorDecisionPolicy(viewRestaurant, listOf(app))
        decide(viewRestaurant, home(), prefixPolicy, 0)
        val openRest = decide(viewRestaurant, logs(rows), prefixPolicy, 1) as Decision.Act
        assertEquals("ui.tap", openRest.action.kind)
        assertEquals("row_rest", openRest.action.ref)
    }
}
