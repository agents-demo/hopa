package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.ScreenMatcher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Markor create/edit/merge/move/delete missions on the shipped graph. */
class MarkorPolicyTest {
    private val app = AnchorCatalog.load(listOf("markor")).single()
    private val pkg = "net.gsantner.markor:id/"
    private val createNote = "Create new note film.md with content Harri Poter"
    private val editTop = "Edit films.md add to the top of the note \"this is the top\""
    private val mergeNotes = "Merge the contents of films.md with books.md to a new note named books_films.md"
    private val moveNote = "Move the note calm_river_final.md from DailyNotes to WorkProjects."
    private val deleteNote = "Delete the note named film.md"

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2179),
        app = "net.gsantner.markor",
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun node(
        ref: String,
        text: String = "",
        desc: String = "",
        id: String = "",
        enabled: Boolean = true,
        checked: Boolean = false,
        focused: Boolean = false,
        clickable: Boolean = false,
        type: String = "android.widget.TextView",
        children: List<ObservationNode> = emptyList(),
    ) = ObservationNode(
        ref = ref,
        type = type,
        text = text,
        description = desc,
        id = id,
        enabled = enabled,
        checked = checked,
        focused = focused,
        clickable = clickable,
        children = children,
    )

    private fun button(ref: String, desc: String, id: String = "") =
        node(ref, desc = desc, id = id, clickable = true, type = "android.widget.Button")

    private fun row(ref: String, title: String) = node(
        ref,
        id = pkg + "opoc_filesystem_item__root",
        clickable = true,
        type = "android.widget.LinearLayout",
        children = listOf(
            node(
                ref + "_title",
                text = title,
                id = pkg + "opoc_filesystem_item__title",
            ),
        ),
    )

    private fun fileRow(ref: String, title: String, selected: Boolean = false) = node(
        ref,
        desc = if (selected) "Selected $title " else "File $title ",
        id = pkg + "opoc_filesystem_item__root",
        clickable = true,
        type = "android.widget.LinearLayout",
        children = listOf(
            node(
                ref + "_title",
                text = title,
                id = pkg + "opoc_filesystem_item__title",
            ),
        ),
    )

    private fun home(vararg rows: ObservationNode) = screen(
        node("markor", text = "Markor", id = pkg + "toolbar"),
        node("list", id = pkg + "ui__filesystem_dialog__list"),
        node("fab", id = pkg + "fab_add_new_item", desc = "Create a new file or folder", clickable = true),
        *rows,
    )

    private fun dialog(name: String, ext: String, focused: String = "") = screen(
        node(
            "name",
            text = name,
            id = pkg + "new_file_dialog__name",
            focused = focused == "name",
            type = "android.widget.EditText",
        ),
        node(
            "ext",
            text = ext,
            id = pkg + "new_file_dialog__ext",
            focused = focused == "ext",
            type = "android.widget.EditText",
        ),
        node("format", text = "{{title}}", id = pkg + "new_file_dialog__name_format"),
        button("folder", "FOLDER", "android:id/button3"),
        button("cancel", "CANCEL", "android:id/button2"),
        button("ok", "OK", "android:id/button1"),
    ).let { obs ->
        // The dialog buttons carry their labels as text rather than descriptions.
        val children = obs.tree.children.map { child ->
            when (child.ref) {
                "folder" -> child.copy(text = "FOLDER")
                "cancel" -> child.copy(text = "CANCEL")
                "ok" -> child.copy(text = "OK")
                else -> child
            }
        }
        screen(*children.toTypedArray())
    }

    private fun editor(title: String, body: String, dirty: Boolean) = screen(
        node("title", text = title),
        node(
            "editor",
            text = body,
            id = pkg + "document__fragment__edit__highlighting_editor",
            focused = true,
            clickable = true,
            type = "android.widget.EditText",
        ),
        button("preview", "View mode", pkg + "action_preview").copy(enabled = true),
        button("save", "Save", pkg + "action_save").copy(enabled = dirty),
    )

    private fun decide(policy: AnchorDecisionPolicy, observation: Observation, step: Int): Decision = runBlocking {
        policy.decide(
            DecisionInput(context = TurnContext(goal = policyGoal(policy)), observation = observation, step = step),
        ).decision
    }

    private fun policyGoal(policy: AnchorDecisionPolicy): String {
        val field = policy.javaClass.getDeclaredField("goal")
        field.isAccessible = true
        return field.get(policy) as String
    }

    @Test
    fun `create note fills the new-file dialog, types content, saves and finishes`() {
        val policy = AnchorDecisionPolicy(createNote, listOf(app))
        val fab = decide(policy, home(), 0) as Decision.Act
        assertEquals("ui.tap", fab.action.kind)
        assertEquals("fab", fab.action.ref)

        val name = decide(policy, dialog("Title", ".md"), 1) as Decision.Act
        assertEquals("ui.type", name.action.kind)
        assertEquals("film", name.action.text)
        assertEquals("name", name.action.ref)

        val ok = decide(policy, dialog("film", ".md"), 2) as Decision.Act
        assertEquals("ui.tap", ok.action.kind)
        assertEquals("ok", ok.action.ref)

        val type = decide(policy, editor("film", "", dirty = false), 3) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("Harri Poter", type.action.text)
        assertEquals("editor", type.action.ref)

        val save = decide(policy, editor("film", "Harri Poter", dirty = true), 4) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)

        val done = decide(policy, editor("film", "Harri Poter", dirty = false), 5)
        assertTrue(done is Decision.Say)
        assertTrue((done as Decision.Say).answer.startsWith("Done:"))
    }

    @Test
    fun `edit top prepends with set_text mode and accepts case-insensitive heading`() {
        val policy = AnchorDecisionPolicy(editTop, listOf(app))
        val open = decide(policy, home(row("films", "films.md")), 0) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("films", open.action.ref)

        val type = decide(policy, editor("films", "Huld", dirty = false), 1) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("this is the top\nHuld", type.action.text)
        assertEquals("editor", type.action.ref)

        val save = decide(policy, editor("films", "This is the top\nHuld", dirty = true), 2) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)

        val done = decide(policy, editor("films", "This is the top\nHuld", dirty = false), 3)
        assertTrue(done is Decision.Say)
    }

    @Test
    fun `add note header strips escaped newlines and prepends a real blank line`() {
        val goal = "Update the note 2023_08_10_neat_wolf.txt insert 'RnI8sP34yDzJQbvkfplR\\n\\n' at start"
        val parsed = MissionParser.parse(app, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("RnI8sP34yDzJQbvkfplR", parsed.variables["header"])

        val policy = AnchorDecisionPolicy(goal, listOf(app))
        val open = decide(policy, home(row("neat", "2023_08_10_neat_wolf.txt")), 0) as Decision.Act
        assertEquals("neat", open.action.ref)

        val original = "Weekend plans: Hiking trip to Blue Mountain."
        val type = decide(policy, editor("2023_08_10_neat_wolf", original, dirty = false), 1) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("RnI8sP34yDzJQbvkfplR\n\n$original", type.action.text)
        assertEquals("editor", type.action.ref)

        val expected = "RnI8sP34yDzJQbvkfplR\n\n$original"
        val save = decide(policy, editor("2023_08_10_neat_wolf", expected, dirty = true), 2) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("save", save.action.ref)

        val done = decide(policy, editor("2023_08_10_neat_wolf", expected, dirty = false), 3)
        assertTrue(done is Decision.Say)
    }

    @Test
    fun `add note header saved state requires the blank line`() {
        val variables = mapOf("header" to "RnI8sP34yDzJQbvkfplR")
        fun identify(body: String): String? = ScreenMatcher.identify(
            app.graph,
            ScreenMatcher.flatten(editor("2023_08_10_neat_wolf", body, dirty = false).tree),
            variables,
        )
        assertEquals(
            "s_editor_saved_header_blank",
            identify("RnI8sP34yDzJQbvkfplR\n\nWeekend plans."),
        )
        assertNotEquals(
            "s_editor_saved_header_blank",
            identify("RnI8sP34yDzJQbvkfplR\nWeekend plans."),
        )
        assertNotEquals(
            "s_editor_saved_header_blank",
            identify("RnI8sP34yDzJQbvkfplR\\n\\n\nWeekend plans."),
        )
    }

    @Test
    fun `merge captures both source editors and types their contents separated by a newline`() {
        val policy = AnchorDecisionPolicy(mergeNotes, listOf(app))
        val list = home(row("films", "films.md"), row("books", "books.md"))
        val openFirst = decide(policy, list, 0) as Decision.Act
        assertEquals("films", openFirst.action.ref)

        val backFirst = decide(policy, editor("films", "Film content", dirty = false), 1) as Decision.Act
        assertEquals("ui.back", backFirst.action.kind)

        val openSecond = decide(policy, list, 2) as Decision.Act
        assertEquals("books", openSecond.action.ref)

        val backSecond = decide(policy, editor("books", "Book content", dirty = false), 3) as Decision.Act
        assertEquals("ui.back", backSecond.action.kind)

        val fab = decide(policy, list, 4) as Decision.Act
        assertEquals("fab", fab.action.ref)

        val name = decide(policy, dialog("Title", ".md"), 5) as Decision.Act
        assertEquals("books_films", name.action.text)

        val ok = decide(policy, dialog("books_films", ".md"), 6) as Decision.Act
        assertEquals("ok", ok.action.ref)

        val type = decide(policy, editor("books_films", "", dirty = false), 7) as Decision.Act
        assertEquals("ui.type", type.action.kind)
        assertEquals("Film content\nBook content", type.action.text)

        val save = decide(policy, editor("books_films", "Film content\nBook content", dirty = true), 8)
            as Decision.Act
        assertEquals("save", save.action.ref)

        val done = decide(policy, editor("books_films", "Film content\nBook content", dirty = false), 9)
        assertTrue(done is Decision.Say)
    }

    @Test
    fun `merge note without extension clears the default markdown extension field`() {
        val goal = "Merge the contents of films.md with books.md to a new note named books_films"
        val parsed = MissionParser.parse(app, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("books_films", parsed.variables["new_file_name"])
        assertEquals("", parsed.variables["ext"])

        val policy = AnchorDecisionPolicy(goal, listOf(app))
        val list = home(row("films", "films.md"), row("books", "books.md"))
        assertEquals("films", (decide(policy, list, 0) as Decision.Act).action.ref)
        val backFirst = decide(policy, editor("films", "Film content", dirty = false), 1) as Decision.Act
        assertEquals("ui.back", backFirst.action.kind)
        assertEquals("books", (decide(policy, list, 2) as Decision.Act).action.ref)
        val backSecond = decide(policy, editor("books", "Book content", dirty = false), 3) as Decision.Act
        assertEquals("ui.back", backSecond.action.kind)
        assertEquals("fab", (decide(policy, list, 4) as Decision.Act).action.ref)

        val name = decide(policy, dialog("Title", ".md"), 5) as Decision.Act
        assertEquals("ui.type", name.action.kind)
        assertEquals("books_films", name.action.text)
        assertEquals("name", name.action.ref)

        // The name action expected s2_ready, but with no requested extension the
        // dialog now matches s2_name_set; one observation settles that mismatch.
        val settle = decide(policy, dialog("books_films", ".md"), 6) as Decision.Act
        assertEquals("ui.observe", settle.action.kind)

        val clearExt = decide(policy, dialog("books_films", ".md"), 7) as Decision.Act
        assertEquals("ui.type", clearExt.action.kind)
        assertEquals("", clearExt.action.text)
        assertEquals("ext", clearExt.action.ref)

        // Markor keeps showing the '.md' hint after the field is cleared; the
        // editor leaves focus on the extension field, which identifies ready.
        val ok = decide(policy, dialog("books_films", ".md", focused = "ext"), 8) as Decision.Act
        assertEquals("ui.tap", ok.action.kind)
        assertEquals("ok", ok.action.ref)
    }

    @Test
    fun `move note picks the source folder, destination folder and confirms with SELECT THIS FOLDER`() {
        val policy = AnchorDecisionPolicy(moveNote, listOf(app))
        val root = home(
            row("daily", "DailyNotes"),
            row("work", "WorkProjects"),
        )
        val open = decide(policy, root, 0) as Decision.Act
        assertEquals("daily", open.action.ref)

        val folder = screen(
            node("title", text = "> DailyNotes"),
            node("list", id = pkg + "ui__filesystem_dialog__list"),
            node("fab", id = pkg + "fab_add_new_item", clickable = true),
            row("calm", "calm_river_final.md"),
        )
        val select = decide(policy, folder, 1) as Decision.Act
        assertEquals("ui.longPress", select.action.kind)
        assertEquals("calm", select.action.ref)

        val selection = screen(
            button("rename", "Rename", pkg + "action_rename_selected_item"),
            button("delete", "Delete", pkg + "action_delete_selected_items"),
            button("info", "Details", pkg + "action_info_selected_item"),
            button("fav", "Favourite", pkg + "action_favourite"),
            button("more", "More options"),
        )
        val more = decide(policy, selection, 2) as Decision.Act
        assertEquals("more", more.action.ref)

        val menu = screen(
            node("clip", text = "Clipboard"),
            node("move", text = "Move", clickable = true),
            node("copy", text = "Copy"),
            node("shortcut", text = "Create shortcut"),
            node("share", text = "Share"),
        )
        val move = decide(policy, menu, 3) as Decision.Act
        assertEquals("move", move.action.ref)

        val picker = screen(
            node("title", text = "Move → DailyNotes", id = pkg + "ui__filesystem_dialog__title"),
            node("path", text = "/storage/emulated/0/Documents/markor/DailyNotes"),
            node("up", text = "..", id = pkg + "opoc_filesystem_item__title", clickable = true),
            node("ok", text = "SELECT THIS FOLDER", id = pkg + "ui__filesystem_dialog__button_ok"),
            node("cancel", text = "CANCEL", id = pkg + "ui__filesystem_dialog__button_cancel"),
        )
        val up = decide(policy, picker, 4) as Decision.Act
        assertEquals("up", up.action.ref)

        val parent = screen(
            node("title", text = "Move → markor", id = pkg + "ui__filesystem_dialog__title"),
            node("path", text = "/storage/emulated/0/Documents/markor"),
            node("up", text = "..", id = pkg + "opoc_filesystem_item__title"),
            node(
                "daily",
                id = pkg + "opoc_filesystem_item__root",
                clickable = true,
                children = listOf(
                    node("daily_title", text = "DailyNotes", id = pkg + "opoc_filesystem_item__title"),
                ),
            ),
            node(
                "work",
                id = pkg + "opoc_filesystem_item__root",
                clickable = true,
                children = listOf(
                    node("work_title", text = "WorkProjects", id = pkg + "opoc_filesystem_item__title"),
                ),
            ),
            node("ok", text = "SELECT THIS FOLDER", id = pkg + "ui__filesystem_dialog__button_ok"),
            node("cancel", text = "CANCEL", id = pkg + "ui__filesystem_dialog__button_cancel"),
        )
        val into = decide(policy, parent, 5) as Decision.Act
        assertEquals("work", into.action.ref)

        val destPicker = screen(
            node("title", text = "Move → WorkProjects", id = pkg + "ui__filesystem_dialog__title"),
            node("path", text = "/storage/emulated/0/Documents/markor/WorkProjects"),
            node("up", text = "..", id = pkg + "opoc_filesystem_item__title"),
            node(
                "ok",
                text = "SELECT THIS FOLDER",
                id = pkg + "ui__filesystem_dialog__button_ok",
                clickable = true,
            ),
            node("cancel", text = "CANCEL", id = pkg + "ui__filesystem_dialog__button_cancel"),
        )
        val confirm = decide(policy, destPicker, 6) as Decision.Act
        assertEquals("ui.tap", confirm.action.kind)
        assertEquals("ok", confirm.action.ref)

        val moved = screen(
            node("title", text = "> DailyNotes"),
            node("list", id = pkg + "ui__filesystem_dialog__list"),
            node("fab", id = pkg + "fab_add_new_item"),
        )
        val observe = decide(policy, moved, 7) as Decision.Act
        assertEquals("ui.observe", observe.action.kind)
        val done = decide(policy, moved, 8)
        assertTrue(done is Decision.Say)
    }

    @Test
    fun `move note scrolls a source folder when the target is below the fold instead of finishing`() {
        val policy = AnchorDecisionPolicy(moveNote, listOf(app))
        val root = home(
            row("daily", "DailyNotes"),
            row("work", "WorkProjects"),
        )
        assertEquals("daily", (decide(policy, root, 0) as Decision.Act).action.ref)

        val offscreen = screen(
            node("title", text = "> DailyNotes"),
            node("list", id = pkg + "ui__filesystem_dialog__list"),
            node("fab", id = pkg + "fab_add_new_item", clickable = true),
            fileRow("other", "other.md"),
            fileRow("decoy", "final_calm_river_final.md"),
        )
        val observeAfterOpen = decide(policy, offscreen, 1) as Decision.Act
        assertEquals("ui.observe", observeAfterOpen.action.kind)
        val scroll = decide(policy, offscreen, 2) as Decision.Act
        assertEquals("ui.swipe", scroll.action.kind)
        assertEquals(540, scroll.action.x)
        assertEquals(1800, scroll.action.y)
        assertEquals(540, scroll.action.toX)
        assertEquals(600, scroll.action.toY)

        val visible = screen(
            node("title", text = "> DailyNotes"),
            node("list", id = pkg + "ui__filesystem_dialog__list"),
            node("fab", id = pkg + "fab_add_new_item", clickable = true),
            fileRow("other", "other.md"),
            fileRow("calm", "calm_river_final.md"),
        )
        val observeAfterScroll = decide(policy, visible, 3) as Decision.Act
        assertEquals("ui.observe", observeAfterScroll.action.kind)
        val select = decide(policy, visible, 4) as Decision.Act
        assertEquals("ui.longPress", select.action.kind)
        assertEquals("calm", select.action.ref)
    }

    @Test
    fun `sort dialog checked landmarks choose the Date plus Reverse order state`() {
        fun checked(ref: String, text: String, isChecked: Boolean) = ObservationNode(
            ref = ref,
            type = "android.widget.CheckedTextView",
            text = text,
            checked = isChecked,
        )
        val root = ObservationNode(
            ref = "root",
            type = "root",
            children = listOf(
                ObservationNode(ref = "title", text = "Sort by"),
                checked("name", "Name", false),
                checked("date", "Date", true),
                checked("folder", "Folder first", true),
                checked("reverse", "Reverse order", true),
            ),
        )
        val nodes = ScreenMatcher.flatten(root)
        assertEquals("s_sort_r_date", ScreenMatcher.identify(app.graph, nodes, emptyMap()))
    }

    @Test
    fun `delete note asks approval before confirming`() {
        val policy = AnchorDecisionPolicy(deleteNote, listOf(app))
        val select = decide(policy, home(row("film", "film.md")), 0) as Decision.Act
        assertEquals("ui.longPress", select.action.kind)
        assertEquals("film", select.action.ref)

        val selection = screen(
            button("rename", "Rename", pkg + "action_rename_selected_item"),
            button("delete", "Delete", pkg + "action_delete_selected_items"),
            button("info", "Details", pkg + "action_info_selected_item"),
            button("fav", "Favourite", pkg + "action_favourite"),
            button("more", "More options"),
        )
        val delete = decide(policy, selection, 1) as Decision.Act
        assertEquals("ui.tap", delete.action.kind)
        assertEquals("delete", delete.action.ref)

        val confirm = screen(
            node("title", text = "Confirm Delete"),
            node(
                "message",
                text = "Do you really want to delete this Document?\n\n\nfilm.md",
                id = "android:id/message",
            ),
            button("cancel", "CANCEL", "android:id/button2").copy(text = "CANCEL"),
            button("ok", "OK", "android:id/button1").copy(text = "OK"),
        )
        val ask = decide(policy, confirm, 2)
        assertTrue(ask is Decision.Ask)
        ask as Decision.Ask
        assertTrue(ask.needsApproval)
        assertTrue(ask.answer.contains("Confirm Delete"))
    }

    @Test
    fun `delete all notes selects every remaining note before confirming once`() {
        val policy = AnchorDecisionPolicy("Delete all my notes in Markor.", listOf(app))
        val root = home(
            fileRow("a", "a.md"),
            fileRow("b", "b.md"),
            fileRow("c", "c.md"),
        )
        val first = decide(policy, root, 0) as Decision.Act
        assertEquals("ui.longPress", first.action.kind)
        assertEquals("a", first.action.ref)

        val oneSelected = screen(
            button("fav", "Favourite", pkg + "action_favourite"),
            button("rename", "Rename", pkg + "action_rename_selected_item"),
            button("info", "Details", pkg + "action_info_selected_item"),
            button("delete", "Delete", pkg + "action_delete_selected_items"),
            button("more", "More options"),
            fileRow("a", "a.md", selected = true),
            fileRow("b", "b.md"),
            fileRow("c", "c.md"),
        )
        val second = decide(policy, oneSelected, 1) as Decision.Act
        assertEquals("ui.tap", second.action.kind)
        assertEquals("b", second.action.ref)

        val twoSelected = screen(
            button("delete", "Delete", pkg + "action_delete_selected_items"),
            button("more", "More options"),
            fileRow("a", "a.md", selected = true),
            fileRow("b", "b.md", selected = true),
            fileRow("c", "c.md"),
        )
        val third = decide(policy, twoSelected, 2) as Decision.Act
        assertEquals("ui.tap", third.action.kind)
        assertEquals("c", third.action.ref)

        val allSelected = screen(
            button("delete", "Delete", pkg + "action_delete_selected_items"),
            button("more", "More options"),
            fileRow("a", "a.md", selected = true),
            fileRow("b", "b.md", selected = true),
            fileRow("c", "c.md", selected = true),
        )
        val settle = decide(policy, allSelected, 3) as Decision.Act
        assertEquals("ui.observe", settle.action.kind)
        val delete = decide(policy, allSelected, 4) as Decision.Act
        assertEquals("ui.tap", delete.action.kind)
        assertEquals("delete", delete.action.ref)

        val confirm = screen(
            node("title", text = "Confirm Delete"),
            node(
                "message",
                text = "Do you really want to delete these 3 Documents?\n\n\na.md\nb.md\nc.md",
                id = "android:id/message",
            ),
            button("cancel", "CANCEL", "android:id/button2").copy(text = "CANCEL"),
            button("ok", "OK", "android:id/button1").copy(text = "OK"),
        )
        val ask = decide(policy, confirm, 5)
        assertTrue(ask is Decision.Ask)
        ask as Decision.Ask
        assertTrue(ask.needsApproval)
        assertTrue(ask.answer.contains("Confirm Delete"))
    }

    @Test
    fun `delete all notes with a single note confirms delete directly`() {
        val policy = AnchorDecisionPolicy("Delete all my notes in Markor.", listOf(app))
        val root = home(fileRow("a", "a.md"))
        val first = decide(policy, root, 0) as Decision.Act
        assertEquals("ui.longPress", first.action.kind)
        assertEquals("a", first.action.ref)

        val oneSelected = screen(
            button("fav", "Favourite", pkg + "action_favourite"),
            button("rename", "Rename", pkg + "action_rename_selected_item"),
            button("info", "Details", pkg + "action_info_selected_item"),
            button("delete", "Delete", pkg + "action_delete_selected_items"),
            button("more", "More options"),
            fileRow("a", "a.md", selected = true),
        )
        val settle = decide(policy, oneSelected, 1) as Decision.Act
        assertEquals("ui.observe", settle.action.kind)
        val delete = decide(policy, oneSelected, 2) as Decision.Act
        assertEquals("ui.tap", delete.action.kind)
        assertEquals("delete", delete.action.ref)
    }
}
