package com.hopa.awbridge

import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * Mode B DevicePort forwarding every action to the AndroidWorld Python harness
 * over stdin/stdout JSON-RPC.
 *
 * Also caches the last raw screenshot bytes per observation so the in-process
 * JNI `LlamaVlmEngine` receives raw bytes lazily (zero HTTP, zero redundant capture).
 */
class RpcDevice(private val rpc: RpcChannel) : DevicePort {
    private var last: Observation? = null
    private var lastShotObsId: String? = null
    private var lastShotBytes: ByteArray? = null

    var observeCount: Int = 0
        private set
    var screenshotCount: Int = 0
        private set

    override suspend fun observe(): Observation {
        val r = rpc.call("device.observe")
        observeCount++
        val tree = rpc.json.decodeFromJsonElement(ObservationNode.serializer(), r["tree"] as JsonObject)
        val obs = Observation(
            id = "aw-obs-$observeCount",
            timestamp = System.currentTimeMillis(),
            screenSize = ScreenSize(r["width"]!!.jsonPrimitive.int, r["height"]!!.jsonPrimitive.int),
            focus = r["focus"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            text = r["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            tree = tree,
            app = r["app"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
        last = obs
        lastShotObsId = null
        lastShotBytes = null
        return obs
    }

    private fun find(node: ObservationNode, ref: String): ObservationNode? {
        if (node.ref == ref) return node
        for (c in node.children) find(c, ref)?.let { return it }
        return null
    }

    private fun point(ref: String?, x: Int?, y: Int?): Pair<Int?, Int?> {
        if (x != null && y != null) return x to y
        val b = ref?.let { r -> last?.tree?.let { find(it, r) } }?.bounds
        if (b != null && b.size == 4) return (b[0] + b[2]) / 2 to (b[1] + b[3]) / 2
        return null to null
    }

    private fun xy(ref: String?, x: Int?, y: Int?) = buildJsonObject {
        put("ref", ref?.let { JsonPrimitive(it) } ?: JsonNull)
        val p = point(ref, x, y)
        put("x", p.first?.let { JsonPrimitive(it) } ?: JsonNull)
        put("y", p.second?.let { JsonPrimitive(it) } ?: JsonNull)
    }

    override suspend fun tap(ref: String?, x: Int?, y: Int?) {
        rpc.call("device.tap", xy(ref, x, y))
    }

    override suspend fun doubleTap(ref: String?, x: Int?, y: Int?) {
        rpc.call("device.double_tap", xy(ref, x, y))
    }

    override suspend fun longPress(ref: String?, x: Int?, y: Int?) {
        rpc.call("device.long_press", xy(ref, x, y))
    }

    override suspend fun type(text: String, ref: String?) {
        val p = point(ref, null, null)
        rpc.call("device.type", buildJsonObject {
            put("text", text)
            put("ref", ref?.let { JsonPrimitive(it) } ?: JsonNull)
            put("x", p.first?.let { JsonPrimitive(it) } ?: JsonNull)
            put("y", p.second?.let { JsonPrimitive(it) } ?: JsonNull)
        })
    }

    override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) {
        rpc.call("device.swipe", buildJsonObject {
            put("x1", fromX); put("y1", fromY); put("x2", toX); put("y2", toY)
        })
    }

    override suspend fun pressBack() {
        rpc.call("device.back")
    }

    override suspend fun pressHome() {
        rpc.call("device.home")
    }

    override suspend fun launch(packageName: String) {
        rpc.call("device.launch", buildJsonObject { put("app", packageName) })
    }

    override suspend fun stop(packageName: String) {
        rpc.call("device.stop", buildJsonObject { put("app", packageName) })
    }

    override suspend fun foreground(): String =
        rpc.call("device.foreground")["app"]?.jsonPrimitive?.contentOrNull.orEmpty()

    override suspend fun screenshot(): ByteArray? {
        val currentId = last?.id
        if (currentId != null && currentId == lastShotObsId) return lastShotBytes
        val r = runCatching { rpc.call("device.screenshot") }.getOrNull() ?: return null
        val b64 = r["b64"]?.jsonPrimitive?.contentOrNull
            ?: r["png_b64"]?.jsonPrimitive?.contentOrNull
            ?: r["jpeg_b64"]?.jsonPrimitive?.contentOrNull
            ?: return null
        if (b64.isBlank()) return null
        val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
        screenshotCount++
        lastShotObsId = currentId
        lastShotBytes = bytes
        return bytes
    }

    override suspend fun screenshotForVision(): ByteArray? = screenshot()

    override suspend fun apps(): List<InstalledApp> =
        (rpc.call("device.apps")["apps"] as? JsonArray ?: JsonArray(emptyList())).map {
            val o = it.jsonObject
            InstalledApp(o["package"]!!.jsonPrimitive.content, o["label"]!!.jsonPrimitive.content)
        }
}
