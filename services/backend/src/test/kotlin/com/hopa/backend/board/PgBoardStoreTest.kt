package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.grantPermissions
import com.hopa.backend.store.PgBoardStore

class PgBoardStoreTest : BoardStoreContract() {
    private val db = PostgresHarness.appDatabase()

    override val store: BoardStore = PgBoardStore(db)

    /** A second store over the same database: what a reconnect or a restart sees. */
    override fun reopened(): BoardStore = PgBoardStore(db)

    override fun seedGroup(devices: Int): List<DeviceIdentity> = BoardGroups.seed(List(devices) { MEMBER })

    override fun setPermissions(device: DeviceIdentity, permissions: Set<String>) {
        db.tenant(device.groupId) { connection ->
            connection.prepareStatement("delete from member_permissions where member_id = ?::uuid").use {
                it.setString(1, device.memberId)
                it.executeUpdate()
            }
        }
        grantPermissions(db, device.groupId, device.memberId, permissions)
    }
}
