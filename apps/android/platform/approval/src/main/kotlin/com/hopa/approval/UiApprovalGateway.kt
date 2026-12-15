package com.hopa.approval

import com.hopa.contracts.a2ui.A2uiAction
import com.hopa.contracts.a2ui.A2uiSurface
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.stores.PendingApprovalStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The approval question: shown in the sheet, persisted while it waits, denied when
 * nobody answers in time. One question at a time - parallel tasks queue here, so
 * two runs cannot overwrite each other's sheet or answer for one another.
 */
class UiApprovalGateway(
    private val store: PendingApprovalStore? = null,
    timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) : ApprovalGateway {
    /**
     * How long a question waits before it is denied. The overlay raises this for
     * a run and restores it afterwards; one gateway is shared by every path, so
     * it must not stay raised once the run ends.
     */
    @Volatile
    private var timeout: Long = timeoutMillis

    fun setTimeoutMillis(millis: Long) {
        timeout = millis
    }

    /** How long the next question will wait, for a caller showing its deadline. */
    fun currentTimeoutMillis(): Long = timeout

    private val _question = MutableStateFlow<ApprovalQuestion?>(null)

    /** What the sheet draws: the request and, for another device's question, its checked card. */
    val question: StateFlow<ApprovalQuestion?> = _question.asStateFlow()

    private val _pending = MutableStateFlow<ApprovalRequest?>(null)

    /** The typed request alone, for screens that only need to know a question is open. */
    val pending: StateFlow<ApprovalRequest?> = _pending.asStateFlow()

    /**
     * The outcome the gateway itself chose for the last closed question. Callers
     * label closes from this, never from whether a late resolve happened to win.
     */
    @Volatile
    var lastResolution: ApprovalResolution? = null
        private set

    private class OpenQuestion {
        val deferred = CompletableDeferred<ApprovalAnswer>()
        var outcome: ApprovalOutcome? = null
        var answer: ApprovalAnswer? = null
    }

    private val lock = Any()
    private var active: OpenQuestion? = null
    private val oneAtATime = Mutex()

    override suspend fun approve(request: ApprovalRequest): Boolean = ask(request).allow

    /** Shows [request], drawn from [card] when another device sent one, and waits for the person. */
    suspend fun ask(request: ApprovalRequest, card: A2uiSurface? = null): ApprovalAnswer = oneAtATime.withLock {
        // Read the deadline once so a run that raises it mid-question cannot
        // stretch an already-open question beyond what the person was told.
        val deadline = timeout
        val question = OpenQuestion()
        synchronized(lock) {
            active = question
            lastResolution = null
            _question.value = ApprovalQuestion(request, card)
            _pending.value = request
        }
        runCatching { store?.save(request) }
        var finalAnswer: ApprovalAnswer = ApprovalAnswer.DENY
        try {
            val received = withTimeoutOrNull(deadline) { question.deferred.await() }
            finalAnswer = if (received != null) {
                received
            } else {
                synchronized(lock) {
                    if (question.outcome == null) {
                        question.outcome = ApprovalOutcome.EXPIRED
                    }
                    question.answer ?: ApprovalAnswer.DENY
                }
            }
        } catch (cancelled: CancellationException) {
            synchronized(lock) {
                if (question.outcome == null) {
                    question.outcome = ApprovalOutcome.DENIED
                }
            }
            throw cancelled
        } finally {
            synchronized(lock) {
                if (question.outcome == null) {
                    question.outcome = ApprovalOutcome.EXPIRED
                }
                val answer = question.answer ?: finalAnswer
                lastResolution = ApprovalResolution(request, answer, question.outcome!!)
                _pending.value = null
                if (active === question) active = null
                _question.value = null
            }
            val pendingStore = store
            if (pendingStore != null) {
                withContext(NonCancellable) {
                    runCatching { pendingStore.clear() }
                }
            }
        }
        finalAnswer
    }

    /** Completes the open question; false when none is open or it already closed. */
    fun resolve(allow: Boolean, action: A2uiAction? = null): Boolean = synchronized(lock) {
        val question = active ?: return false
        if (question.outcome != null) return false
        val answer = ApprovalAnswer(allow, action)
        question.outcome = if (allow) ApprovalOutcome.ALLOWED else ApprovalOutcome.DENIED
        question.answer = answer
        question.deferred.complete(answer)
        true
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 120_000L
    }
}
