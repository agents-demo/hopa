package com.hopa.sidecar.board

import com.hopa.board.board.BoardJson
import com.hopa.board.reminders.QuietHours
import com.hopa.board.time.BoardClock
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** W1.6: alerts fire once, are withdrawn when answered elsewhere, survive a restart, and wait out quiet hours. */
class AlertClockTest {
    @TempDir
    lateinit var dir: Path

    private val key = BoardRig.HOUSEHOLD_KEY
    private val memberBPhone = "device-b-phone"

    private class Sink : AlertSink {
        val shown = mutableListOf<BoardAlert>()
        val cancelled = mutableListOf<String>()

        override fun show(alert: BoardAlert) {
            shown += alert
        }

        override fun cancel(key: String) {
            cancelled += key
        }
    }

    private fun at(iso: String) = BoardClock.millis(iso)

    private fun event(opId: String, id: String, start: String, end: String, importance: String): JsonObject = buildJsonObject {
        put("v", 1)
        put("kind", "create")
        put("opId", opId)
        put("at", "2026-11-29T12:00:00.000Z")
        put(
            "item",
            buildJsonObject {
                put("id", id)
                put("type", "event")
                put("title", "Pickup")
                put("start", start)
                put("end", end)
                put("importance", importance)
                put("forMemberIds", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(BoardKit.OTHER)) })
            },
        )
    }

    private fun assign(opId: String, itemId: String, owner: String) = JsonObject(
        BoardKit.onItem("assign", opId, itemId, 1, at = "2026-11-29T13:00:00.000Z") +
            ("ownerId" to kotlinx.serialization.json.JsonPrimitive(owner)),
    )

    /** Scene 1's board: the holder's phone assigns a critical pickup at 14:30 to member B at 13:00. */
    private fun scene(pcMember: String): FakeBoardServer {
        val server = BoardRig.server(pcMember)
        server.devices += FakeBoardServer.Device(memberBPhone, BoardKit.OTHER)
        server.appendOp(BoardKit.PHONE, "shared", event("op-1", "pickup", "2026-11-29T14:30:00.000Z", "2026-11-29T15:00:00.000Z", "critical"), key)
        server.appendOp(BoardKit.PHONE, "shared", assign("op-2", "pickup", BoardKit.OTHER), key)
        return server
    }

    @Test
    fun `an alert fires once, and a newer attempt replaces the older toast`() = runBlocking {
        val rig = BoardRig(scene(BoardKit.OTHER), dir, now = at("2026-11-29T13:30:00.000Z"))
        val sink = Sink()
        val clock = AlertClock(rig.host, sink)
        rig.host.sync()

        assertEquals(listOf("pickup:2026-11-29.confirm:a1"), clock.tick().first)
        assertEquals(emptyList<String>(), clock.tick().first, "shown once")
        val alert = sink.shown.single()
        assertEquals("Pickup", alert.title)
        assertTrue(alert.urgent)
        assertEquals(listOf("confirm", "done", "snooze"), alert.actions)

        rig.now = at("2026-11-29T13:40:00.000Z")
        val (shown, cancelled) = clock.tick()
        assertEquals(listOf("pickup:2026-11-29.confirm:a2"), shown)
        assertEquals(listOf("pickup:2026-11-29.confirm:a1"), cancelled)

        // The next attempt cancels only the toast it replaces, and a2 is not shown again.
        rig.now = at("2026-11-29T13:50:00.000Z")
        assertEquals(listOf("pickup:2026-11-29.confirm:a3") to listOf("pickup:2026-11-29.confirm:a2"), clock.tick())
        assertEquals(emptyList<String>() to emptyList<String>(), clock.tick())
    }

    @Test
    fun `an answer on another device withdraws the alert by its key`() = runBlocking {
        val server = scene(BoardKit.OTHER)
        val rig = BoardRig(server, dir, now = at("2026-11-29T13:30:00.000Z"))
        val sink = Sink()
        val clock = AlertClock(rig.host, sink)
        rig.host.sync()
        clock.tick()

        // Member B confirms on their phone.
        server.appendOp(memberBPhone, "shared", BoardKit.onItem("confirm", "op-3", "pickup", 2, at = "2026-11-29T13:31:00.000Z"), key)
        rig.now = at("2026-11-29T13:32:00.000Z")
        rig.host.sync()
        val (shown, cancelled) = clock.tick()

        assertEquals(emptyList<String>(), shown)
        assertEquals(listOf("pickup:2026-11-29.confirm:a1"), cancelled)
        // Nothing more for this ask, even at the next attempt's time.
        rig.now = at("2026-11-29T13:45:00.000Z")
        assertEquals(emptyList<String>(), clock.tick().first)
    }

    @Test
    fun `nobody answers, so the holder's device gets the escalation`() = runBlocking {
        val rig = BoardRig(scene(BoardKit.HOLDER), dir, now = at("2026-11-29T13:50:00.000Z"))
        val sink = Sink()
        val clock = AlertClock(rig.host, sink)
        rig.host.sync()
        assertEquals(emptyList<String>(), clock.tick().first, "the attempts go to member B, not here")

        rig.now = at("2026-11-29T14:00:00.000Z")
        assertEquals(listOf("pickup:2026-11-29.confirm:e1"), clock.tick().first)
        assertEquals(emptyList<String>(), sink.shown.single().actions)
    }

    @Test
    fun `a restart neither repeats nor loses an alert`() = runBlocking {
        val server = scene(BoardKit.OTHER)
        val first = BoardRig(server, dir, now = at("2026-11-29T13:30:00.000Z"))
        first.host.sync()
        AlertClock(first.host, Sink()).tick()

        val again = BoardRig(server, dir, now = at("2026-11-29T13:35:00.000Z"))
        again.host.sync()
        val sink = Sink()
        val clock = AlertClock(again.host, sink)
        assertEquals(emptyList<String>(), clock.tick().first, "a1 was shown before the restart")

        // While HOPA was closed a2 came due: it is shown once on the next tick.
        again.now = at("2026-11-29T13:41:00.000Z")
        assertEquals(listOf("pickup:2026-11-29.confirm:a2"), clock.tick().first)
    }

    @Test
    fun `quiet hours hold a timed alert until they end, an urgent one goes at once`() = runBlocking {
        val server = BoardRig.server(BoardKit.OTHER)
        server.devices += FakeBoardServer.Device(memberBPhone, BoardKit.OTHER)
        // A normal event B confirmed: one timed heads-up before it starts.
        server.appendOp(BoardKit.PHONE, "shared", event("op-1", "swim", "2026-11-29T20:30:00.000Z", "2026-11-29T21:30:00.000Z", "normal"), key)
        server.appendOp(BoardKit.PHONE, "shared", assign("op-2", "swim", BoardKit.OTHER), key)
        server.appendOp(memberBPhone, "shared", BoardKit.onItem("confirm", "op-3", "swim", 2, at = "2026-11-29T13:05:00.000Z"), key)
        val rig = BoardRig(server, dir, now = at("2026-11-29T20:00:00.000Z"))
        rig.host.sync()
        // 22:00 local in Jerusalem is 20:00 UTC: quiet from 21:00 to 23:00 local.
        rig.host.withBoard(save = true) { _, local -> local.quietHours = QuietHours("21:00", "23:00") }
        val sink = Sink()
        val clock = AlertClock(rig.host, sink)

        assertEquals(emptyList<String>(), clock.tick().first, "held by quiet hours")
        rig.now = at("2026-11-29T21:00:00.000Z") // 23:00 local: quiet hours over
        assertEquals(listOf("swim:2026-11-29.heads-up:a1"), clock.tick().first)
        assertEquals(false, sink.shown.single().urgent)
    }

    @Test
    fun `a toast answer is a board op, and snooze stays on this device`() = runBlocking {
        val server = scene(BoardKit.OTHER)
        val rig = BoardRig(server, dir, now = at("2026-11-29T13:30:00.000Z"))
        val sink = Sink()
        val clock = AlertClock(rig.host, sink)
        rig.host.sync()
        clock.tick()

        rig.now = at("2026-11-29T13:31:00.000Z")
        clock.answer("pickup:2026-11-29.confirm:a1", AlertClock.SNOOZE)
        assertEquals(listOf("pickup:2026-11-29.confirm:a1"), sink.cancelled)
        assertTrue(server.ops.size == 2, "a snooze is not a board op")
        rig.now = at("2026-11-29T13:35:00.000Z")
        assertEquals(emptyList<String>(), clock.tick().first, "snoozed: no attempt for ten minutes")
        rig.now = at("2026-11-29T13:41:00.000Z")
        assertEquals(listOf("pickup:2026-11-29.confirm:s"), clock.tick().first, "then one more alert")

        val result = clock.answer("pickup:2026-11-29.confirm:a1", "confirm")
        assertTrue(result is ProposeResult.Queued)
        rig.host.sync()
        val confirm = server.ops.last()
        assertEquals(BoardKit.PC, confirm.device)
        val owner = rig.items().single().ownership
        assertTrue(BoardJson.json.encodeToString(com.hopa.board.model.Ownership.serializer(), owner).contains("\"confirmed\":true"))
    }
}
