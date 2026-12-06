package com.hopa.backend.store

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.tasks.DeviceDirectory
import java.sql.Timestamp
import java.time.Instant
import java.util.Base64

/** One device as the inventory lists it; [memberId] only in the group's own listing. */
data class DeviceRow(
    val id: String,
    val platform: String,
    val name: String,
    val lastSeenAt: String? = null,
    val revokedAt: String? = null,
    val memberId: String? = null,
    /** The device's X25519 public key, base64url without padding; null when absent. */
    val publicKey: String? = null,
)

/** Listing and revocation are SQL-backed; the gateway's [DeviceDirectory] stays read-only. */
interface DeviceInventory {
    fun list(groupId: String): List<DeviceRow>

    /**
     * The admin console's read, through the `admin_list_devices` definer
     * function. It runs with no tenant GUC: the function's owner bypasses RLS.
     */
    fun adminList(groupId: String): List<DeviceRow> = list(groupId)

    /** False when the device is not in this group; true also when already revoked. */
    fun revokeDevice(deviceId: String, groupId: String): Boolean
}

/** The paired-device directory, read and written behind row-level security. */
class PgDevices(private val db: Database) : DeviceDirectory, DeviceInventory {
    override fun lookup(deviceId: String, groupId: String): DeviceIdentity? =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select d.id, d.group_id, d.member_id, m.account_id " +
                    "from devices d " +
                    "left join members m on m.id = d.member_id and m.group_id = d.group_id " +
                    "where d.id = ?::uuid and d.revoked_at is null",
            ).use {
                it.setString(1, deviceId)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        DeviceIdentity(
                            deviceId = rows.getString(1),
                            groupId = rows.getString(2),
                            memberId = rows.getString(3),
                            accountId = rows.getString(4),
                        )
                    }
                }
            }
        }

    override fun pushToken(deviceId: String, groupId: String): String? =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select push_token from devices where id = ?::uuid and revoked_at is null",
            ).use {
                it.setString(1, deviceId)
                it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
            }
        }

    override fun groupDevices(groupId: String): List<DeviceIdentity> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select d.id, d.group_id, d.member_id, m.account_id " +
                    "from devices d " +
                    "left join members m on m.id = d.member_id and m.group_id = d.group_id " +
                    "where d.group_id = ?::uuid and d.revoked_at is null order by d.id",
            ).use {
                it.setString(1, groupId)
                it.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                DeviceIdentity(
                                    rows.getString(1),
                                    rows.getString(2),
                                    rows.getString(3),
                                    rows.getString(4),
                                ),
                            )
                        }
                    }
                }
            }
        }

    override fun touch(deviceId: String, groupId: String, pushToken: String?, at: Long) {
        db.tenant(groupId) { connection ->
            val sql = if (pushToken == null) {
                "update devices set last_seen_at = ? where id = ?::uuid"
            } else {
                "update devices set last_seen_at = ?, push_token = ? where id = ?::uuid"
            }
            connection.prepareStatement(sql).use {
                var index = 1
                it.setTimestamp(index++, Timestamp.from(Instant.ofEpochMilli(at)))
                if (pushToken != null) it.setString(index++, pushToken)
                it.setString(index, deviceId)
                it.executeUpdate()
            }
        }
    }

    override fun clearPushToken(deviceId: String, groupId: String) {
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "update devices set push_token = null where id = ?::uuid",
            ).use {
                it.setString(1, deviceId)
                it.executeUpdate()
            }
        }
    }

    override fun list(groupId: String): List<DeviceRow> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select id, platform, name, last_seen_at, revoked_at, member_id, public_key from devices " +
                    "where group_id = ?::uuid order by created_at, id",
            ).use {
                it.setString(1, groupId)
                it.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            val revokedAt = rows.getTimestamp(5)?.toInstant()?.toString()
                            add(
                                DeviceRow(
                                    id = rows.getString(1),
                                    platform = rows.getString(2),
                                    name = rows.getString(3),
                                    lastSeenAt = rows.getTimestamp(4)?.toInstant()?.toString(),
                                    revokedAt = revokedAt,
                                    memberId = rows.getString(6),
                                    publicKey = rows.getBytes(7)
                                        ?.takeIf { revokedAt == null }
                                        ?.let { key -> Base64.getUrlEncoder().withoutPadding().encodeToString(key) },
                                ),
                            )
                        }
                    }
                }
            }
        }

    /**
     * The admin read uses the definer function owned by `hopa_admin`; the
     * request path keeps no tenant GUC. The group id is an explicit
     * argument, so the same call cannot widen to another tenant.
     */
    override fun adminList(groupId: String): List<DeviceRow> =
        db.read { connection ->
            connection.prepareStatement(
                "select device_id, platform, name, last_seen_at, revoked_at " +
                    "from admin_list_devices(?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                DeviceRow(
                                    id = rows.getString(1),
                                    platform = rows.getString(2),
                                    name = rows.getString(3),
                                    lastSeenAt = rows.getTimestamp(4)?.toInstant()?.toString(),
                                    revokedAt = rows.getTimestamp(5)?.toInstant()?.toString(),
                                ),
                            )
                        }
                    }
                }
            }
        }

    /**
     * Every effect of a revoke commits together: the device row, its access
     * tokens, its refresh family, its personal key wrap and every board
     * scope-key wrap it holds, in every group (ADR-0034 §2). The first read is
     * also the tenancy check; row-level security hides another group's id.
     * [Database.revokeDevice] opens exactly this transaction: the scope-key
     * delete crosses groups through V12.4's one-device policy, every other
     * statement stays on the device's own group.
     */
    override fun revokeDevice(deviceId: String, groupId: String): Boolean =
        db.revokeDevice(deviceId, groupId) { connection ->
            val present = connection.prepareStatement(
                "select 1 from devices " +
                    "where id = ?::uuid and group_id = ?::uuid",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.executeQuery().use { rows -> rows.next() }
            }
            if (!present) return@revokeDevice false

            // RLS already scopes the device, token and refresh rows; the
            // explicit group predicate is a second, independent guard so a
            // future policy change cannot widen those writes across groups.
            connection.prepareStatement(
                "update devices set revoked_at = now() " +
                    "where id = ?::uuid and group_id = ?::uuid and revoked_at is null",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "delete from access_tokens " +
                    "where device_id = ?::uuid and group_id = ?::uuid",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "update refresh_tokens set revoked_at = now() " +
                    "where device_id = ?::uuid and group_id = ?::uuid and revoked_at is null",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.executeUpdate()
            }
            // The personal wrap lives in the device's group, so RLS already
            // narrows this to it. The scope-key wraps do not: the `shared` ones
            // sit in every shared group the device could reach, and V12.4's
            // `scope_key_wraps_revoke_*` policies let this transaction see and
            // delete exactly this device's rows there too.
            connection.prepareStatement(
                "delete from personal_key_wraps where device_id = ?::uuid",
            ).use {
                it.setString(1, deviceId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "delete from scope_key_wraps where device_id = ?::uuid",
            ).use {
                it.setString(1, deviceId)
                it.executeUpdate()
            }
            true
        }
}
