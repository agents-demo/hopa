package com.hopa.sidecar.protocol

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The builders and the committed goldens are one contract.
 *
 * The schema says what a frame family may contain; these frames say what the
 * current build actually emits. A field that moves, a family that is renamed
 * or a required value that disappears fails here before the host sees it.
 */
class ProtocolGoldenTest {
    private val golden: List<JsonObject> = File(GOLDEN)
        .readLines()
        .filter { it.isNotBlank() }
        .map { Json.parseToJsonElement(it) as JsonObject }

    @Test
    fun the_builders_match_the_committed_golden_frames() {
        val built = listOf(
            Protocol.ready(),
            Protocol.log("ready"),
            Protocol.configured("r-1", bridge = false, model = "on-device"),
            Protocol.session("t", "r"),
            Protocol.deviceRequest("d-1", "observe") {},
            Protocol.browserRequest("b-1", "open") {},
            Protocol.taskRefused("t-1", "task.start", "unsupported"),
            Protocol.backendPair("pair-1", accepted = true),
            Protocol.turnEnd("r-1", "c-1", "T", "A", emptyList(), chainOk = true),
            Protocol.chatChanged("c-1"),
            Protocol.taskSent("r-1", "t-1"),
            Protocol.devicesList("d-1", emptyList()),
            Protocol.devicesError("d-2", "E_AUTH"),
            Protocol.boardState(
                "b-1",
                kotlinx.serialization.json.Json.parseToJsonElement(
                    "{\"page\":\"group\",\"memberId\":\"m-1\",\"today\":\"2026-11-29\",\"timezone\":\"Asia/Jerusalem\"," +
                        "\"scopes\":[\"shared\"],\"updateRequired\":false,\"keptAside\":[],\"pending\":0,\"members\":[],\"items\":[]}",
                ) as JsonObject,
            ),
            Protocol.boardProposed("b-2", "op-1"),
            Protocol.boardMembers("b-3", "m-1", kotlinx.serialization.json.JsonArray(emptyList())),
            Protocol.boardKeys(
                "b-4",
                com.hopa.sidecar.board.KeyStatus("held", 1, "0000 0000 0000 0000 0000 0000 0000 0000", emptyList(), emptyList(), null),
            ),
            Protocol.boardChanged(mapOf("shared" to 3L), updateRequired = false),
            Protocol.boardDropped("op-1", "stale"),
            Protocol.boardError("b-5", "board.propose", "stale", "the board refused the change"),
            Protocol.alertShow(
                com.hopa.sidecar.board.BoardAlert(
                    "i-1:2026-11-29.confirm:a1", "T", "B", "i-1", "shared", urgent = true, actions = listOf("confirm", "done", "snooze"),
                ),
            ),
            Protocol.alertCancel("i-1:2026-11-29.confirm:a1"),
            Protocol.alertAnswered("b-6", "op-2"),
            Protocol.secretPut("private", "device-1", 1, "AAAA"),
        )

        assertEquals(golden.size, built.size, "the golden file has a different frame count")
        built.zip(golden).forEachIndexed { index, (actual, expected) ->
            assertEquals(expected, actual, "frame $index (${actual["type"]}) drifted from the golden")
        }
    }

    @Test
    fun every_golden_frame_has_a_type() {
        assertTrue(golden.all { it["type"] != null }, "a golden frame has no type")
        assertTrue(
            golden.map { it["type"].toString() }.toSet().size == golden.size,
            "the golden file repeats a family",
        )
    }

    private companion object {
        /** From `apps/windows/sidecar` (the test task's working directory). */
        const val GOLDEN = "../../../spec/protocol/golden.ndjson"
    }
}
