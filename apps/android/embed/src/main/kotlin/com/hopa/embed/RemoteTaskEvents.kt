package com.hopa.embed

import kotlinx.coroutines.CancellationException

/**
 * Publishes remote task state changes to the host's [BackendListener]
 * (003 FR-014, contract `embed-backend-link.md`).
 *
 * Events for one accepted delivery are emitted in a fixed order: `received`,
 * optional `running`, `waiting_approval` for each approval prompt the remote
 * run raises, then one terminal `done`, `failed` or `denied`. The emitter
 * remembers the attempt per task id so a duplicate delivery never re-emits a
 * sequence and a terminal state never fires twice; a retry after a retryable
 * `failed` starts a fresh sequence. Listener calls run on the gateway task's
 * coroutine (never the caller's UI thread requirement is the host's), and a
 * listener exception is swallowed so it cannot break the run or its reply.
 */
class RemoteTaskEvents(
    private val listener: () -> BackendListener?,
    private val senderView: suspend (String) -> DeviceView = { id -> remoteSenderFallbackView(id) },
) {
    private class Track(val from: DeviceView) {
        var terminal: Boolean = false
        var lastState: String = STATE_RECEIVED
    }

    private val lock = Any()
    private val tracks = LinkedHashMap<String, Track>()

    /**
     * Accepts one task for reporting and resolves its sender. Returns the
     * sender view used for the run label and later events. A task id already
     * being handled or already finished is returned without a new `received`.
     */
    suspend fun begin(taskId: String, fromDeviceId: String?): DeviceView {
        val id = taskId.trim()
        if (id.isBlank()) return remoteSenderFallbackView(fromDeviceId.orEmpty())
        val existing = synchronized(lock) { tracks[id] }
        if (existing != null) {
            if (!existing.terminal || existing.lastState != STATE_FAILED) {
                return existing.from
            }
        }
        val resolved = try {
            senderView(fromDeviceId.orEmpty().trim())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            remoteSenderFallbackView(fromDeviceId.orEmpty())
        }
        synchronized(lock) {
            tracks[id] = Track(resolved)
            trimLocked()
        }
        notify(id, resolved, STATE_RECEIVED, null)
        return resolved
    }

    suspend fun running(taskId: String) = update(taskId, STATE_RUNNING, null)

    suspend fun waitingApproval(taskId: String) = update(taskId, STATE_WAITING_APPROVAL, null)

    suspend fun done(taskId: String, summary: String?) = update(taskId, STATE_DONE, summary)

    suspend fun failed(taskId: String, summary: String? = null) = update(taskId, STATE_FAILED, summary)

    suspend fun denied(taskId: String, summary: String? = null) = update(taskId, STATE_DENIED, summary)

    private suspend fun update(taskId: String, state: String, summary: String?) {
        val id = taskId.trim()
        if (id.isBlank()) return
        val from: DeviceView
        synchronized(lock) {
            val track = tracks[id] ?: return
            if (track.terminal) return
            if (state == STATE_RUNNING && track.lastState != STATE_RECEIVED) return
            if (state in TERMINAL_STATES) track.terminal = true
            track.lastState = state
            from = track.from
        }
        notify(id, from, state, summary)
    }

    private fun notify(taskId: String, from: DeviceView, state: String, summary: String?) {
        val active = listener() ?: return
        val clean = summary?.takeIf { it.isNotEmpty() }?.take(MAX_SUMMARY_CHARS)
        // A host listener must never break a run or its backend reply.
        runCatching { active.onRemoteTask(taskId, from, state, clean) }
    }

    private fun trimLocked() {
        while (tracks.size > MAX_TRACKED_TASKS) {
            val oldest = tracks.keys.firstOrNull() ?: break
            tracks.remove(oldest)
        }
    }

    companion object {
        const val MAX_SUMMARY_CHARS = 2_000
        private const val MAX_TRACKED_TASKS = 256

        private const val STATE_RECEIVED = "received"
        private const val STATE_RUNNING = "running"
        private const val STATE_WAITING_APPROVAL = "waiting_approval"
        private const val STATE_DONE = "done"
        private const val STATE_FAILED = "failed"
        private const val STATE_DENIED = "denied"
        private val TERMINAL_STATES = setOf(STATE_DONE, STATE_FAILED, STATE_DENIED)
    }
}

internal const val DIGITALMATE_SERVER = "digitalmate-server"
internal const val DIGITALMATE_SERVER_NAME = "DigitalMate server"
private const val UNKNOWN_PLATFORM = "unknown"

/** The safe sender view used before or when the device list is unavailable. */
internal fun remoteSenderFallbackView(deviceId: String): DeviceView {
    val id = deviceId.trim()
    val server = id.isEmpty() || id == DIGITALMATE_SERVER
    return DeviceView(
        deviceId = id,
        name = if (server) DIGITALMATE_SERVER_NAME else id,
        platform = if (server) DIGITALMATE_SERVER else UNKNOWN_PLATFORM,
        thisDevice = false,
        hasKey = false,
        reachable = false,
    )
}
