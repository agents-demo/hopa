package com.hopa.backend.gateway

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.MapDirectory
import com.hopa.backend.harness.MapMembership
import com.hopa.backend.harness.bodyString
import com.hopa.backend.module
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.tasks.InMemoryTaskStore
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/**
 * `groupId` on a frame (week 4, R17/R18): a member may act in a group the
 * token does not name, a stranger is refused before any handler work, and a
 * device in one group never hears a task created in another.
 */
class GatewayGroupTest {
    private val groupA = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private val groupB = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"

    private fun identity(device: String, group: String, member: String, account: String? = null) =
        DeviceIdentity(device, group, member, account)

    private fun config(
        identities: List<DeviceIdentity>,
        membership: MapMembership = MapMembership(emptyMap()),
        tasks: InMemoryTaskStore = InMemoryTaskStore(),
    ): ServerConfig = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(identities.associateBy { "tok-${it.deviceId}" }),
        devices = MapDirectory(identities.associateBy { it.deviceId }),
        membership = membership,
        tasks = tasks,
    )

    private fun taskCreate(to: String, groupId: String? = null): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "task.create",
        ts = 1,
        to = to,
        groupId = groupId,
        body = buildJsonObject { put("goal", "open the settings app") },
    )

    private suspend fun online(http: io.ktor.client.HttpClient, identity: DeviceIdentity): FakeDevice =
        FakeDevice(identity.deviceId, "tok-${identity.deviceId}").also {
            it.connect(http)
            it.send(
                Envelope(
                    v = 1,
                    id = UUID.randomUUID().toString(),
                    type = "device.hello",
                    ts = 1,
                    from = identity.deviceId,
                ),
            )
            it.expect("device.hello.ack")
        }

    @Test
    fun `a frame naming a foreign group is refused before delivery`() = testApplication {
        val ana = identity("dev-a", groupA, "mem-a", account = "acc-a")
        val ben = identity("dev-b", groupB, "mem-b")
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana)
        val benSocket = online(http, ben)

        anaSocket.send(taskCreate(ben.deviceId, groupB))

        val error = anaSocket.expect("error")
        assertEquals("E_TENANT", error.bodyString("code"))
        benSocket.expectNothing("task.create")
    }

    @Test
    fun `an account member may create a task in its second group`() = testApplication {
        val ana = identity("dev-a", groupA, "mem-a", account = "acc-a")
        val ben = identity("dev-b", groupB, "mem-b")
        val tasks = InMemoryTaskStore()
        application {
            module(
                config(
                    listOf(ana, ben),
                    membership = MapMembership(mapOf("acc-a" to setOf(groupA, groupB))),
                    tasks = tasks,
                ),
            )
        }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana)
        val benSocket = online(http, ben)

        anaSocket.send(taskCreate(ben.deviceId, groupB))

        val ack = anaSocket.expect("task.ack")
        val taskId = ack.bodyString("task")!!
        val stored = tasks.find(taskId, groupB)
        assertNotNull(stored, "the task is stored in the resolved group")
        assertEquals("member-of-$groupB", stored!!.memberId, "the task must use the named group's member row")
        assertEquals(null, tasks.find(taskId, groupA))
        val delivered = benSocket.expect("task.create")
        assertEquals(ben.deviceId, delivered.to)
    }

    @Test
    fun `a device in A never receives a frame created in B`() = testApplication {
        val ana = identity("dev-a", groupA, "mem-a")
        val ben = identity("dev-b", groupB, "mem-b")
        val cai = identity("dev-c", groupB, "mem-c")
        application { module(config(listOf(ana, ben, cai))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana)
        val benSocket = online(http, ben)
        val caiSocket = online(http, cai)

        benSocket.send(taskCreate(cai.deviceId, groupB))

        assertEquals(cai.deviceId, caiSocket.expect("task.create").to)
        anaSocket.expectNothing("task.create")
        anaSocket.expectNothing("task.ack")
    }
}
