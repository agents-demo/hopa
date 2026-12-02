package com.hopa.stores

import kotlinx.serialization.Serializable

/**
 * One operation a provider documents. The registry, not the model, decides what
 * may be called: a method, a path, the HOPA scope it needs and whether it
 * writes. A write always asks before the call; a payment is never performed from
 * a comparison table.
 *
 * [version] is the operation contract the build understands. A response that no
 * longer has [requiredFields] is refused with a reason instead of being parsed
 * into a shape the caller misreads.
 */
@Serializable
data class ProviderOperation(
    val id: String,
    val method: String = "GET",
    val path: String,
    val scope: String = "read",
    val write: Boolean = false,
    val payment: Boolean = false,
    /** One short sentence the approval sheet shows for a write. */
    val description: String = "",
    /** Parameters the call cannot run without; a missing one is a local refusal. */
    val requiredParams: List<String> = emptyList(),
    /** "json" validates the body; "text" passes it through. */
    val response: String = "json",
    val requiredFields: List<String> = emptyList(),
    val version: String = "1",
)
