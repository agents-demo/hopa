package com.hopa.backend.sync

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.harness.seedMember
import com.hopa.backend.store.PgSyncStore
import java.util.UUID

class PgSyncStoreTest : SyncStoreContract() {
    private val db = PostgresHarness.appDatabase()

    override val store: SyncStore = PgSyncStore(db)

    /** A second store over the same database: what a reconnect or a restart sees. */
    override fun reopened(): SyncStore = PgSyncStore(db)

    override fun group(devices: Int): List<DeviceIdentity> {
        val group = newGroup()
        return (1..devices).map { index ->
            val device = newDevice()
            val member = UUID.randomUUID().toString()
            if (index == 1) {
                seedGroup(db, group, device, member)
            } else {
                seedMember(db, group, member, device)
            }
            DeviceIdentity(device, group, member)
        }
    }
}
