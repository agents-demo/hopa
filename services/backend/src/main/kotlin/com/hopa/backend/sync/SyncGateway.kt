package com.hopa.backend.sync

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.protocol.GatewayCodec
import com.hopa.backend.trace.TraceIds
import com.hopa.backend.trace.TraceRecorder
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The gateway side of sync v0 (issue #32 Phase 2): after a push, the sender's
 * other online devices of the same household **and member** hear that a seq
 * exists, so they pull after their own cursor.
 *
 * One frame per push, never one per op: the peer pages everything above its
 * cursor anyway. The frame carries only the seq, never an op or its plaintext.
 * The sender hears nothing, and a member's devices are invisible to the other
 * members' devices. Offline peers get no frame and no push wake in v0; they
 * pull from their cursor when they reconnect or come to the foreground.
 */
class SyncGateway(
    private val registry: DeviceRegistry,
    private val traces: TraceRecorder = TraceRecorder.None,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Tells the sender's other online devices of the same member that [seq] exists. */
    fun changed(sender: DeviceIdentity, seq: Long, traceparent: String? = null) {
        val trace = traceparent ?: TraceIds.newTraceparent()
        val traceId = TraceIds.traceId(trace) ?: TraceIds.traceId(TraceIds.newTraceparent())!!
        traces.span(sender.householdId, traceId, "sync.fanout", sender.deviceId, null) {
            registry.householdSessions(sender.householdId)
                .filter { it.identity.memberId == sender.memberId }
                .filter { it.identity.deviceId != sender.deviceId }
                .forEach { session ->
                    session.outgoing.trySend(
                        GatewayCodec.encode(changedFrame(session.identity.deviceId, seq, trace)),
                    )
                }
        }
    }

    private fun changedFrame(to: String, seq: Long, trace: String): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "sync.changed",
        ts = now(),
        trace = trace,
        to = to,
        body = buildJsonObject {
            put("seq", seq)
        },
    )
}
