package com.hopa.approval

import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.wire.Action
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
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
}
