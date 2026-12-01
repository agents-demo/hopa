package com.hopa.sidecar.board

import com.hopa.board.model.Group
import com.hopa.board.model.Member
import com.hopa.board.model.Permissions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A two-member group and op builders shared by the board tests. No real content. */
internal object BoardKit {
    const val HOUSEHOLD = "hh-1"
    const val HOLDER = "member-a"
    const val OTHER = "member-b"
    const val PC = "device-pc"
    const val PHONE = "device-phone"
    const val ZONE = "Asia/Jerusalem"

    val group = Group(
        id = HOUSEHOLD,
        name = "",
        timezone = ZONE,
        members = listOf(
            Member(HOLDER, "A", permissions = listOf(Permissions.BOARD_PRIVATE), hasAccount = true),
            Member(OTHER, "B", permissions = emptyList(), hasAccount = true),
        ),
    )

    fun create(opId: String, itemId: String, title: String = "Task", at: String = "2026-11-29T08:00:00.000Z"): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("kind", "create")
            put("opId", opId)
            put("at", at)
            put(
                "item",
                buildJsonObject {
                    put("id", itemId)
                    put("type", "task")
                    put("title", title)
                },
            )
        }

    /** A create body as the host sends it: no `opId`, no `at` (the sidecar mints them, D10). */
    fun createBody(itemId: String, title: String = "Task"): JsonObject = buildJsonObject {
        put("v", 1)
        put("kind", "create")
        put(
            "item",
            buildJsonObject {
                put("id", itemId)
                put("type", "task")
                put("title", title)
            },
        )
    }

    fun onItem(kind: String, opId: String, itemId: String, version: Int, at: String = "2026-11-29T08:05:00.000Z"): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("kind", kind)
            put("opId", opId)
            put("at", at)
            put("itemId", itemId)
            put("version", version)
        }
}
