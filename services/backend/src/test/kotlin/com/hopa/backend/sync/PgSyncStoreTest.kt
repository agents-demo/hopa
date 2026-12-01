package com.hopa.backend.sync

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import com.hopa.backend.harness.seedMember
import com.hopa.backend.store.PgSyncStore
import java.util.UUID

class PgSyncStoreTest : SyncStoreContract() {
    private val db = PostgresHarness.appDatabase()

    override val store: SyncStore = PgSyncStore(db)

    /** A second store over the same database: what a reconnect or a restart sees. */
    override fun reopened(): SyncStore = PgSyncStore(db)

    override fun household(devices: Int): List<DeviceIdentity> {
        val household = newHousehold()
        return (1..devices).map { index ->
            val device = newDevice()
            val member = UUID.randomUUID().toString()
            if (index == 1) {
                seedHousehold(db, household, device, member)
            } else {
                seedMember(db, household, member, device)
            }
            DeviceIdentity(device, household, member)
        }
    }
}
