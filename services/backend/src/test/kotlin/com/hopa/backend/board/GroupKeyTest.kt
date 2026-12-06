package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.accounts.AccountOutcome
import com.hopa.backend.accounts.AccountService
import com.hopa.backend.accounts.SignUpRequest
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups.HOLDER
import com.hopa.backend.board.BoardGroups.MANAGER
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The family group key as `scope_key_wraps` scope `shared` (ADR-0034 §3.13):
 * epoch 0, any member's device may receive it, and only a device holding the
 * current epoch may wrap. Covers the V12.2 backfill (wrapper unknown) and the
 * board op that must keep opening from it.
 */
class GroupKeyTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBoardStore(db)
    private val devices = PgDevices(db)
    private val service = BoardService(store)

    private fun config(group: List<DeviceIdentity>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
        devices = devices,
        boardStore = store,
        membership = PgGroupMembership(db),
    )

    private fun wrap(): ByteArray = Random.nextBytes(60)

    private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private suspend fun HttpClient.wrapFor(
        caller: DeviceIdentity,
        target: String,
        epoch: Int,
        group: String,
        wrapped: ByteArray = wrap(),
    ): HttpResponse = post("/v1/scope-keys/shared?group=$group") {
        header("Authorization", "Bearer tok-${caller.deviceId}")
        contentType(ContentType.Application.Json)
        setBody("""{"deviceId":"$target","wrappedKey":"${base64(wrapped)}","keyEpoch":$epoch}""")
    }

    private suspend fun HttpClient.keyOf(device: DeviceIdentity, group: String): HttpResponse =
        get("/v1/scope-keys/shared?group=$group") {
            header("Authorization", "Bearer tok-${device.deviceId}")
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private fun JsonObject.code(): String = this["code"]!!.jsonPrimitive.content

    private fun clearSharedWraps(group: String) {
        db.tenant(group) { connection ->
            connection.createStatement().use { it.execute("delete from scope_key_wraps where scope = 'shared'") }
        }
    }

    @Test
    fun `a member bootstraps shared at epoch 0 and another reads the wrap`() = testApplication {
        val devicesInGroup = BoardGroups.seed(listOf(MANAGER, MEMBER))
        val (ana, ben) = devicesInGroup
        devicesInGroup.forEach(BoardGroups::linkAccount)
        val group = ana.groupId
        clearSharedWraps(group)
        application { module(config(devicesInGroup)) }

        val before = client.keyOf(ana, group)
        assertEquals(HttpStatusCode.NotFound, before.status)
        val missing = before.json()
        assertEquals("E_SCOPE", missing.code())
        assertEquals(JsonNull, missing["currentEpoch"] ?: JsonNull)
        assertEquals(0, missing["bootstrapEpoch"]!!.jsonPrimitive.int)

        val wrapped = wrap()
        val created = client.wrapFor(ana, ana.deviceId, 0, group, wrapped)
        assertEquals(HttpStatusCode.Created, created.status)
        assertTrue(created.json()["bootstrap"]!!.jsonPrimitive.boolean)
        assertEquals(0, created.json()["keyEpoch"]!!.jsonPrimitive.int)

        val read = client.keyOf(ana, group).json()
        assertEquals(0, read["keyEpoch"]!!.jsonPrimitive.int)
        assertEquals(ana.deviceId, read["wrapperDeviceId"]!!.jsonPrimitive.content)
        assertTrue(Base64.getUrlDecoder().decode(read["wrappedKey"]!!.jsonPrimitive.content).contentEquals(wrapped))

        // A member without board.private still receives the shared group key.
        assertEquals(HttpStatusCode.Created, client.wrapFor(ana, ben.deviceId, 0, group).status)
        assertEquals(ana.deviceId, client.keyOf(ben, group).json()["wrapperDeviceId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a shared append needs board write while a shared read needs only membership`() {
        val (writer, reader) = BoardGroups.seed(listOf(BoardGroups.MEMBER, BoardGroups.READER))
        val opId = UUID.randomUUID().toString()

        val refused = service.append(reader, opId, BoardScopes.SHARED, 0, BoardFrames.ciphertext())
        assertEquals("E_SCOPE", (refused as BoardResult.Failed).error.code)
        assertTrue(service.opsAfter(reader, BoardScopes.SHARED, 0) is BoardResult.Ok, "reading still needs only membership")

        assertTrue(service.append(writer, opId, BoardScopes.SHARED, 0, BoardFrames.ciphertext()) is BoardResult.Ok)
    }

    @Test
    fun `only a manager bootstraps the shared key`() {
        val member = BoardGroups.seed(listOf(MEMBER)).single()
        clearSharedWraps(member.groupId)

        val outcome = store.writeWrap(
            member.groupId,
            WrapRequest(BoardScopes.SHARED, member.deviceId, member.deviceId, 0, wrap()),
        )

        assertEquals("E_SCOPE", (outcome as WrapOutcome.Refused).error.code)
        assertNull(store.scopeKeyState(member.groupId, BoardScopes.SHARED).currentEpoch)
    }

    @Test
    fun `a lost shared epoch 0 is reported when wraps are gone but ops remain`() {
        val manager = BoardGroups.seed(listOf(MANAGER)).single()
        val group = manager.groupId
        store.append(
            group,
            NewBoardOp(UUID.randomUUID().toString(), BoardScopes.SHARED, manager.deviceId, manager.memberId, 0, BoardFrames.ciphertext()),
        )
        clearSharedWraps(group)

        val state = store.scopeKeyState(group, BoardScopes.SHARED)
        assertNull(state.currentEpoch)
        assertEquals(0, state.lostEpoch, "the old epoch-0 ops become unreadable")

        val outcome = store.writeWrap(
            group,
            WrapRequest(BoardScopes.SHARED, manager.deviceId, manager.deviceId, 0, wrap()),
        )
        assertTrue(outcome is WrapOutcome.Stored && outcome.bootstrap, outcome.toString())
        assertEquals(0, (outcome as WrapOutcome.Stored).lostEpoch)
    }

    @Test
    fun `a stale shared epoch is refused and the current one is required to append`() {
        val (ana, ben) = BoardGroups.seed(listOf(HOLDER, HOLDER))
        BoardGroups.linkAccount(ana)
        BoardGroups.linkAccount(ben)
        val group = ana.groupId

        assertEquals(
            "E_CONFLICT",
            (store.writeWrap(
                group,
                WrapRequest(BoardScopes.SHARED, ana.deviceId, ben.deviceId, 1, wrap()),
            ) as WrapOutcome.Refused).error.code,
        )
        assertEquals("E_SCOPE", (service.append(ana, UUID.randomUUID().toString(), BoardScopes.SHARED, 1, BoardFrames.ciphertext()) as BoardResult.Failed).error.code)
        val ok = service.append(ana, UUID.randomUUID().toString(), BoardScopes.SHARED, 0, BoardFrames.ciphertext())
        assertTrue(ok is BoardResult.Ok)
    }

    @Test
    fun `a device outside the group is refused even for shared`() = testApplication {
        val inside = BoardGroups.seed(listOf(HOLDER))
        val ana = inside.single()
        val stranger = BoardGroups.seed(listOf(HOLDER)).single()
        application { module(config(inside + stranger)) }

        val target = client.wrapFor(ana, stranger.deviceId, 0, ana.groupId)
        assertEquals(HttpStatusCode.NotFound, target.status)
        assertEquals("E_TENANT", target.json().code())

        // The stranger is not a member of Ana's group, so the group in the path is refused.
        val read = client.keyOf(stranger, ana.groupId)
        assertEquals(HttpStatusCode.NotFound, read.status)
        assertEquals("E_TENANT", read.json().code())
    }

    @Test
    fun `a backfilled epoch-0 wrap still opens a family board op`() {
        val (ana) = BoardGroups.seed(listOf(MEMBER))
        // BoardGroups.seed writes the V12.2 copy: scope shared, epoch 0, wrapper unknown.
        assertEquals(0, store.heldEpoch(ana.groupId, ana.deviceId, BoardScopes.SHARED))
        val state = store.scopeKeyState(ana.groupId, BoardScopes.SHARED)
        assertEquals(0, state.currentEpoch)
        assertNull(state.bootstrapEpoch)

        val opId = UUID.randomUUID().toString()
        assertTrue(service.append(ana, opId, BoardScopes.SHARED, 0, BoardFrames.ciphertext()) is BoardResult.Ok)
        assertEquals(listOf(opId), (service.opsAfter(ana, BoardScopes.SHARED, 0) as BoardResult.Ok).value.ops.map { it.opId })
    }

    @Test
    fun `a device without the current shared epoch cannot wrap or append`() {
        val (ana, ben) = BoardGroups.seed(listOf(HOLDER, HOLDER))
        BoardGroups.linkAccount(ana)
        BoardGroups.linkAccount(ben)
        val group = ana.groupId
        db.tenant(group) { connection ->
            connection.prepareStatement("delete from scope_key_wraps where scope = 'shared' and device_id = ?::uuid").use {
                it.setString(1, ana.deviceId)
                it.executeUpdate()
            }
        }

        val outcome = store.writeWrap(
            group,
            WrapRequest(BoardScopes.SHARED, ana.deviceId, ben.deviceId, 0, wrap()),
        )
        assertEquals("E_SCOPE", (outcome as WrapOutcome.Refused).error.code)

        val append = service.append(ana, UUID.randomUUID().toString(), BoardScopes.SHARED, 0, BoardFrames.ciphertext())
        assertEquals("E_SCOPE", (append as BoardResult.Failed).error.code)
    }

    @Test
    fun `a new account gets a personal group and no shared board key`() {
        val clock = System.currentTimeMillis()
        val accounts = AccountService(db, TokenIssuer(db, { clock }), clock = { clock })
        val phone = "+1555" + UUID.randomUUID().toString().filter(Char::isDigit).padStart(7, '0').take(7)
        val created = accounts.signUp(
            SignUpRequest(
                phone = phone,
                password = "correct horse battery staple",
                platform = "android",
                name = "New phone",
                publicKey = Base64.getEncoder().encodeToString(ByteArray(32) { 3 }),
                alg = "x25519",
                selfWrappedKey = Base64.getEncoder().encodeToString(ByteArray(60) { 4 }),
            ),
            remoteAddress = "198.51.100.77",
        ) as AccountOutcome.Ok
        val deviceId = created.value.deviceId
        val groupId = created.value.groupId
        val memberId = db.tenant(groupId) { connection ->
            connection.prepareStatement("select member_id::text from devices where id = ?::uuid").use {
                it.setString(1, deviceId)
                it.executeQuery().use { rows ->
                    check(rows.next())
                    rows.getString(1)
                }
            }
        }

        assertEquals(
            "personal",
            db.tenant(groupId) { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("select kind from groups").use { rows ->
                        rows.next()
                        rows.getString(1)
                    }
                }
            },
        )
        assertEquals(
            1,
            db.tenant(groupId) { connection ->
                connection.prepareStatement(
                    "select count(*) from personal_key_wraps where device_id = ?::uuid",
                ).use {
                    it.setString(1, deviceId)
                    it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
                }
            },
        )
        // No shared group was created, so no shared-scope key exists and the
        // account's board is empty until it creates or joins one (R35).
        assertNull(store.heldEpoch(groupId, deviceId, BoardScopes.SHARED))
        assertNull(store.scopeKeyState(groupId, BoardScopes.SHARED).currentEpoch)
        val identity = DeviceIdentity(deviceId, groupId, memberId, created.value.accountId)
        assertEquals(mapOf("shared" to 0L), service.head(identity))
        val append = service.append(identity, UUID.randomUUID().toString(), BoardScopes.SHARED, 0, BoardFrames.ciphertext())
        assertEquals("E_SCOPE", (append as BoardResult.Failed).error.code)
    }

    @Test
    fun `one device can hold shared epoch-0 wraps for two groups`() {
        val first = BoardGroups.seed(listOf(MEMBER)).single()
        val second = BoardGroups.seed(listOf(MEMBER)).single()

        store.putWrap(second.groupId, BoardScopes.SHARED, 0, first.deviceId, ByteArray(60) { 1 }, null)

        assertEquals(0, store.heldEpoch(first.groupId, first.deviceId, BoardScopes.SHARED))
        assertEquals(0, store.heldEpoch(second.groupId, first.deviceId, BoardScopes.SHARED))
    }

    @Test
    fun `a shared wrap authorizes a device that lives in its personal group`() {
        val sharedGroup = UUID.randomUUID().toString()
        val account = newAccount()
        val sharedMember = UUID.randomUUID().toString()
        val personalGroup = UUID.randomUUID().toString()
        val personalMember = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        db.tenant(sharedGroup) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'Family', 'shared', 'family')",
            ).use {
                it.setString(1, sharedGroup)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
            ).use {
                it.setString(1, sharedMember)
                it.setString(2, sharedGroup)
                it.setString(3, account)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) " +
                    "values (?::uuid, ?::uuid, 'group.manage')",
            ).use {
                it.setString(1, sharedGroup)
                it.setString(2, sharedMember)
                it.executeUpdate()
            }
        }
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
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'windows', 'PC')",
            ).use {
                it.setString(1, device)
                it.setString(2, personalGroup)
                it.setString(3, personalMember)
                it.executeUpdate()
            }
        }

        val stored = store.writeWrap(sharedGroup, WrapRequest(BoardScopes.SHARED, device, device, 0, wrap()))
        assertTrue(stored is WrapOutcome.Stored, "a member's device is authorized outside its group: $stored")
        assertEquals(0, store.heldEpoch(sharedGroup, device, BoardScopes.SHARED))

        val otherAccount = newAccount()
        val otherPersonal = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        val otherDevice = UUID.randomUUID().toString()
        db.tenant(otherPersonal) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, owner_account_id) " +
                    "values (?::uuid, 'Other', 'personal', ?::uuid)",
            ).use {
                it.setString(1, otherPersonal)
                it.setString(2, otherAccount)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Other', ?::uuid)",
            ).use {
                it.setString(1, otherMember)
                it.setString(2, otherPersonal)
                it.setString(3, otherAccount)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Phone')",
            ).use {
                it.setString(1, otherDevice)
                it.setString(2, otherPersonal)
                it.setString(3, otherMember)
                it.executeUpdate()
            }
        }

        val refused = store.writeWrap(sharedGroup, WrapRequest(BoardScopes.SHARED, device, otherDevice, 0, wrap()))
        assertEquals("E_TENANT", (refused as WrapOutcome.Refused).error.code)
    }

    @Test
    fun `a shared wrap names the wrapper's key even when the wrapper lives in a personal group`() {
        val sharedGroup = UUID.randomUUID().toString()
        val account = newAccount()
        val sharedMember = UUID.randomUUID().toString()
        val personalGroup = UUID.randomUUID().toString()
        val personalMember = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        val publicKey = Random.nextBytes(32)
        db.tenant(sharedGroup) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'Family', 'shared', 'family')",
            ).use {
                it.setString(1, sharedGroup)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
            ).use {
                it.setString(1, sharedMember)
                it.setString(2, sharedGroup)
                it.setString(3, account)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) " +
                    "values (?::uuid, ?::uuid, 'group.manage')",
            ).use {
                it.setString(1, sharedGroup)
                it.setString(2, sharedMember)
                it.executeUpdate()
            }
        }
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
                    "values (?::uuid, ?::uuid, ?::uuid, 'windows', 'PC', ?, 'x25519')",
            ).use {
                it.setString(1, device)
                it.setString(2, personalGroup)
                it.setString(3, personalMember)
                it.setBytes(4, publicKey)
                it.executeUpdate()
            }
        }

        val wrapped = wrap()
        store.putWrap(sharedGroup, BoardScopes.SHARED, 0, device, wrapped, device)

        val read = store.scopeKeyWrap(sharedGroup, device, BoardScopes.SHARED)
        assertEquals(device, read!!.wrapperDeviceId)
        assertTrue(read.wrapperPublicKey!!.contentEquals(publicKey), "the personal-group wrapper key must resolve")
    }

    @Test
    fun `a personal device with board private in a shared group bootstraps the private key there`() {
        val fixture = seedPersonalAndShared(permission = "board.private")
        val wrapped = wrap()

        val outcome = store.writeWrap(
            fixture.sharedGroup,
            WrapRequest(BoardScopes.PRIVATE, fixture.device, fixture.device, 1, wrapped),
        )
        assertTrue(outcome is WrapOutcome.Stored && outcome.bootstrap, "a board.private member bootstraps: $outcome")
        assertEquals(1, store.heldEpoch(fixture.sharedGroup, fixture.device, BoardScopes.PRIVATE))

        val read = store.scopeKeyWrap(fixture.sharedGroup, fixture.device, BoardScopes.PRIVATE)
        assertEquals(fixture.device, read!!.wrapperDeviceId)
        assertTrue(read.wrapperPublicKey!!.contentEquals(fixture.publicKey), "the personal-group wrapper key resolves")

        val identity = DeviceIdentity(fixture.device, fixture.sharedGroup, fixture.sharedMember, fixture.account)
        val opId = UUID.randomUUID().toString()
        assertTrue(
            service.append(identity, opId, BoardScopes.PRIVATE, 1, BoardFrames.ciphertext()) is BoardResult.Ok,
            "the personal device may append private ops in the named shared group",
        )
        assertEquals(
            listOf(opId),
            (service.opsAfter(identity, BoardScopes.PRIVATE, 0) as BoardResult.Ok).value.ops.map { it.opId },
        )
    }

    @Test
    fun `a personal device without board private is refused for the shared group's private key`() {
        val fixture = seedPersonalAndShared(permission = null)

        val outcome = store.writeWrap(
            fixture.sharedGroup,
            WrapRequest(BoardScopes.PRIVATE, fixture.device, fixture.device, 1, wrap()),
        )

        assertEquals("E_SCOPE", (outcome as WrapOutcome.Refused).error.code)
        assertNull(store.heldEpoch(fixture.sharedGroup, fixture.device, BoardScopes.PRIVATE))
        assertNull(store.scopeKeyWrap(fixture.sharedGroup, fixture.device, BoardScopes.PRIVATE))
    }

    @Test
    fun `an account-less founder still bootstraps the private key in its own shared group`() {
        val founder = BoardGroups.seed(listOf(HOLDER)).single()

        val outcome = store.writeWrap(
            founder.groupId,
            WrapRequest(BoardScopes.PRIVATE, founder.deviceId, founder.deviceId, 1, wrap()),
        )

        assertTrue(outcome is WrapOutcome.Stored, "an account-less founder still holds the private scope: $outcome")
        assertEquals(1, store.heldEpoch(founder.groupId, founder.deviceId, BoardScopes.PRIVATE))
    }

    private data class PersonalShared(
        val sharedGroup: String,
        val sharedMember: String,
        val account: String,
        val device: String,
        val publicKey: ByteArray,
    )

    /** A personal device whose account is also a member of a shared group, with or without `board.private` there. */
    private fun seedPersonalAndShared(permission: String?): PersonalShared {
        val account = newAccount()
        val sharedGroup = UUID.randomUUID().toString()
        val sharedMember = UUID.randomUUID().toString()
        db.tenant(sharedGroup) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'Family', 'shared', 'family')",
            ).use {
                it.setString(1, sharedGroup)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
            ).use {
                it.setString(1, sharedMember)
                it.setString(2, sharedGroup)
                it.setString(3, account)
                it.executeUpdate()
            }
            if (permission != null) {
                connection.prepareStatement(
                    "insert into member_permissions(group_id, member_id, permission) " +
                        "values (?::uuid, ?::uuid, ?)",
                ).use {
                    it.setString(1, sharedGroup)
                    it.setString(2, sharedMember)
                    it.setString(3, permission)
                    it.executeUpdate()
                }
            }
        }
        val personalGroup = UUID.randomUUID().toString()
        val personalMember = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        val publicKey = Random.nextBytes(32)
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
                    "values (?::uuid, ?::uuid, ?::uuid, 'windows', 'PC', ?, 'x25519')",
            ).use {
                it.setString(1, device)
                it.setString(2, personalGroup)
                it.setString(3, personalMember)
                it.setBytes(4, publicKey)
                it.executeUpdate()
            }
        }
        return PersonalShared(sharedGroup, sharedMember, account, device, publicKey)
    }

    private fun newAccount(): String {
        val id = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, id)
                it.setString(2, "+1555" + id.filter(Char::isDigit).padEnd(10, '0').take(10))
                it.executeUpdate()
            }
        }
        return id
    }
}
