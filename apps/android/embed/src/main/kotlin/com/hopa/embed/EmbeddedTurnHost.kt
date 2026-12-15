package com.hopa.embed

import com.hopa.approval.UiApprovalGateway
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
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
    private var workerRunning = false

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
    }

    val isBusy: Boolean
        get() = synchronized(lock) { activeTurnId != null || queue.isNotEmpty() }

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
            var idle: List<() -> Unit> = emptyList()
            synchronized(lock) {
                while (queue.isNotEmpty()) {
                    val id = queue.removeFirst()
                    val record = turns[id]
                    if (record != null && !record.done) {
                        activeTurnId = id
                        record.job = scope.launch(start = CoroutineStart.LAZY) {
                            runRecord(record)
                        }
                        next = record
                        break
                    }
                }
                if (next == null) {
                    activeTurnId = null
                    workerRunning = false
                    idle = idleListeners.toList()
                }
            }
            val record = next
            if (record == null) {
                idle.forEach { listener -> runCatching { listener() } }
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
        synchronized(lock) {
            if (record.done) return
            record.done = true
            if (activeTurnId == record.turnId) activeTurnId = null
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
