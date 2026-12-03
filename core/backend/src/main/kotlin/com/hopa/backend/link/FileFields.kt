package com.hopa.backend.link

/**
 * The file a `task.create` hands off. Every field rides inside the sealed body
 * next to the goal, so the server stores and relays only ciphertext.
 */
data class FileFields(
    val fileId: String,
    val name: String,
    val size: Long,
    /** Lowercase hex of the file's plaintext sha256. */
    val sha256: String,
)
