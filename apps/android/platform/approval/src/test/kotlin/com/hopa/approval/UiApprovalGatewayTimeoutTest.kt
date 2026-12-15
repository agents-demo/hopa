package com.hopa.approval

import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.wire.Action
import com.hopa.stores.PendingApprovalStore
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UiApprovalGatewayTimeoutTest {
    private val request = ApprovalRequest(
        title = "Tap a button",
        body = "HOPA will tap the button.",
        amount = "",
        merchant = "",
        consequence = "",
        isPayment = false,
        action = Action(kind = "ui.tap"),
    )

    @Test
    fun `an unanswered approval denies at the deadline`() = runBlocking {
        val gateway = UiApprovalGateway()
        gateway.setTimeoutMillis(50)

        val answer = gateway.ask(request)

        assertEquals(ApprovalAnswer.DENY, answer)
    }

    @Test
    fun `the deadline can be raised for an overlay run`() = runBlocking {
        val gateway = UiApprovalGateway()
        gateway.setTimeoutMillis(150_000)

        var answer: ApprovalAnswer? = null
        val job = launch { answer = gateway.ask(request) }
        yield()
        gateway.resolve(true)
        job.join()

        assertEquals(true, answer?.allow)
    }

    @Test
    fun `an answered question records allowed and refuses a second resolve`() = runBlocking {
        val gateway = UiApprovalGateway()
        gateway.setTimeoutMillis(150_000)

        var answer: ApprovalAnswer? = null
        val job = launch { answer = gateway.ask(request) }
        yield()
        assertEquals(true, gateway.resolve(true))
        job.join()

        assertEquals(true, answer?.allow)
        assertEquals(ApprovalOutcome.ALLOWED, gateway.lastResolution?.outcome)
        assertEquals(true, gateway.lastResolution?.answer?.allow)
        assertFalse(gateway.resolve(true))
    }

    @Test
    fun `a denied question records denied`() = runBlocking {
        val gateway = UiApprovalGateway()
        gateway.setTimeoutMillis(150_000)

        var answer: ApprovalAnswer? = null
        val job = launch { answer = gateway.ask(request) }
        yield()
        assertEquals(true, gateway.resolve(false))
        job.join()

        assertEquals(false, answer?.allow)
        assertEquals(ApprovalOutcome.DENIED, gateway.lastResolution?.outcome)
    }

    @Test
    fun `a timed out question records expired and refuses a late resolve`() = runBlocking {
        val gateway = UiApprovalGateway(timeoutMillis = 50)

        assertFalse(gateway.approve(request))
        assertEquals(ApprovalOutcome.EXPIRED, gateway.lastResolution?.outcome)
        assertFalse(gateway.resolve(true))
        assertNull(gateway.question.value)
    }

    @Test
    fun `a cancelled question records denied and clears the open question`() = runBlocking {
        val gateway = UiApprovalGateway()
        gateway.setTimeoutMillis(150_000)

        val job = launch { gateway.ask(request) }
        yield()
        job.cancelAndJoin()

        assertEquals(ApprovalOutcome.DENIED, gateway.lastResolution?.outcome)
        assertFalse(gateway.resolve(true))
        assertNull(gateway.question.value)
    }

    @Test
    fun `a cancelled question still clears its persisted approval row`() = runBlocking {
        val store = object : PendingApprovalStore {
            var cleared = false

            override suspend fun save(request: ApprovalRequest) = Unit

            override suspend fun clear() {
                yield()
                cleared = true
            }

            override suspend fun clearAll() = Unit

            override suspend fun all(): List<ApprovalRequest> = emptyList()
        }
        val gateway = UiApprovalGateway(store)
        gateway.setTimeoutMillis(150_000)

        val job = launch { gateway.ask(request) }
        yield()
        job.cancelAndJoin()

        assertTrue(store.cleared)
    }
}
