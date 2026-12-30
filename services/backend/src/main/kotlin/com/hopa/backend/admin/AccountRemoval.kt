package com.hopa.backend.admin

import com.hopa.backend.log.EventLog
import com.hopa.backend.store.Database
import com.hopa.backend.store.DeviceInventory
import java.sql.SQLException

/**
 * The console's account eraser. Deleting the named group cuts every device off,
 * deletes the group (every tenant table cascades from it) and then deletes the
 * account row itself. An account that also belongs to a shared group has no
 * leave path in week 4, so the erase is refused with a clear `E_CONFLICT`
 * naming week 5 (R49) rather than half-erasing it.
 *
 * Deleting the row rather than tombstoning it is deliberate: `phoneExists`
 * counts tombstones, so a tombstoned number could never sign up again. The
 * operator asked for an erase, and the audit line carries ids only.
 */
class AccountRemoval(
    private val db: Database,
    private val inventory: DeviceInventory,
    private val kick: (String) -> Unit,
    private val log: EventLog,
) {
    sealed interface Outcome {
        data class Removed(val groupId: String, val devices: Int) : Outcome

        data class Refused(val code: String, val message: String) : Outcome
    }

    fun remove(adminId: String, groupId: String, memberId: String): Outcome {
        // The first read is also the tenancy check: RLS hides another
        // group's rows, and a member with no account resolves to null.
        val accountId = db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select account_id::text from members " +
                    "where id = ?::uuid and group_id = ?::uuid",
            ).use { statement ->
                statement.setString(1, memberId)
                statement.setString(2, groupId)
                statement.executeQuery().use { rows ->
                    if (rows.next()) rows.getString(1) else null
                }
            }
        } ?: return Outcome.Refused("E_NOT_FOUND", "no account behind this member")

        val deviceIds = db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select id::text from devices where group_id = ?::uuid",
            ).use { statement ->
                statement.setString(1, groupId)
                statement.executeQuery().use { rows ->
                    val ids = mutableListOf<String>()
                    while (rows.next()) ids += rows.getString(1)
                    ids
                }
            }
        }

        // Cut the tokens and the key wrap per device first, then the socket, so
        // nothing is left that could answer a delivery during the delete. A
        // revoke that lands before a failed erase only makes the cut earlier,
        // which is the safe direction.
        deviceIds.forEach { deviceId ->
            inventory.revokeDevice(deviceId, groupId)
            kick(deviceId)
        }

        // Both deletes share one transaction: a group removed without its
        // account would leave a row that `phoneExists` counts forever, and the
        // console could not retry because the lookup key (the group) is
        // already gone. The account row has no policy, so it deletes from
        // inside the tenant transaction like any tenant row.
        val removed = try {
            db.tenant(groupId) { connection ->
                val groups = connection
                    .prepareStatement("delete from groups where id = ?::uuid")
                    .use { statement ->
                        statement.setString(1, groupId)
                        statement.executeUpdate()
                    }
                if (groups == 0) {
                    return@tenant false
                }
                // A DigitalMate account has an account_identities row whose FK
                // points at accounts. Delete it in the same transaction before the
                // account row; the deferred identity-delete guard re-reads the
                // account at commit and sees it gone. A conflict on accounts rolls
                // both deletes back.
                connection
                    .prepareStatement("delete from account_identities where account_id = ?::uuid")
                    .use { statement ->
                        statement.setString(1, accountId)
                        statement.executeUpdate()
                    }
                val accounts = connection
                    .prepareStatement("delete from accounts where id = ?::uuid")
                    .use { statement ->
                        statement.setString(1, accountId)
                        statement.executeUpdate()
                    }
                accounts > 0
            }
        } catch (problem: SQLException) {
            // The account still backs another group's member row (the FK has
            // no cascade). Erasing an account that also belongs to a shared
            // group is a multi-group leave, which week 5's leave endpoint owns
            // (R49); nothing was deleted because the transaction rolled back.
            return Outcome.Refused(
                "E_CONFLICT",
                "the account still belongs to another group. Leaving a shared group lands in week 5; " +
                    "remove that membership there before erasing the account",
            )
        }
        if (!removed) {
            return Outcome.Refused("E_NOT_FOUND", "the group or account was already gone")
        }

        log.event(
            "admin.account.remove",
            mapOf("admin_id" to adminId, "group_id" to groupId),
        )
        return Outcome.Removed(groupId, deviceIds.size)
    }
}
