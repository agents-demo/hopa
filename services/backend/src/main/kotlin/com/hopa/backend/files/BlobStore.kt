package com.hopa.backend.files

/** A stored blob's stable identity and its absolute expiry (epoch millis). */
data class StoredBlob(val id: String, val expiresAt: Long)

/** A stored file lives 24 hours from the moment it is written. */
const val FILE_TTL_MS = 24L * 60 * 60 * 1000

/** The upload cap: 25 MiB, the same ceiling `file_blobs.size_bytes` checks. */
const val FILE_MAX_BYTES = 25 * 1024 * 1024

/**
 * Ciphertext storage for files. Bodies are opaque: a store never reads a name,
 * a hash or a plaintext byte, and every access is scoped to one household.
 *
 * A stored file is immutable — there is no update method, only put, open and
 * sweep. Week 6 can swap this port for object storage without touching the
 * routes or the clients.
 */
interface BlobStore {
    fun put(householdId: String, memberId: String, ciphertext: ByteArray, now: Long): StoredBlob
    fun open(householdId: String, fileId: String): ByteArray?
    fun sweepExpired(householdId: String, now: Long): Int
}
