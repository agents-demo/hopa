package com.hopa.sidecar.protocol

import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.wire.Action
import com.hopa.sidecar.backend.GatewayStatus
import com.hopa.sidecar.capabilities.CapabilitiesSummary
import com.hopa.sidecar.protocol.Protocol.text
import com.hopa.sidecar.store.HandoffTask
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Every sidecar family has one stable envelope: a type, and an id when the
 * host is waiting for a reply. The payload-specific tests live next to each
 * family; this test is the map that catches a renamed or unaddressed family.
 */
class ProtocolFamilyTest {
    @Test
    fun every_family_has_a_stable_type_and_id() {
        val cases = linkedMapOf<String, JsonObject>(
            "ready" to Protocol.ready(),
            "log" to Protocol.log("hello"),
            "session" to Protocol.session("token", "refresh"),
            "backend.pair" to Protocol.backendPair("pair-1", accepted = true),
            "chat.changed" to Protocol.chatChanged("c-1"),
            "backend.status" to Protocol.backendStatus(
                id = "status-1",
                status = GatewayStatus(
                    paired = true,
                    deviceId = "d1",
                    householdId = "h1",
                    online = true,
                    phoneOnline = true,
                    phoneDeviceId = "phone-1",
                ),
            ),
            "configured" to Protocol.configured("c-1", false, "openai"),
            "turn.end" to Protocol.turnEnd(
                id = "t-1",
                conversationId = "c-1",
                title = "Title",
                answer = "Answer",
                steps = emptyList(),
                chainOk = true,
            ),
            "task.start" to Protocol.task("task-1", HandoffTask("h-1", "goal", "queued")),
            "task.list" to Protocol.taskList("task-1", emptyList()),
            "task.error" to Protocol.taskError("task-1", "task.start", "E_SCHEMA", "bad"),
            "approval.request" to Protocol.approvalRequest(
                "a-1",
                ApprovalRequest(
                    title = "Pay?",
                    body = "body",
                    amount = "10",
                    merchant = "shop",
                    consequence = "money",
                    isPayment = true,
                    action = Action(kind = "payment.pay"),
                ),
            ),
            "conversations.list" to Protocol.conversationList("c-1", emptyList()),
            "conversation.history" to Protocol.conversationOpened("c-1", null),
            "conversation.deleted" to Protocol.conversationDeleted("c-1", true),
            "conversation.export" to Protocol.conversationExported("c-1", null),
            "file.attached" to Protocol.fileAttached("f-1", null, "no file"),
            "file.removed" to Protocol.fileRemoved("f-1", true),
            "capabilities.summary" to Protocol.capabilities(
                "cap-1",
                CapabilitiesSummary(
                    platform = "windows",
                    profile = "everyday",
                    modelProvider = "openai",
                    modelName = "model",
                    modelReady = true,
                    bridge = false,
                    gatewayPaired = false,
                    phoneOnline = false,
                    memory = 0,
                    skills = 0,
                    recipes = 0,
                    runs = 0,
                    windowsApps = 0,
                ),
            ),
            "device.request" to Protocol.deviceRequest("d-1", "observe") {},
            "browser.request" to Protocol.browserRequest("b-1", "read") {},
            "task.send" to Protocol.taskSent("r-1", "t-1"),
            "devices.list" to Protocol.devicesList("d-1", emptyList()),
            "board.state" to Protocol.boardState("bs-1", JsonObject(emptyMap())),
            "board.proposed" to Protocol.boardProposed("bp-1", "op-1"),
            "board.members" to Protocol.boardMembers("bm-1", null, kotlinx.serialization.json.JsonArray(emptyList())),
            "board.keys" to Protocol.boardKeys(
                "bk-1",
                com.hopa.sidecar.board.KeyStatus("not_holder", null, "f", emptyList(), emptyList(), null),
            ),
            "board.changed" to Protocol.boardChanged(emptyMap(), updateRequired = false),
            "board.dropped" to Protocol.boardDropped("op-1", "stale"),
            "board.error" to Protocol.boardError("be-1", "board.state", "not_ready", "not yet"),
            "alert.show" to Protocol.alertShow(
                com.hopa.sidecar.board.BoardAlert("k", "t", "b", "i", "shared", urgent = false, actions = emptyList()),
            ),
            "alert.cancel" to Protocol.alertCancel("k"),
            "alert.answered" to Protocol.alertAnswered("aa-1", null),
            "secret.put" to Protocol.secretPut("private", "device-1", 1, "AAAA"),
        )

        val withoutId = setOf(
            "ready", "log", "session", "chat.changed",
            // Board events: no request is waiting for them.
            "board.changed", "board.dropped", "alert.show", "alert.cancel", "secret.put",
        )
        for ((type, message) in cases) {
            assertEquals(type, message.text("type"), "$type envelope changed")
            if (type !in withoutId) {
                assertTrue(message.text("id").isNotBlank(), "$type lost its reply id")
            }
        }
    }
}
