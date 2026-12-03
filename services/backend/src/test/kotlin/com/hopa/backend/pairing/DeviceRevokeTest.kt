package com.hopa.backend.pairing

import com.hopa.backend.ServerConfig
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.bodyString
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Device inventory and revocation under R9/R10: one tenant transaction cuts the
 * token family and the wrap, then the live socket is kicked inside five seconds.
 */
class DeviceRevokeTest {
    private val db = PostgresHarness.appDatabase()
    private val clock = AtomicLong(System.currentTimeMillis())
    private lateinit var auth: PgAuth
    private lateinit var tokens: TokenIssuer
    private lateinit var registry: DeviceRegistry

    @BeforeEach
    fun setUp() {
        auth = PgAuth(db, clock = clock::get)
        tokens = TokenIssuer(db, clock = clock::get, onRevoke = { deviceId, _ -> auth.revoke(deviceId) })
        registry = DeviceRegistry()
    }

    private fun config() = ServerConfig(
        version = "0.1.0",
        auth = auth,
        devices = PgDevices(db),
        tokenIssuer = tokens,
        registry = registry,
        boardStore = PgBoardStore(db),
        membership = PgGroupMembership(db),
    )

    private data class Paired(
        val group: String,
        val member: String,
        val phone: String,
        val phoneAccess: String,
        val pc: String,
        val pcAccess: String,
        val pcRefresh: String,
        val phoneKey: ByteArray,
        val pcKey: ByteArray,
    )

    private val wrap = ByteArray(60) { index -> (index * 5 + 3).toByte() }

