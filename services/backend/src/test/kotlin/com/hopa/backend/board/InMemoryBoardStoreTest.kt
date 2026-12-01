package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import java.util.UUID

class InMemoryBoardStoreTest : BoardStoreContract() {
    private val memory = InMemoryBoardStore()

    override val store: BoardStore = memory

    override fun reopened(): BoardStore = store

    override fun household(devices: Int): List<DeviceIdentity> {
        val household = UUID.randomUUID().toString()
        return List(devices) {
            DeviceIdentity(UUID.randomUUID().toString(), household, UUID.randomUUID().toString())
        }
    }

    override fun setPermissions(device: DeviceIdentity, permissions: Set<String>) =
        memory.registerDevice(device.householdId, device.deviceId, device.memberId, permissions)
}
