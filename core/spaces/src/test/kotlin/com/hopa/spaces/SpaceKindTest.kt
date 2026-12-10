package com.hopa.spaces

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpaceKindTest {
    private val gamePage = """
        <!doctype html><html><body>
        <div>CRATES</div><div>TIME</div><div>BEST</div>
        <button>Start harvest</button><button>Restart</button>
        </body></html>
    """.trimIndent()

    private val toolPage = """
        <!doctype html><html><body>
        <input id="name"><button>Add birthday</button>
        <ul id="people"></ul><label><input type="checkbox"> Remind me</label>
        </body></html>
    """.trimIndent()

    @Test
    fun `templates are games`() {
        assertEquals(SpaceKind.GAME, SpaceKind.of("Tic-Tac-Toe", "tic tac toe"))
        assertEquals(SpaceKind.GAME, SpaceKind.of("Emoji Match", "a memory game"))
    }

    @Test
    fun `game words win over a vague page`() {
        assertEquals(SpaceKind.GAME, SpaceKind.of("Sir Picks A Lot", "tap the right knight"))
    }

    @Test
    fun `a page with a HUD is a game even when the name says nothing`() {
        assertEquals(SpaceKind.GAME, SpaceKind.of("Pardes Picker", "pards picker", gamePage))
    }

    @Test
    fun `a tool page stays a tool`() {
        assertEquals(
            SpaceKind.TOOL,
            SpaceKind.of("Birthday Countdown Tool", "birthday countdown", toolPage),
        )
    }

    @Test
    fun `a tool template is classified as a tool`() {
        assertEquals(SpaceKind.TOOL, SpaceKind.of("Bill Splitter", "split the bill"))
        assertEquals(SpaceKind.TOOL, SpaceKind.of("Quick List", "a shopping list"))
        assertEquals(SpaceKind.GAME, SpaceKind.of("Emoji Match", "a memory game"))
    }

    @Test
    fun `no page and no signals is a tool`() {
        assertEquals(SpaceKind.TOOL, SpaceKind.of("Reminder Bell", "remind me"))
    }
}
