package com.hopa.embed

import com.hopa.approval.UiApprovalGateway
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The one-turn run gate and per-turn event log behind [EmbeddedRunService].
 *
 * It is deliberately free of Android service types so JVM tests drive the same
 * queue, approvals, stop and replay path. [dispatch] puts callbacks on the main
 * thread in production; the run gate and payment gate are never bypassed here.
 */
internal class EmbeddedTurnHost(
    private val scope: CoroutineScope,
    private val dispatch: (() -> Unit) -> Unit,
    private val modelState: () -> ModelState,
    private val screenAccess: () -> Boolean,
    private val nowMillis: () -> Long,
    gateway: UiApprovalGateway,
    private val executor: EmbeddedTurnExecutor,
    private val runGate: RunGate,
) {
    private sealed interface Event {
        data class Progress(val line: String) : Event

        data class Approval(val view: ApprovalView) : Event

        data class ApprovalClosed(val requestId: String, val outcome: String) : Event

        data class Done(val summary: TurnSummary) : Event
    }

    private class Attachment(val listener: TurnListener) {
        var delivered: Int = 0
    }

    private class TurnRecord(val turnId: String, val goal: String) {
        val events = mutableListOf<Event>()
        val attachments = mutableListOf<Attachment>()
        val doneListeners: MutableSet<TurnListener> =
            Collections.newSetFromMap(WeakHashMap())

        @Volatile
        var cancelled: Boolean = false
        var done: Boolean = false
        var job: Job? = null
    }

    private val lock = Any()
    private val turns = LinkedHashMap<String, TurnRecord>()
    private val finished = ArrayDeque<String>()
    private val queue = ArrayDeque<String>()
    private val idleListeners = mutableListOf<() -> Unit>()
    private var activeTurnId: String? = null
    private var gateOwnerTurnId: String? = null
    private var workerRunning = false
    private var idleNotified = true

    private val bridge = ApprovalBridge(
        gateway = gateway,
        scope = scope,
        nowMillis = nowMillis,
        currentTurnId = { synchronized(lock) { activeTurnId } },
        onOpen = ::approvalOpened,
        onClosed = ::approvalClosed,
    )

    init {
        bridge.start()
        scope.launch {
            runGate.state.collect { refreshBusy() }
        }
    }

    /** Busy while a turn is active or queued, or while an overlay/delivery holds the shared gate. */
    val isBusy: Boolean
        get() = synchronized(lock) {
            activeTurnId != null || queue.isNotEmpty()
        } || runGate.state.value.busy

    fun addIdleListener(listener: () -> Unit) {
        synchronized(lock) {
            if (idleListeners.none { it === listener }) idleListeners += listener
        }
    }

    fun removeIdleListener(listener: () -> Unit) {
        synchronized(lock) { idleListeners.removeAll { it === listener } }
    }

    fun startTurn(turnId: String, goal: String, listener: TurnListener) {
        try {
            synchronized(lock) {
                if (turns.containsKey(turnId)) {
                    val summary = TurnOutcomeMapper.failed(turnId)
                    schedule { runCatching { listener.onDone(turnId, summary) } }
                    return
                }
                val record = TurnRecord(turnId, goal)
                record.attachments += Attachment(listener)
                turns[turnId] = record
                val wasBusy = activeTurnId != null || queue.isNotEmpty()
                queue.addLast(turnId)
                if (wasBusy) {
                    appendLocked(record, Event.Progress(WAITING_LINE))
                }
                ensureWorkerLocked()
            }
            refreshBusy()
        } catch (_: Throwable) {
            val summary = TurnOutcomeMapper.failed(turnId)
            val record = synchronized(lock) { turns[turnId] }
            if (record != null) {
                finishRecord(record, summary)
            } else {
                schedule { runCatching { listener.onDone(turnId, summary) } }
            }
        }
    }

    fun stop(turnId: String) {
        var queuedToStop: TurnRecord? = null
        var jobToCancel: Job? = null
        synchronized(lock) {
            val record = turns[turnId] ?: return
            if (record.done) return
            record.cancelled = true
            if (record.turnId != activeTurnId && queue.remove(turnId)) {
                queuedToStop = record
            } else if (record.turnId == activeTurnId) {
                jobToCancel = record.job
            }
        }
        jobToCancel?.cancel()
        val queued = queuedToStop
        if (queued != null) {
            finishRecord(queued, TurnOutcomeMapper.stopped(turnId))
        }
    }

    fun stopAll() {
        // Stop is one request for whoever currently owns the phone: a chat job
        // is cancelled below, and an overlay or delivered remote run observes
        // the shared gate's cancel flag between steps (003 FR-013).
        runGate.cancel()
        val queuedToStop = mutableListOf<TurnRecord>()
        var activeJob: Job? = null
        synchronized(lock) {
            for (record in turns.values) {
                if (record.done) continue
                record.cancelled = true
                if (record.turnId == activeTurnId) {
                    activeJob = record.job
                } else if (queue.remove(record.turnId)) {
                    queuedToStop += record
                }
            }
        }
        activeJob?.cancel()
        queuedToStop.forEach { finishRecord(it, TurnOutcomeMapper.stopped(it.turnId)) }
    }

    fun answerApproval(requestId: String, allow: Boolean, remember: Boolean) {
        bridge.answer(requestId, allow, remember)
    }

    fun replay(turnId: String, listener: TurnListener) {
        synchronized(lock) {
            val record = turns[turnId] ?: return
            if (record.done) {
                if (record.doneListeners.contains(listener)) return
                record.doneListeners += listener
                record.events.forEach { event -> schedule(record.turnId, listener, event) }
                return
            }
            val attachment = record.attachments.firstOrNull { it.listener === listener }
                ?: Attachment(listener).also { record.attachments += it }
            while (attachment.delivered < record.events.size) {
                val event = record.events[attachment.delivered]
                attachment.delivered += 1
                schedule(record.turnId, listener, event)
            }
        }
    }

    private fun ensureWorkerLocked() {
        if (workerRunning) return
        workerRunning = true
        scope.launch { drain() }
    }

    private suspend fun drain() {
        while (true) {
            var next: TurnRecord? = null
            var waitForGate = false
            synchronized(lock) {
                while (queue.isNotEmpty()) {
                    val id = queue.first()
                    val record = turns[id]
                    if (record == null || record.done) {
                        queue.removeFirst()
                        continue
                    }
                    if (runGate.claim(record.goal, RunSource.CHAT)) {
                        queue.removeFirst()
                        activeTurnId = id
                        gateOwnerTurnId = id
                        record.job = scope.launch(start = CoroutineStart.LAZY) {
                            runRecord(record)
                        }
                        next = record
                    } else {
                        waitForGate = true
                    }
                    break
                }
                if (next == null && !waitForGate) {
                    activeTurnId = null
                    workerRunning = false
                }
            }
            val record = next
            if (record == null) {
                if (waitForGate) {
                    runGate.state.filter { !it.busy }.first()
                    continue
                }
                refreshBusy()
                return
            }
            val job = record.job
            if (job != null) {
                job.start()
                job.join()
            }
            if (!record.done) {
                finishRecord(record, TurnOutcomeMapper.stopped(record.turnId))
            }
            synchronized(lock) {
                if (record.job === job) record.job = null
            }
        }
    }

    private fun refreshBusy() {
        val idle: List<() -> Unit>
        synchronized(lock) {
            val busy = activeTurnId != null || queue.isNotEmpty() || runGate.state.value.busy
            if (busy) {
                idleNotified = false
                idle = emptyList()
            } else if (!idleNotified) {
                idleNotified = true
                idle = idleListeners.toList()
            } else {
                idle = emptyList()
            }
        }
        idle.forEach { listener -> runCatching { listener() } }
    }

    private suspend fun runRecord(record: TurnRecord) {
        val summary = try {
            if (record.cancelled) {
                TurnOutcomeMapper.stopped(record.turnId)
            } else {
                val preflight = TurnOutcomeMapper.preflight(record.turnId, modelState())
                if (preflight != null) {
                    preflight
                } else {
                    val outcome = executor.run(
                        turnId = record.turnId,
                        goal = record.goal,
                        onProgress = { line -> progress(record, line) },
                        isCancelled = { record.cancelled },
                    )
                    TurnOutcomeMapper.fromOutcome(
                        turnId = record.turnId,
                        outcome = outcome,
                        cancelled = record.cancelled,
                        screenAccess = screenAccess(),
                    )
                }
            }
        } catch (_: CancellationException) {
            TurnOutcomeMapper.stopped(record.turnId)
        } catch (_: Throwable) {
            TurnOutcomeMapper.failed(record.turnId)
        }
        finishRecord(record, summary)
    }

    private fun progress(record: TurnRecord, line: String) {
        synchronized(lock) {
            if (record.done) return
            appendLocked(record, Event.Progress(line))
        }
    }

    private fun approvalOpened(turnId: String, view: ApprovalView) {
        synchronized(lock) {
            val record = turns[turnId] ?: return
            if (record.done) return
            appendLocked(record, Event.Approval(view))
        }
    }

    private fun approvalClosed(turnId: String, requestId: String, outcome: String) {
        synchronized(lock) {
            val record = turns[turnId] ?: return
            if (record.done) return
            appendLocked(record, Event.ApprovalClosed(requestId, outcome))
        }
    }

    private fun finishRecord(record: TurnRecord, summary: TurnSummary) {
        var releaseGate = false
        synchronized(lock) {
            if (record.done) return
            record.done = true
            if (activeTurnId == record.turnId) activeTurnId = null
            if (gateOwnerTurnId == record.turnId) {
                gateOwnerTurnId = null
                releaseGate = true
            }
            val recipients = record.attachments.toList()
            recipients.forEach { record.doneListeners += it.listener }
            record.events += Event.Done(summary)
            recipients.forEach { attachment ->
                while (attachment.delivered < record.events.size) {
                    val next = record.events[attachment.delivered]
                    attachment.delivered += 1
                    schedule(record.turnId, attachment.listener, next)
                }
            }
            record.attachments.clear()
            finished.addLast(record.turnId)
            while (finished.size > MAX_FINISHED_TURNS) {
                val oldest = finished.removeFirst()
                val oldRecord = turns[oldest]
                if (oldRecord != null && oldRecord.done) turns.remove(oldest)
            }
        }
        if (releaseGate) runGate.finish()
        refreshBusy()
    }

    private fun appendLocked(record: TurnRecord, event: Event) {
        record.events += event
        for (attachment in record.attachments) {
            while (attachment.delivered < record.events.size) {
                val next = record.events[attachment.delivered]
                attachment.delivered += 1
                schedule(record.turnId, attachment.listener, next)
            }
        }
    }

    private fun schedule(turnId: String, listener: TurnListener, event: Event) {
        schedule {
            runCatching {
                when (event) {
                    is Event.Progress -> listener.onProgress(turnId, event.line)
                    is Event.Approval -> listener.onApproval(turnId, event.view)
                    is Event.ApprovalClosed ->
                        listener.onApprovalClosed(turnId, event.requestId, event.outcome)
                    is Event.Done -> listener.onDone(turnId, event.summary)
                }
            }
        }
    }

    private fun schedule(task: () -> Unit) {
        dispatch(task)
    }

    private companion object {
        const val WAITING_LINE = "Waiting for the current turn"
        const val MAX_FINISHED_TURNS = 50
    }
}
