package com.hopa.backend.store

import com.hopa.backend.files.BlobStore
import com.hopa.backend.files.FILE_TTL_MS
import com.hopa.backend.files.StoredBlob
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/**
 * The file blobs on Postgres (V11). Every statement runs inside [Database.tenant],
 * so the policies decide what this repository can see: a household reads and
 * deletes only its own rows, and a foreign or expired id is simply absent.
 */
class PgBlobStore(private val db: Database) : BlobStore {
    override fun put(householdId: String, memberId: String, ciphertext: ByteArray, now: Long): StoredBlob {
        val id = UUID.randomUUID().toString()
        val expiresAt = now + FILE_TTL_MS
        db.tenant(householdId) { connection ->
            connection.prepareStatement(
                """
                insert into file_blobs(id, household_id, member_id, size_bytes, ciphertext, expires_at)
                values (?::uuid, ?::uuid, ?::uuid, ?, ?, ?)
                """.trimIndent(),
            ).use {
                it.setString(1, id)
                it.setString(2, householdId)
                it.setString(3, memberId)
                it.setInt(4, ciphertext.size)
                it.setBytes(5, ciphertext)
                it.setTimestamp(6, timestamp(expiresAt))
                it.executeUpdate()
            }
        }
        return StoredBlob(id, expiresAt)
    }

    override fun open(householdId: String, fileId: String): ByteArray? =
        db.tenant(householdId) { connection ->
            connection.prepareStatement(
                "select ciphertext from file_blobs where id = ?::uuid and expires_at > ?",
            ).use {
                it.setString(1, fileId)
                it.setTimestamp(2, timestamp(System.currentTimeMillis()))
                it.executeQuery().use { rows -> if (rows.next()) rows.getBytes(1) else null }
            }
        }

    override fun sweepExpired(householdId: String, now: Long): Int =
        db.tenant(householdId) { connection ->
            connection.prepareStatement("delete from file_blobs where expires_at <= ?").use {
                it.setTimestamp(1, timestamp(now))
                it.executeUpdate()
            }
        }

    private fun timestamp(millis: Long): Timestamp = Timestamp.from(Instant.ofEpochMilli(millis))
}