    /** A group with a phone and a PC, a wrap for the PC and tokens for both. */
    private fun seed(): Paired {
        val group = newGroup()
        val member = UUID.randomUUID().toString()
        val phone = newDevice()
        val pc = newDevice()
        val phoneKey = ByteArray(32) { (it + 1).toByte() }
        val pcKey = ByteArray(32) { (it + 101).toByte() }
        seedGroup(db, group, phone, member)
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "update devices set public_key = ?, alg = 'x25519' where id = ?::uuid",
            ).use {
                it.setBytes(1, phoneKey)
                it.setString(2, phone)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name, public_key, alg) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'windows', 'Studio', ?, 'x25519')",
            ).use {
                it.setString(1, pc)
                it.setString(2, group)
                it.setString(3, member)
                it.setBytes(4, pcKey)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into personal_key_wraps(group_id, device_id, wrapped_key) " +
                    "values (?::uuid, ?::uuid, ?)",
            ).use {
                it.setString(1, group)
                it.setString(2, pc)
                it.setBytes(3, wrap)
                it.executeUpdate()
            }
        }
        return Paired(
            group = group,
            member = member,
            phone = phone,
            phoneAccess = tokens.issueAccess(phone, group, member).token,
            pc = pc,
            pcAccess = tokens.issueAccess(pc, group, member).token,
            pcRefresh = tokens.issueRefresh(pc, group).token,
            phoneKey = phoneKey,
            pcKey = pcKey,
        )
    }

    private data class OtherDevice(val group: String, val device: String, val access: String)

    private fun seedOther(): OtherDevice {
        val group = newGroup()
        val member = UUID.randomUUID().toString()
        val device = newDevice()
        seedGroup(db, group, device, member)
        return OtherDevice(group, device, tokens.issueAccess(device, group, member).token)
    }

    private data class PersonalSpace(
        val personalGroup: String,
        val phone: String,
        val phoneAccess: String,
        val pc: String,
        val pcRefresh: String,
        val sharedGroups: List<String>,
    )

    /**
     * A personal space with a phone and a PC, whose account is also a member of
     * two shared groups. The PC holds a personal wrap, a `private` wrap in the
     * first shared group and a `shared` epoch-0 wrap in both; the phone holds a
     * `shared` wrap in each, so a revoke has rows to leave alone too.
     */
    private fun seedPersonalSpace(): PersonalSpace {
        val account = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, account)
                it.setString(2, "+1555" + account.replace("-", "").take(10))
                it.executeUpdate()
            }
        }

        val sharedGroups = List(2) { index ->
            val group = newGroup()
            val member = UUID.randomUUID().toString()
            db.tenant(group) { connection ->
                connection.prepareStatement(
                    "insert into groups(id, name, kind, type) values (?::uuid, 'Home', 'shared', 'family')",
                ).use {
                    it.setString(1, group)
                    it.executeUpdate()
                }
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name, account_id) " +
                        "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
                ).use {
                    it.setString(1, member)
                    it.setString(2, group)
                    it.setString(3, account)
                    it.executeUpdate()
                }
                if (index == 0) {
                    connection.prepareStatement(
                        "insert into member_permissions(group_id, member_id, permission) " +
                            "values (?::uuid, ?::uuid, 'board.private')",
                    ).use {
                        it.setString(1, group)
                        it.setString(2, member)
                        it.executeUpdate()
                    }
                }
            }
            group
        }

        val personalGroup = newGroup()
        val personalMember = UUID.randomUUID().toString()
        val phone = newDevice()
        val pc = newDevice()
        val phoneKey = ByteArray(32) { (it + 1).toByte() }
        val pcKey = ByteArray(32) { (it + 101).toByte() }
        db.tenant(personalGroup) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, owner_account_id) " +
                    "values (?::uuid, 'Me', 'personal', ?::uuid)",
            ).use {
                it.setString(1, personalGroup)
                it.setString(2, account)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
            ).use {
                it.setString(1, personalMember)
                it.setString(2, personalGroup)
                it.setString(3, account)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name, public_key, alg) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Phone', ?, 'x25519')",
            ).use {
                it.setString(1, phone)
                it.setString(2, personalGroup)
                it.setString(3, personalMember)
                it.setBytes(4, phoneKey)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name, public_key, alg) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'windows', 'Studio', ?, 'x25519')",
            ).use {
                it.setString(1, pc)
                it.setString(2, personalGroup)
                it.setString(3, personalMember)
                it.setBytes(4, pcKey)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into personal_key_wraps(group_id, device_id, wrapped_key) " +
                    "values (?::uuid, ?::uuid, ?)",
            ).use {
                it.setString(1, personalGroup)
                it.setString(2, pc)
                it.setBytes(3, wrap)
                it.executeUpdate()
            }
        }

        insertScopeWrap(sharedGroups[0], "private", 1, pc)
        insertScopeWrap(sharedGroups[0], "shared", 0, pc)
        insertScopeWrap(sharedGroups[0], "shared", 0, phone)
        insertScopeWrap(sharedGroups[1], "shared", 0, pc)
        insertScopeWrap(sharedGroups[1], "shared", 0, phone)

        return PersonalSpace(
            personalGroup = personalGroup,
            phone = phone,
            phoneAccess = tokens.issueAccess(phone, personalGroup, personalMember).token,
            pc = pc,
            pcRefresh = tokens.issueRefresh(pc, personalGroup).token,
            sharedGroups = sharedGroups,
        )
    }

    private fun insertScopeWrap(group: String, scope: String, epoch: Int, device: String) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                    "values (?::uuid, ?, ?, ?::uuid, ?)",
            ).use {
                it.setString(1, group)
                it.setString(2, scope)
                it.setInt(3, epoch)
                it.setString(4, device)
                it.setBytes(5, wrap)
                it.executeUpdate()
            }
        }
    }

    private fun hello(deviceId: String) = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "device.hello",
        ts = 0,
        from = deviceId,
        body = buildJsonObject {
            put("platform", "windows")
            put("name", "Studio")
            put("appVersion", "0.1.0")
        },
    )

    private suspend fun HttpClient.devices(bearer: String): HttpResponse =
        get("/v1/devices") { header(HttpHeaders.Authorization, "Bearer $bearer") }

    private suspend fun HttpClient.revoke(bearer: String, id: String): HttpResponse =
        delete("/v1/devices/$id") { header(HttpHeaders.Authorization, "Bearer $bearer") }

    private suspend fun HttpClient.refresh(token: String): HttpResponse =
        post("/v1/token/refresh") {
            contentType(ContentType.Application.Json)
            setBody("""{"refreshToken":"$token"}""")
        }

    private suspend fun bodyOf(response: HttpResponse): JsonObject =
        Json.parseToJsonElement(response.bodyAsText()).jsonObject

    private suspend fun devicesOf(response: HttpResponse): List<JsonObject> =
        Json.parseToJsonElement(response.bodyAsText()).jsonArray.map { it.jsonObject }

    private suspend fun errorCode(response: HttpResponse): String =
        bodyOf(response)["code"]!!.jsonPrimitive.content

    private fun JsonObject.id(): String = this["id"]!!.jsonPrimitive.content

    private fun JsonObject.current(): Boolean = this["current"]!!.jsonPrimitive.boolean

    private fun JsonObject.revokedAt(): String? =
        this["revokedAt"]?.jsonPrimitive?.content

    private fun count(group: String, sql: String, bind: String): Int =
        db.tenant(group) { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.setString(1, bind)
                statement.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }

    private fun wrapCount(group: String, device: String): Int =
        count(group, "select count(*) from personal_key_wraps where device_id = ?::uuid", device)

    /** Every `scope_key_wraps` row for [device], read group by group (RLS scopes each read). */
    private fun scopeWrapCount(groups: List<String>, device: String): Int =
        groups.sumOf { group ->
            count(group, "select count(*) from scope_key_wraps where device_id = ?::uuid", device)
        }

    private fun accessCount(group: String, device: String): Int =
        count(group, "select count(*) from access_tokens where device_id = ?::uuid", device)

    private fun liveRefreshCount(group: String, device: String): Int =
        count(
            group,
            "select count(*) from refresh_tokens where device_id = ?::uuid and revoked_at is null",
            device,
        )

    private fun revokedAt(group: String, device: String): String? =
        db.tenant(group) { connection ->
            connection.prepareStatement("select revoked_at from devices where id = ?::uuid").use {
                it.setString(1, device)
                it.executeQuery().use { rows ->
                    if (!rows.next()) null else rows.getTimestamp(1)?.toInstant()?.toString()
                }
            }
        }

    /** The handler's finally runs just after the client sees the close frame. */
    private suspend fun awaitOffline(deviceId: String, timeoutMs: Long = 5_000) {
        try {
            withTimeout(timeoutMs) {
                while (registry.online(deviceId) || registry.connected(deviceId)) {
                    delay(10)
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            throw AssertionError(
                "$deviceId: registry still reports the device connected/online",
                timeout,
            )
        }
    }

    @Test
    fun `the device list is group scoped and marks the caller`() = testApplication {
        application { module(config()) }
        val paired = seed()
        val stranger = seedOther()

        val response = client.devices(paired.phoneAccess)

        assertEquals(HttpStatusCode.OK, response.status)
        val listed = devicesOf(response)
        assertEquals(2, listed.size)
        assertEquals(setOf(paired.phone, paired.pc), listed.map { it.id() }.toSet())
        assertFalse(listed.any { it.id() == stranger.device })
        assertTrue(listed.single { it.id() == paired.phone }.current())
        assertFalse(listed.single { it.id() == paired.pc }.current())
        listed.forEach { assertNull(it.revokedAt()) }
        // Whose device it is: a holder wraps the private key per member (D16).
        listed.forEach { assertEquals(paired.member, it["memberId"]!!.jsonPrimitive.content) }
        // R29: a live device's public key (base64url, no padding) is visible.
        assertEquals(
            Base64.getUrlEncoder().withoutPadding().encodeToString(paired.phoneKey),
            listed.single { it.id() == paired.phone }["publicKey"]!!.jsonPrimitive.content,
        )
        assertEquals(
            Base64.getUrlEncoder().withoutPadding().encodeToString(paired.pcKey),
            listed.single { it.id() == paired.pc }["publicKey"]!!.jsonPrimitive.content,
        )

        // The order is deterministic across calls.
        assertEquals(listed.map { it.id() }, devicesOf(client.devices(paired.phoneAccess)).map { it.id() })
    }

    @Test
    fun `revoking a connected device closes the socket within five seconds and cuts every credential`() =
        testApplication {
            application { module(config()) }
            val paired = seed()
            val http = createClient { install(WebSockets) }
            val socket = FakeDevice(paired.pc, paired.pcAccess)
            socket.connect(http)
            socket.send(hello(paired.pc))
            socket.expect("device.hello.ack")

            val revoked = client.revoke(paired.phoneAccess, paired.pc)

            assertEquals(HttpStatusCode.NoContent, revoked.status)
            socket.awaitClosed(5_000)
            awaitOffline(paired.pc)
            assertFalse(registry.online(paired.pc))
            assertFalse(registry.connected(paired.pc))

            // The deleted access token cannot open a new gateway socket.
            val again = FakeDevice(paired.pc, paired.pcAccess)
            again.connect(http)
            assertEquals("E_AUTH", again.expect("error").bodyString("code"))

            // The refresh family is dead.
            val refresh = client.refresh(paired.pcRefresh)
            assertEquals(HttpStatusCode.Unauthorized, refresh.status)
            assertEquals("E_AUTH", errorCode(refresh))

            assertEquals(0, wrapCount(paired.group, paired.pc))
            assertEquals(0, accessCount(paired.group, paired.pc))
            assertEquals(0, liveRefreshCount(paired.group, paired.pc))

            // The row remains, now marked revoked, so the phone can still show it.
            val listed = devicesOf(client.devices(paired.phoneAccess))
            assertEquals(2, listed.size)
            val pc = listed.single { it.id() == paired.pc }
            assertFalse(pc.current())
            assertTrue(pc.revokedAt() != null, "the revoked device must stay listed with revokedAt")
            // A revoked device no longer publishes its key.
            assertNull(pc["publicKey"])

            // A repeat DELETE is idempotent and must not move the timestamp.
            val revokedFirst = revokedAt(paired.group, paired.pc)
            val againDeleted = client.revoke(paired.phoneAccess, paired.pc)
            assertEquals(HttpStatusCode.NoContent, againDeleted.status)
            assertEquals(revokedFirst, revokedAt(paired.group, paired.pc))
            assertEquals(0, wrapCount(paired.group, paired.pc))
            assertEquals(0, accessCount(paired.group, paired.pc))
        }

    @Test
    fun `revoking a device deletes its wraps in every group and refuses a new one`() = testApplication {
        application { module(config()) }
        val me = seedPersonalSpace()
        val groups = listOf(me.personalGroup) + me.sharedGroups

        // The PC holds a personal wrap, a private wrap in the first shared
        // group and a shared epoch-0 wrap in both; the phone has two shared
        // wraps of its own. All of them are visible before the revoke.
        assertEquals(1, wrapCount(me.personalGroup, me.pc))
        assertEquals(3, scopeWrapCount(me.sharedGroups, me.pc))
        assertEquals(2, scopeWrapCount(me.sharedGroups, me.phone))

        assertEquals(HttpStatusCode.NoContent, client.revoke(me.phoneAccess, me.pc).status)

        // Every wrap the revoked device held is gone, in every group.
        assertEquals(0, scopeWrapCount(groups, me.pc))
        assertEquals(0, wrapCount(me.personalGroup, me.pc))
        // The other device's wraps are untouched: the delete is per device.
        assertEquals(2, scopeWrapCount(me.sharedGroups, me.phone))

        // The tombstone stays and the device is listed as revoked.
        val pc = devicesOf(client.devices(me.phoneAccess)).single { it.id() == me.pc }
        assertTrue(pc.revokedAt() != null, "the revoked device must stay listed with revokedAt")
        assertNull(pc["publicKey"])

        // Its access token is gone and its refresh family is refused.
        assertEquals(0, accessCount(me.personalGroup, me.pc))
        val refresh = client.refresh(me.pcRefresh)
        assertEquals(HttpStatusCode.Unauthorized, refresh.status)
        assertEquals("E_AUTH", errorCode(refresh))

        // A holder cannot hand the revoked device a new shared wrap.
        val refused = client.post("/v1/scope-keys/shared?group=${me.sharedGroups.first()}") {
            header(HttpHeaders.Authorization, "Bearer ${me.phoneAccess}")
            contentType(ContentType.Application.Json)
            setBody(
                """{"deviceId":"${me.pc}","wrappedKey":"${Base64.getUrlEncoder().withoutPadding().encodeToString(wrap)}","keyEpoch":0}""",
            )
        }
        assertEquals(HttpStatusCode.NotFound, refused.status)
        assertEquals("E_TENANT", errorCode(refused))
        assertEquals(0, scopeWrapCount(groups, me.pc))
    }

    @Test
    fun `revoking another group's device is E_TENANT and changes nothing`() = testApplication {
        application { module(config()) }
        val paired = seed()
        val stranger = seedOther()

        val response = client.revoke(paired.phoneAccess, stranger.device)

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("E_TENANT", errorCode(response))
        assertNull(revokedAt(stranger.group, stranger.device))
        assertEquals(1, accessCount(stranger.group, stranger.device))
        assertEquals(1, wrapCount(paired.group, paired.pc))
        assertEquals(1, accessCount(paired.group, paired.pc))
    }

    @Test
    fun `a refresh family already rotated once is refused after revoke`() = testApplication {
        application { module(config()) }
        val paired = seed()
        val rotated = tokens.rotate(paired.pcRefresh) as RotateOutcome.Rotated

        assertEquals(HttpStatusCode.NoContent, client.revoke(paired.phoneAccess, paired.pc).status)

        // The surviving token of the rotated family is refused after revoke.
        val currentRefresh = client.refresh(rotated.refresh.token)
        assertEquals(HttpStatusCode.Unauthorized, currentRefresh.status)
        assertEquals("E_AUTH", errorCode(currentRefresh))

        // The pre-rotated token is refused too (the theft path must stay closed).
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.refresh(paired.pcRefresh).status,
        )

        val http = createClient { install(WebSockets) }
        val socket = FakeDevice(paired.pc, rotated.access.token)
        socket.connect(http)
        assertEquals("E_AUTH", socket.expect("error").bodyString("code"))
    }

    @Test
    fun `a malformed device id is E_SCHEMA and a missing bearer is E_AUTH`() = testApplication {
        application { module(config()) }
        val paired = seed()

        val malformed = client.revoke(paired.phoneAccess, "not-a-uuid")
        val anonymous = client.get("/v1/devices")

        assertEquals(HttpStatusCode.BadRequest, malformed.status)
        assertEquals("E_SCHEMA", errorCode(malformed))
        assertEquals(HttpStatusCode.Unauthorized, anonymous.status)
        assertEquals("E_AUTH", errorCode(anonymous))
        assertNull(revokedAt(paired.group, paired.pc))
    }
}
