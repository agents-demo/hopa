package com.hopa.app.link.sync

import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A `thread.upsert` payload; an absent title means "no title change". */
internal fun threadPayload(title: String?, deletedAt: Long, clientAt: Long): JsonObject =
    HopaJson.element.parseToJsonElement(
        buildString {
            append("{")
            if (title != null) append("\"title\":\"$title\",")
            append("\"deletedAt\":$deletedAt,\"clientAt\":$clientAt}")
        },
    ).jsonObject
