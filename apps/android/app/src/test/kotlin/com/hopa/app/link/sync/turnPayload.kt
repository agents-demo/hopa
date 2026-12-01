package com.hopa.app.link.sync

import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** The `turn.append` payload the engine expects. */
internal fun turnPayload(role: String, text: String, at: Long): JsonObject =
    HopaJson.element.parseToJsonElement(
        """{"role":"$role","text":"$text","at":$at}""",
    ).jsonObject
