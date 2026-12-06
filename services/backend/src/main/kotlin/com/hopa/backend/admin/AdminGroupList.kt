package com.hopa.backend.admin

import com.hopa.backend.store.Database

/** One group as the console's list and group page show it. */
data class AdminGroupRow(
    val id: String,
    val name: String,
    val kind: String,
    val type: String?,
    val memberCount: Int,
    /** The owner account of a personal group; null for a shared group. Never rendered. */
    val ownerAccountId: String?,
)

/**
 * Every group, for the console. The read goes through `admin_list_groups()`, a
 * SECURITY DEFINER function owned by the BYPASSRLS admin role, so the app role
 * never enumerates another tenant's rows directly and no policy is weakened.
 * The row carries metadata only: no member, phone, token or content.
 */
class AdminGroupList(private val db: Database) {
    fun list(): List<AdminGroupRow> = db.read { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "select group_id::text, name, kind, type, member_count, owner_account_id::text " +
                    "from admin_list_groups()",
            ).use { rows ->
                val groups = mutableListOf<AdminGroupRow>()
                while (rows.next()) {
                    groups += AdminGroupRow(
                        id = rows.getString(1),
                        name = rows.getString(2),
                        kind = rows.getString(3),
                        type = rows.getString(4),
                        memberCount = rows.getInt(5),
                        // Only a personal group has an owner account (ADR-0034 §2);
                        // a shared group may carry a legacy value, which is not rendered.
                        ownerAccountId = if (rows.getString(3) == "personal") rows.getString(6) else null,
                    )
                }
                groups
            }
        }
    }
}
