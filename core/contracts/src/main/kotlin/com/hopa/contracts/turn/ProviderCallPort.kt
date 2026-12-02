package com.hopa.contracts.turn

/**
 * One request to a documented provider operation.
 *
 * The provider and the operation are ids from the registry, never a URL: the
 * model cannot point the token at a host of its choosing. [runId] and [step] are
 * here for the idempotency key and the audit line, not for routing.
 */
data class ProviderCallRequest(
    val provider: String,
    val operation: String,
    val parameters: String,
    val runId: String,
    val step: Int,
)

/**
 * What the registry says about an operation. It is resolved before the call so
 * the executor can ask for a write with the effect named, and so an undeclared
 * operation is refused with a reason instead of a network error.
 */
data class ProviderOperationInfo(
    val provider: String,
    /** The app package the provider is linked for; the audit line names it. */
    val app: String,
    val operation: String,
    val scope: String,
    val write: Boolean,
    val payment: Boolean,
    val description: String = "",
    val amount: String = "",
    val merchant: String = "",
) {
    /** The idempotency key for a write: stable across a retry of this step. */
    fun idempotencyKey(request: ProviderCallRequest): String =
        "${request.runId}:${request.step}:$provider:$operation"
}

/** The bounded result of one call, with the scope it used for the audit line. */
data class ProviderCallOutcome(
    val text: String,
    val scope: String,
    val status: Int,
)

/** The person declined a write; the executor records it as refused, not broken. */
class ProviderWriteRefusedException(
    message: String,
    val payment: Boolean = false,
) : Exception(message)

/**
 * The provider API channel. It exists only where the host has a registry and a
 * keystore; a client without one leaves it null and `api.call` is unavailable.
 *
 * The token never crosses this port: the host resolves the operation, checks the
 * grant and the linked account, injects the header at the HTTP boundary and
 * returns text. [call] is only reached after the executor approved a write.
 */
interface ProviderCallPort {
    /** Resolve a declared operation, or throw with the reason it cannot be called. */
    suspend fun resolve(request: ProviderCallRequest): ProviderOperationInfo

    /** Run the operation; [approved] must be true when [resolve] says it writes. */
    suspend fun call(request: ProviderCallRequest, approved: Boolean): ProviderCallOutcome
}
