package com.hopa.embed.link.remote

import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.FileFields
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.backend.wire.BackendReplies
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.turn.TurnResult
import com.hopa.embed.DeviceView
import com.hopa.embed.RemoteRunContext
import com.hopa.embed.RemoteTaskEvents
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a task the gateway delivered on the surface the person configured, then
 * answers on the socket it arrived on.
 *
 * Ack comes first, always: even a locked, busy or surfaceless phone has to tell
 * the sender the frame arrived before it says anything else. Dedupe comes next,
 * then [taskStarted] brackets the delivery from acceptance through the wait and
 * run, so a background close or wake idle window cannot drop a waiting task.
 * The shared run gate is awaited and claimed for the whole attempt so chat or
 * an overlay cannot start a second loop over the same screen; a delivery that
 * arrives while another run holds the gate waits behind it (003 FR-013), up to
 * [gateWaitTimeoutMs], then answers the old retryable busy refusal. The
 * foreground service starts only after the claim, before the surface is
 * resolved, so the wake socket outlives a slow helper. One deadline covers the
 * resolve and the turn: the whole attempt stays inside the foreground service's
 * short-service window, and a timed-out turn still sends its answer. [gate]
 * keeps two remote deliveries from running at once.
 */
class RemoteTaskRunner(
    private val deviceId: () -> String,
    private val link: () -> BackendLink?,
    private val processed: ProcessedTaskLog,
    private val settings: suspend () -> AppSettings,
    private val contentKey: suspend () -> ByteArray?,
    private val surfaces: suspend (AppSettings) -> ScreenSourceDevice,
    private val screen: (AppSettings) -> RemoteScreenState,
    private val runGate: RunGate,
    private val foreground: () -> Boolean,
    private val startService: () -> Unit,
    private val stopService: () -> Unit,
    private val postApproval: () -> Unit,
    private val releaseSurface: () -> Unit,
    private val run: suspend (RemoteRunRequest) -> TurnResult?,
    private val receiveFile: suspend (FileFields) -> RemoteFileOutcome = {
        RemoteFileOutcome.Failed("E_AGENT", false, "the file could not be received")
    },
    private val taskStarted: () -> Unit = {},
    private val taskFinished: () -> Unit = {},
    private val events: RemoteTaskEvents = RemoteTaskEvents(listener = { null }),
    private val runContext: RemoteRunContext = RemoteRunContext(),
    private val runTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val surfaceTimeoutMs: Long = DEFAULT_SURFACE_TIMEOUT_MS,
    private val gateWaitTimeoutMs: Long = DEFAULT_GATE_WAIT_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val gate = Mutex()

    suspend fun handle(task: BackendEnvelope) {
        val live = link() ?: return
        live.ack(task)
        val id = task.task.orEmpty().trim()
        // A sealed task travels as ciphertext: open it under the group
        // content key. The plaintext `goal` stays for a server-authored
        // `admin.action`. A sealed body that does not open is a schema error,
        // never a fall back to a plaintext goal beside it.
        val sealed = task.body.containsKey("sealed")
        val key = if (sealed) contentKey() else null
        val goal = if (sealed) {
            key?.let { TaskDraft.goalOf(it, task.body) }
        } else {
            TaskDraft.goalOf(NO_KEY, task.body)
        }.orEmpty().trim()
        if (id.isBlank() || goal.isBlank()) {
            val message = if (sealed) OPEN_FAILED else INVALID
            live.send(BackendReplies.error(task, deviceId(), "E_SCHEMA", message, false))
            return
        }
        if (processed.seen(id)) {
            return
        }
        val from = events.begin(id, task.from)
        // Bracket the accepted delivery from acceptance, not just from the
        // claim: while it waits on the gate the session must keep the wake
        // socket open, and every exit (refusal, timeout, cancellation) must
        // balance the bracket.
        taskStarted()
        try {
            // A file handoff rides a sealed body next to the goal: download and
            // save it instead of running a screen turn. A goal-only sealed task
            // has no fileId and runs the normal loop.
            val file = key?.let { TaskDraft.fileOf(it, task.body) }
            if (file != null) {
                handleFile(live, task, id, goal, file)
                return
            }
            handleTurn(live, task, id, goal, from)
        } catch (cancelled: CancellationException) {
            // A cancelled waiter/run leaves no terminal frame; tell the sender
            // so it can retry instead of holding an acked task with no answer.
            withContext(NonCancellable) {
                runCatching {
                    live.send(BackendReplies.error(task, deviceId(), "E_DEVICE", CANCELLED, true))
                }
                runCatching { events.failed(id, CANCELLED) }
            }
            throw cancelled
        } finally {
            taskFinished()
        }
    }

    private suspend fun handleTurn(
        live: BackendLink,
        task: BackendEnvelope,
        id: String,
        goal: String,
        from: DeviceView,
    ) {
        // A chat turn, an overlay or an earlier delivery holds the phone: wait
        // for the shared gate instead of starting a second loop over the same
        // screen or refusing a task the sender already handed over.
        if (!awaitGate(goal)) {
            sendBusy(live, task)
            events.failed(id, GATE_TIMEOUT)
            return
        }
        var claimed = false
        var serviceStarted = false
        try {
            val startedAt = now()
            serviceStarted = true
            // A refused foreground start leaves the run in this coroutine; the
            // deadline below still reports a budget error if it cannot finish.
            runCatching { startService() }
            val current = settings()
            // `auto` may start the hidden helper, wait on it and connect again
            // before the screen answers at all. Without a cap that resolve holds
            // the gate, the busy claim and the wake bracket forever, so every
            // later task would be delivered to a stuck runner.
            val step = try {
                withTimeoutOrNull(surfaceTimeoutMs) { resolve(current) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                live.send(BackendReplies.error(task, deviceId(), "E_DEVICE", NO_SCREEN, true))
                events.failed(id, NO_SCREEN)
                return
            }
            if (step == null) {
                // Nothing answered in time. The id was never claimed here, but
                // releasing it matches the other retryable failures so the
                // resend the message asks for is never blocked by a claim.
                live.send(BackendReplies.error(task, deviceId(), "E_DEVICE", SURFACE_TIMEOUT, true))
                processed.release(id)
                events.failed(id, SURFACE_TIMEOUT)
                return
            }
            val surface = step.surface
            val plan = step.plan
            if (plan is RemoteRunPlan.Refuse) {
                sendRefusal(live, task, plan)
                events.failed(id, plan.message)
                return
            }
            gate.withLock {
                // Claim only an id that actually runs; a refusal must stay
                // retryable under the id the sender was told to resend.
                if (!processed.claim(id)) {
                    return@withLock
                }
                claimed = true
                // Only a task that will actually run asks for consent: an
                // approval is a dialog on HOPA's own screen, and a refusal has
                // nothing to approve. When HOPA is not visible, the
                // notification is the only way to find that dialog again.
                if (!foreground()) {
                    postApproval()
                }
                val budget = RunBudget.remaining(runTimeoutMs, now() - startedAt)
                val failed = try {
                    runTurn(live, task, id, goal, surface, current, budget, from)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    events.failed(id, TURN_FAILED)
                    true
                }
                if (failed) {
                    // The sender may resend this id after a retryable failure.
                    processed.release(id)
                    claimed = false
                }
            }
        } catch (cancelled: CancellationException) {
            // A cancelled run would otherwise keep the claim, and the resend of
            // its id would be skipped as a duplicate.
            if (claimed) {
                withContext(NonCancellable) { processed.release(id) }
            }
            throw cancelled
        } finally {
            if (serviceStarted) {
                stopService()
            }
            releaseSurface()
            runGate.finish()
        }
    }

    /**
     * Resolves the surface for one delivery and plans against what the phone
     * reports. Runs inside the surface timeout, so every suspension here is
     * bounded by the caller's deadline.
     */
    private suspend fun resolve(current: AppSettings): SurfaceStep {
        val surface = surfaces(current)
        // The surface is only a candidate until it answers once; that answer
        // is what names the path in the plan and in the reply.
        try {
            surface.observe()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The surface refused: sourceName stays "fallback" and the
            // planner names the setup step the person has to take.
        }
        val state = screen(current)
        val plan = RemoteRunPlanner.plan(
            surfaceName = surface.sourceName,
            screenPath = current.screenPath,
            screenOn = state.screenOn,
            keyguardLocked = state.keyguardLocked,
            accessibilityOn = state.accessibilityOn,
            accessibilityBound = state.accessibilityBound,
            lastError = surface.lastError,
        )
        return SurfaceStep(surface, plan)
    }

    private suspend fun sendRefusal(
        live: BackendLink,
        task: BackendEnvelope,
        refusal: RemoteRunPlan.Refuse,
    ) {
        live.send(
            BackendReplies.error(
                task,
                deviceId(),
                refusal.code,
                refusal.message,
                refusal.retryable,
            ),
        )
    }

    private suspend fun sendBusy(live: BackendLink, task: BackendEnvelope) {
        live.send(BackendReplies.error(task, deviceId(), "E_DEVICE", GATE_TIMEOUT, true))
    }

    /**
     * One delivered file handoff: claim the phone, download, verify and save the
     * file, then answer. The reply mirrors the screen-turn path: `task.result`
     * on a saved file, `task.error` with the refusal's code otherwise. A hash
     * mismatch and a tampered blob both surface [RemoteFileOutcome.Failed] with
     * `E_FILE_HASH`, so a bad file never reaches storage.
     */
    private suspend fun handleFile(
        live: BackendLink,
        task: BackendEnvelope,
        id: String,
        goal: String,
        file: FileFields,
    ) {
        if (!awaitGate(goal)) {
            sendBusy(live, task)
            events.failed(id, GATE_TIMEOUT)
            return
        }
        var claimed = false
        var serviceStarted = false
        try {
            serviceStarted = true
            runCatching { startService() }
            gate.withLock {
                if (!processed.claim(id)) {
                    return@withLock
                }
                claimed = true
                val outcome = try {
                    receiveFile(file)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    RemoteFileOutcome.Failed("E_DEVICE", true, "the file could not be received")
                }
                when (outcome) {
                    is RemoteFileOutcome.Saved -> {
                        live.send(BackendReplies.result(task, deviceId(), SAVED))
                        events.done(id, SAVED)
                    }

                    is RemoteFileOutcome.Failed -> {
                        live.send(
                            BackendReplies.error(
                                task,
                                deviceId(),
                                outcome.code,
                                outcome.message,
                                outcome.retryable,
                            ),
                        )
                        events.failed(id, outcome.message)
                        if (outcome.retryable) {
                            processed.release(id)
                            claimed = false
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (claimed) {
                withContext(NonCancellable) { processed.release(id) }
            }
            throw cancelled
        } finally {
            if (serviceStarted) {
                stopService()
            }
            runGate.finish()
        }
    }

    /**
     * Waits for the one shared run gate to free, then claims it for this
     * delivery (003 FR-013). The screen is not touched while waiting, and a
     * lost race goes back to waiting rather than starting a second loop. A wait
     * longer than [gateWaitTimeoutMs] gives up so the sender can retry.
     */
    private suspend fun awaitGate(goal: String): Boolean {
        while (true) {
            if (runGate.claim(goal, RunSource.DELIVERY)) {
                return true
            }
            withTimeoutOrNull(gateWaitTimeoutMs) {
                runGate.state.first { !it.busy }
                true
            } ?: return false
        }
    }

    /** Runs the turn and answers; true when the reply was a failure frame. */
    private suspend fun runTurn(
        live: BackendLink,
        task: BackendEnvelope,
        id: String,
        goal: String,
        surface: ScreenSourceDevice,
        current: AppSettings,
        budgetMs: Long,
        from: DeviceView,
    ): Boolean {
        events.running(id)
        // A server-authored `admin.action` answers status-only, so it never
        // posts a progress note that `relay()` would persist.
        if (!task.isAdminAction()) {
            live.send(BackendReplies.progress(task, deviceId(), "Reading the screen"))
        }
        val result = attempt(task, id, goal, surface, current, budgetMs, from)
        return sendResult(live, task, result)
    }

    private suspend fun attempt(
        task: BackendEnvelope,
        id: String,
        goal: String,
        surface: ScreenSourceDevice,
        current: AppSettings,
        budgetMs: Long,
        from: DeviceView,
    ): TurnResult? {
        if (budgetMs <= 0) {
            return null
        }
        val active = RemoteRunContext.Active(
            taskId = id,
            senderName = from.name,
            onWaitingApproval = { events.waitingApproval(id) },
        )
        return try {
            withTimeoutOrNull(budgetMs) {
                runContext.withActive(active) {
                    run(
                        RemoteRunRequest(
                            goal = goal,
                            device = surface,
                            settings = current,
                            runId = "run-$id",
                            traceId = task.trace ?: id,
                            isCancelled = { runGate.isCancelled() },
                            from = from,
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            TurnResult(
                answer = "The run failed.",
                error = HopaError(ErrorCodes.MODEL, "the run failed"),
            )
        }
    }

    /** Sends the outcome; true when it was an error frame. */
    private suspend fun sendResult(
        live: BackendLink,
        task: BackendEnvelope,
        result: TurnResult?,
    ): Boolean {
        val device = deviceId()
        val id = task.task.orEmpty().trim()
        if (result == null) {
            live.send(BackendReplies.error(task, device, "E_BUDGET", TIMEOUT, false))
            events.failed(id, TIMEOUT)
            return true
        }
        val failure = result.error
        if (failure != null) {
            val (code, retryable) = failureFor(failure.code)
            // A server-authored `admin.action` is status-only even on failure:
            // the message is the stable code, never `result.answer` or
            // `failure.message`, which `relay()` would persist as device output.
            val message = if (task.isAdminAction()) code else result.answer.ifBlank { failure.message }.take(200)
            live.send(BackendReplies.error(task, device, code, message, retryable))
            if (failure.code == ErrorCodes.REFUSED) {
                events.denied(id, APPROVAL_REFUSED)
            } else {
                events.failed(id, TURN_FAILED)
            }
            return true
        }
        // A refusal ends the turn without an error code: a no is a decision,
        // not a failure. The records are the evidence that a step was not done.
        if (result.records.any { it.approved == false }) {
            live.send(BackendReplies.error(task, device, "E_POLICY", APPROVAL_REFUSED, false))
            events.denied(id, APPROVAL_REFUSED)
            return true
        }
        // A server-authored `admin.action` is status-only: the answer stays in
        // the run history and notification, never in the reply body `relay()`
        // would persist.
        if (task.isAdminAction()) {
            live.send(BackendReplies.statusOnly(task, device))
        } else {
            live.send(BackendReplies.result(task, device, result.answer))
        }
        events.done(id, result.answer)
        return false
    }

    /** The contract's code and retryability for a failure the loop returned. */
    private fun failureFor(code: String): Pair<String, Boolean> = when (code) {
        ErrorCodes.MODEL -> "E_MODEL" to true
        ErrorCodes.DEVICE -> "E_DEVICE" to true
        ErrorCodes.TIMEOUT -> "E_TIMEOUT" to true
        ErrorCodes.SCHEMA -> "E_SCHEMA" to false
        ErrorCodes.BLOCKED -> "E_BLOCKED" to false
        ErrorCodes.POLICY -> "E_POLICY" to false
        "E_ACTION" -> "E_ACTION" to false
        "E_CAPABILITY" -> "E_CAPABILITY" to false
        "E_BUDGET" -> "E_BUDGET" to false
        ErrorCodes.REFUSED -> "E_POLICY" to false
        ErrorCodes.UNSUPPORTED -> "E_CAPABILITY" to false
        else -> "E_AGENT" to false
    }

    private companion object {
        /**
         * Resolve plus run share this deadline, keeping the whole attempt inside
         * the 180 s short-service cap with room to send the reply.
         */
        const val DEFAULT_TIMEOUT_MS = 170_000L

        /**
         * How long resolving the surface may take. The `auto` path starts the
         * hidden helper and reconnects before the screen is even reached, so a
         * cold helper needs room; 25 s covers that while leaving 145 s to run.
         */
        const val DEFAULT_SURFACE_TIMEOUT_MS = 25_000L

        /**
         * How long a delivery may wait behind another holder of the shared
         * gate. It matches the embedded turn deadline so a chat turn or
         * overlay can finish first; past that the sender gets the old
         * retryable busy refusal instead of an unbounded wait.
         */
        const val DEFAULT_GATE_WAIT_TIMEOUT_MS = 180_000L

        const val INVALID = "the task needs an id and a goal"
        const val OPEN_FAILED = "the task could not be opened"
        const val SAVED = "Saved the file."
        const val TIMEOUT = "the run did not finish in time"
        const val SURFACE_TIMEOUT = "the screen did not answer in time; send it again"
        const val APPROVAL_REFUSED = "a step needed your approval and was refused"
        const val GATE_TIMEOUT = "the phone is busy with another task; send it again in a moment"
        const val CANCELLED = "the task was stopped; send it again"
        const val TURN_FAILED = "The task failed."
        const val NO_SCREEN =
            "I cannot reach your apps: open Running apps, turn on screen access, " +
                "start the hidden screen, or pair your computer."

        /**
         * [TaskDraft.goalOf] needs a key only to open a sealed body; a plaintext
         * read never touches it, so an unpaired phone still runs one.
         */
        val NO_KEY = ByteArray(0)
    }

    /** The surface that will run, with the plan the planner made for it. */
    private class SurfaceStep(
        val surface: ScreenSourceDevice,
        val plan: RemoteRunPlan,
    )
}

/** A server-authored console action, answered status-only so no answer text is relayed. */
private fun BackendEnvelope.isAdminAction(): Boolean = type == "admin.action"
