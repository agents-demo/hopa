package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Retro Music prompt shapes and the split Songs/playlist/queue navigation on the shipped graph. */
class RetroMusicPolicyTest {
    private val app = AnchorCatalog.load(listOf("retro_music")).single()
    private val pkg = "code.name.monkey.retromusic"

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = pkg,
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun node(
        ref: String,
        text: String = "",
        desc: String = "",
        id: String = "",
        clickable: Boolean = false,
        bounds: List<Int>? = null,
    ) = ObservationNode(
        ref = ref,
        type = "android.widget.TextView",
        text = text,
        description = desc,
        id = if (id.isBlank()) "" else if (id.contains(':')) id else "$pkg:id/$id",
        clickable = clickable,
        bounds = bounds,
    )

    private fun home() = screen(
        node("nav", id = "navigationView"),
        node("history", id = "history"),
        node("shuffle", id = "actionShuffle"),
        node("tab_songs", desc = "Songs", id = "action_song", clickable = true),
    )

    private fun songs(vararg titles: String) = screen(
        node("recycler", id = "recycler_view"),
        node("tab_songs", desc = "Songs", id = "action_song", clickable = true),
        *titles.mapIndexed { i, title ->
            ObservationNode(
                ref = "row$i",
                type = "android.widget.LinearLayout",
                clickable = true,
                children = listOf(
                    node("row${i}_title", text = title, id = "title", bounds = listOf(0, 0, 800, 120)),
                    node("row${i}_menu", id = "menu", clickable = true, bounds = listOf(900, 0, 1040, 120)),
                ),
            )
        }.toTypedArray(),
    )

    private fun decide(goal: String, observation: Observation): Decision = runBlocking {
        AnchorDecisionPolicy(goal, listOf(app)).decide(
            DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0),
        ).decision
    }

    @Test
    fun `all AndroidWorld Retro prompt shapes parse with their mission kinds`() {
        val cases = mapOf(
            "Add the following songs, in order, Chasing Shadows, Lost in the Echo to my playing queue in Retro music." to "add_queue_2",
            "Create a playlist in Retro Music titled \"Blues Break 567\" with the following songs, in order: Chasing Shadows, Lost in the Echo, Twilight Calling" to "create_playlist_3",
            "Create a playlist in Retro Music titled \"Blues Break 567\" with the following songs, in order: Chasing Shadows, Lost in the Echo, Twilight Calling. Then export the playlist to the Downloads directory on the device." to "save_playlist_3",
            "Create a playlist in Retro Music titled \"Reggae Rhythms 51\" with a duration between 45 and 50 minutes using the provided songs." to "playlist_duration",
        )
        for ((goal, kind) in cases) {
            val parsed = MissionParser.parse(app, goal)
            assertEquals("OK", parsed.status, "$goal: ${parsed.reason}")
            assertEquals(kind, parsed.kind, goal)
        }
        assertEquals("NEEDS_MODEL", MissionParser.parse(app, "Add one song to my playing queue in Retro music.").status)
    }

    @Test
    fun `create playlist opens Songs then the requested song menu`() {
        val goal = "Create a playlist in Retro Music titled \"Chill\" with the following songs, in order: Chasing Shadows, Lost in the Echo"
        val openSongs = decide(goal, home()) as Decision.Act
        assertEquals("ui.tap", openSongs.action.kind)
        assertEquals("tab_songs", openSongs.action.ref)

        val policy = AnchorDecisionPolicy(goal, listOf(app))
        val open = runBlocking {
            policy.decide(DecisionInput(context = TurnContext(goal = goal), observation = songs("Chasing Shadows", "Lost in the Echo"), step = 0)).decision
        } as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals(970, open.action.x)
        assertEquals(60, open.action.y)
    }
}
