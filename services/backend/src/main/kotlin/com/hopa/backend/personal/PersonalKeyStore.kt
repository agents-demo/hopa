package com.hopa.backend.personal

import com.hopa.backend.store.Database
import java.sql.Connection

/** This device's personal-key wrap and the device that made it. */
data class PersonalKeyWrap(
    val deviceId: String,
    val wrappedKey: ByteArray,
    val wrappedAt: String,
    val wrapperDeviceId: String?,
    val wrapperPublicKey: ByteArray?,
)

sealed interface PersonalKeyRead {
    data class Found(val wrap: PersonalKeyWrap) : PersonalKeyRead

    /** The device is live in its personal space but has no wrap yet. */
    data object Missing : PersonalKeyRead

    data class Refused(val code: String, val message: String) : PersonalKeyRead
}

sealed interface PersonalKeyWrite {
    data class Stored(val deviceId: String, val wrapperDeviceId: String?) : PersonalKeyWrite

    data class Refused(val code: String, val message: String) : PersonalKeyWrite
}

/**
 * Personal-key wraps (ADR-0034 §3.13): one per device, in the account's
 * personal group. The server stores the ciphertext and the device that made it,
 * never the key.
 */
interface PersonalKeyStore {
    fun read(groupId: String, accountId: String?, deviceId: String): PersonalKeyRead

    fun write(
        groupId: String,
        accountId: String?,
        callerDeviceId: String,
        targetDeviceId: String,
        wrappedKey: ByteArray,
    ): PersonalKeyWrite

    object Empty : PersonalKeyStore {
        override fun read(groupId: String, accountId: String?, deviceId: String): PersonalKeyRead =
            PersonalKeyRead.Refused("E_UNSUPPORTED", "personal key storage is not configured")

        override fun write(
            groupId: String,
            accountId: String?,
            callerDeviceId: String,
            targetDeviceId: String,
            wrappedKey: ByteArray,
        ): PersonalKeyWrite = PersonalKeyWrite.Refused("E_UNSUPPORTED", "personal key storage is not configured")
    }
}

/**
 * Wraps in Postgres. Every read and write runs inside the personal group's
 * tenant transaction. The caller must be the group's owner account: the token's
 * group is the device's home after V12.3, and a shared group never holds a
 * personal key.
 */
class PgPersonalKeyStore(private val db: Database) : PersonalKeyStore {
    override fun read(groupId: String, accountId: String?, deviceId: String): PersonalKeyRead =
        db.tenant(groupId) { connection ->
            if (!ownsPersonal(connection, groupId, accountId)) {
                return@tenant PersonalKeyRead.Refused("E_TENANT", "not this account's personal space")
            }
            connection.prepareStatement(
                """
                select w.device_id::text, w.wrapped_key, w.wrapped_at,
                       w.wrapper_device_id::text, d.public_key
                from personal_key_wraps w
                left join devices d on d.id = w.wrapper_device_id
                where w.group_id = ?::uuid and w.device_id = ?::uuid
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, deviceId)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        PersonalKeyRead.Missing
                    } else {
                        PersonalKeyRead.Found(
                            PersonalKeyWrap(
                                deviceId = rows.getString(1),
                                wrappedKey = rows.getBytes(2),
                                wrappedAt = rows.getTimestamp(3).toInstant().toString(),
                                wrapperDeviceId = rows.getString(4),
                                wrapperPublicKey = rows.getBytes(5),
                            ),
                        )
                    }
                }
            }
        }

    override fun write(
        groupId: String,
        accountId: String?,
        callerDeviceId: String,
        targetDeviceId: String,
        wrappedKey: ByteArray,
    ): PersonalKeyWrite = db.tenant(groupId) { connection ->
        if (!ownsPersonal(connection, groupId, accountId)) {
            return@tenant PersonalKeyWrite.Refused("E_TENANT", "not this account's personal space")
        }
        if (!liveDevice(connection, groupId, callerDeviceId)) {
            return@tenant PersonalKeyWrite.Refused("E_TENANT", "the calling device is not in this personal space")
        }
        if (!liveDevice(connection, groupId, targetDeviceId)) {
            return@tenant PersonalKeyWrite.Refused("E_TENANT", "no such device in this personal space")
        }
        connection.prepareStatement(
            """
            insert into personal_key_wraps(group_id, device_id, wrapped_key, wrapper_device_id, wrapped_at)
            values (?::uuid, ?::uuid, ?, ?::uuid, now())
            on conflict (device_id) do update
              set group_id = excluded.group_id,
                  wrapped_key = excluded.wrapped_key,
                  wrapper_device_id = excluded.wrapper_device_id,
                  wrapped_at = excluded.wrapped_at
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.setString(2, targetDeviceId)
            it.setBytes(3, wrappedKey)
            it.setString(4, callerDeviceId)
            it.executeUpdate()
        }
        PersonalKeyWrite.Stored(targetDeviceId, callerDeviceId)
    }

    private fun ownsPersonal(connection: Connection, groupId: String, accountId: String?): Boolean {
        if (accountId == null) return false
        return connection.prepareStatement(
            "select 1 from groups where id = ?::uuid and kind = 'personal' and owner_account_id = ?::uuid",
        ).use {
            it.setString(1, groupId)
            it.setString(2, accountId)
            it.executeQuery().use { rows -> rows.next() }
        }
    }

    private fun liveDevice(connection: Connection, groupId: String, deviceId: String): Boolean =
        connection.prepareStatement(
            "select 1 from devices where id = ?::uuid and group_id = ?::uuid and revoked_at is null",
        ).use {
            it.setString(1, deviceId)
            it.setString(2, groupId)
            it.executeQuery().use { rows -> rows.next() }
        }
}
