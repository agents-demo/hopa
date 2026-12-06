package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import java.util.UUID

class InMemoryBoardStoreTest : BoardStoreContract() {
    private val memory = InMemoryBoardStore()

    override val store: BoardStore = memory

    override fun reopened(): BoardStore = store

    override fun seedGroup(devices: Int): List<DeviceIdentity> {
        val group = UUID.randomUUID().toString()
        return List(devices) {
            DeviceIdentity(UUID.randomUUID().toString(), group, UUID.randomUUID().toString())
        }
    }

    override fun setPermissions(device: DeviceIdentity, permissions: Set<String>) =
        memory.registerDevice(device.groupId, device.deviceId, device.memberId, permissions)
}
