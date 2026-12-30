package com.hopa.backend.identity

import com.hopa.backend.ServerConfig
import com.hopa.backend.accounts.AccountService
import com.hopa.backend.accounts.OtpService
import com.hopa.backend.accounts.SmsPort
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.module
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.personal.PgPersonalKeyStore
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
import java.nio.file.Files
import java.sql.Connection
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val TOKEN_CLOCK_MS = DmTestSigner.DEFAULT_NOW * 1000
private const val AUTH_ERROR_MESSAGE = "authentication failed"
private val PUBLIC_KEY = Base64.getEncoder().encodeToString(ByteArray(32) { 1 })
private val SELF_WRAPPED_KEY = Base64.getEncoder().encodeToString(ByteArray(60) { 7 })

private class RecordingSmsPort : SmsPort {
    val sent = mutableListOf<Pair<String, String>>()

    override fun send(to: String, code: String) {
        sent += to to code
    }
}

/**
 * US1 scenarios 1-6 for POST /v1/session/exchange and the auth-mode switch,
 * against the shared Testcontainers Postgres. Assertions are minted at test
 * time from the committed TEST-ONLY fixture seed.
 */
class ExchangeRoutesTest {
    private val db = PostgresHarness.appDatabase()
    private val signer = DmTestSigner()
    private val events = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
    private val log = com.hopa.backend.log.EventLog { name, fields -> events += name to fields }

    private data class Fixture(
        val config: ServerConfig,
        val clock: AtomicLong,
    )

    private fun dmFixture(smsEnabled: Boolean = false): Fixture {
        val clock = AtomicLong(TOKEN_CLOCK_MS)
        val tokens = TokenIssuer(db, clock::get)
        val accounts = AccountService(db, tokens, clock = clock::get)
        val verifier = DmAssertionVerifier(
            issuer = signer.issuer,
            keys = signer.jwks,
            clock = { Instant.ofEpochMilli(clock.get()) },
            log = log,
        )
        val exchange = ExchangeService(db, accounts, verifier, clock = clock::get)
        val sms = if (smsEnabled) RecordingSmsPort() else null
        val config = ServerConfig(
            version = "0.1.0",
            auth = PgAuth(db, clock = clock::get),
            authMode = AuthMode.DIGITALMATE,
            accounts = accounts,
            smsEnabled = smsEnabled,
            sms = sms,
            otp = if (smsEnabled && sms != null) OtpService(accounts, sms, clock = clock::get) else null,
            tokenIssuer = tokens,
            exchange = exchange,
            personalKeys = PgPersonalKeyStore(db),
            devices = PgDevices(db),
            log = log,
        )
        return Fixture(config, clock)
    }

    private fun digitalMateWithoutAccountsConfig(): ServerConfig {
        val clock = AtomicLong(TOKEN_CLOCK_MS)
        val tokens = TokenIssuer(db, clock::get)
        return ServerConfig(
            version = "0.1.0",
            authMode = AuthMode.DIGITALMATE,
            tokenIssuer = tokens,
            smsEnabled = false,
            otp = null,
            log = log,
        )
    }

    private fun standaloneConfig(): ServerConfig {
        val clock = AtomicLong(TOKEN_CLOCK_MS)
        val tokens = TokenIssuer(db, clock::get)
        val accounts = AccountService(db, tokens, clock = clock::get)
        return ServerConfig(
            version = "0.1.0",
            auth = PgAuth(db, clock = clock::get),
            accounts = accounts,
            tokenIssuer = tokens,
            personalKeys = PgPersonalKeyStore(db),
            log = log,
        )
    }

    private suspend fun HttpClient.exchange(
        assertion: String,
        platform: String = "android",
        name: String = "Pixel 8",
        publicKey: String = PUBLIC_KEY,
        alg: String = "x25519",
        selfWrappedKey: String? = SELF_WRAPPED_KEY,
        pushToken: String? = null,
        address: String = nextAddress(),
    ): HttpResponse = post("/v1/session/exchange") {
        header("X-Forwarded-For", address)
        contentType(ContentType.Application.Json)
        setBody(
            buildJsonObject {
                put("assertion", assertion)
                put("platform", platform)
                put("name", name)
                put("publicKey", publicKey)
                put("alg", alg)
                if (selfWrappedKey != null) put("selfWrappedKey", selfWrappedKey)
                if (pushToken != null) put("pushToken", pushToken)
            }.toString(),
        )
    }

    private suspend fun HttpClient.signUp(
        phone: String,
        address: String = nextAddress(),
    ): HttpResponse = post("/v1/accounts") {
        header("X-Forwarded-For", address)
        contentType(ContentType.Application.Json)
        setBody(
            buildJsonObject {
                put("phone", phone)
                put("password", "correct horse battery staple")
                put("platform", "android")
                put("name", "Pixel 9")
                put("publicKey", PUBLIC_KEY)
                put("alg", "x25519")
                put("selfWrappedKey", SELF_WRAPPED_KEY)
            }.toString(),
        )
    }

    private suspend fun HttpClient.refresh(refreshToken: String, address: String = nextAddress()): HttpResponse =
        post("/v1/token/refresh") {
            header("X-Forwarded-For", address)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("refreshToken", refreshToken) }.toString())
        }

    private suspend fun HttpClient.postRaw(path: String, body: String, address: String = nextAddress()): HttpResponse =
        post(path) {
            header("X-Forwarded-For", address)
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun bodyOf(response: HttpResponse): JsonObject {
        val text = response.bodyAsText()
        if (text.isBlank()) {
            return buildJsonObject {
                put("code", "")
                put("message", "")
                put("retryable", false)
            }
        }
        return Json.parseToJsonElement(text).jsonObject
    }

    private suspend fun errorCode(response: HttpResponse): String =
        bodyOf(response)["code"]!!.jsonPrimitive.content

    private fun globalCounts(): Map<String, Int> =
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            listOf(
                "accounts",
                "groups",
                "members",
                "devices",
                "personal_key_wraps",
                "account_identities",
                "assertion_uses",
                "access_tokens",
                "refresh_tokens",
            ).associateWith { table -> connection.singleInt("select count(*) from $table") }
        }

    private fun adminQueryInt(sql: String, vararg params: String): Int =
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement(sql).use { statement ->
                params.forEachIndexed { index, value -> statement.setString(index + 1, value) }
                statement.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }

    private fun Connection.singleInt(sql: String): Int =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> rows.next(); rows.getInt(1) }
        }

    private fun assertionUsesCount(jti: String): Int =
        adminQueryInt("select count(*) from assertion_uses where jti = ?", jti)

    private fun identityCount(subject: String): Int =
        adminQueryInt("select count(*) from account_identities where issuer = ? and subject = ?", signer.issuer, subject)

    private fun installDeviceFailureTrigger() {
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    create or replace function public.fail_exchange_device_insert() returns trigger as
                    'begin raise exception ''forced exchange device failure''; end;'
                    language plpgsql
                    """.trimIndent(),
                )
                statement.execute(
                    "create trigger fail_exchange_device_insert_trigger before insert on devices " +
                        "for each row execute function public.fail_exchange_device_insert()",
                )
            }
        }
    }

    private fun dropDeviceFailureTrigger() {
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("drop trigger if exists fail_exchange_device_insert_trigger on devices")
                statement.execute("drop function if exists public.fail_exchange_device_insert()")
            }
        }
    }

    @Test
    fun `US1 scenario 1 a new subject with an android self-wrap provisions everything and usable tokens`() =
        testApplication {
            val fx = dmFixture()
            application { module(fx.config) }
            val subject = DmTestSigner.uniqueSubject()
            val jti = DmTestSigner.newJti()
            val assertion = signer.assertion(subject, jti = jti, name = "DigitalMate User")

            val response = client.exchange(assertion, name = "Pixel 8")

            assertEquals(HttpStatusCode.OK, response.status)
            val body = bodyOf(response)
            val accountId = body["accountId"]!!.jsonPrimitive.content
            val deviceId = body["deviceId"]!!.jsonPrimitive.content
            val groupId = body["groupId"]!!.jsonPrimitive.content
            val accessToken = body["accessToken"]!!.jsonPrimitive.content
            val refreshToken = body["refreshToken"]!!.jsonPrimitive.content
            assertEquals("true", body["provisioned"]!!.jsonPrimitive.content)
            assertEquals("held", body["keyState"]!!.jsonPrimitive.content)
            assertTrue(accessToken.length >= 43)
            assertTrue(refreshToken.length >= 43)
            assertEquals(
                TOKEN_CLOCK_MS + 15 * 60 * 1000,
                Instant.parse(body["expiresAt"]!!.jsonPrimitive.content).toEpochMilli(),
            )
            assertFalse(body.containsKey("phone"))

            PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
                connection.prepareStatement(
                    "select phone, password_hash from accounts where id = ?::uuid",
                ).use { statement ->
                    statement.setString(1, accountId)
                    statement.executeQuery().use { rows ->
                        assertTrue(rows.next(), "account row must exist")
                        assertNull(rows.getString(1), "phone must be null")
                        assertNull(rows.getString(2), "password_hash must be null")
                    }
                }
            }

            db.tenant(groupId) { connection ->
                assertEquals(1, connection.singleInt("select count(*) from groups"))
                assertEquals(1, connection.singleInt("select count(*) from members"))
                assertEquals(1, connection.singleInt("select count(*) from devices"))
                assertEquals(0, connection.singleInt("select count(*) from scope_key_wraps"))
                assertEquals(1, connection.singleInt("select count(*) from personal_key_wraps"))
                assertEquals(2, connection.singleInt("select count(*) from member_permissions"))
                connection.prepareStatement(
                    "select name, kind, type, owner_account_id::text from groups where id = ?::uuid",
                ).use { statement ->
                    statement.setString(1, groupId)
                    statement.executeQuery().use { rows ->
                        assertTrue(rows.next())
                        assertEquals("DigitalMate User", rows.getString(1), "assertion name is the display name")
                        assertEquals("personal", rows.getString(2))
                        assertNull(rows.getString(3))
                        assertEquals(accountId, rows.getString(4))
                    }
                }
                connection.prepareStatement(
                    "select role, display_name, account_id::text from members where group_id = ?::uuid",
                ).use { statement ->
                    statement.setString(1, groupId)
                    statement.executeQuery().use { rows ->
                        assertTrue(rows.next())
                        assertEquals("owner", rows.getString(1))
                        assertEquals("DigitalMate User", rows.getString(2))
                        assertEquals(accountId, rows.getString(3))
                    }
                }
                connection.prepareStatement(
                    "select platform, name, member_id::text, public_key from devices where id = ?::uuid",
                ).use { statement ->
                    statement.setString(1, deviceId)
                    statement.executeQuery().use { rows ->
                        assertTrue(rows.next())
                        assertEquals("android", rows.getString(1))
                        assertEquals("Pixel 8", rows.getString(2), "device name is the request name")
                        assertEquals(Base64.getDecoder().decode(PUBLIC_KEY).toList(), rows.getBytes(4).toList())
                    }
                }
                connection.prepareStatement(
                    "select wrapped_key, wrapper_device_id::text from personal_key_wraps where device_id = ?::uuid",
                ).use { statement ->
                    statement.setString(1, deviceId)
                    statement.executeQuery().use { rows ->
                        assertTrue(rows.next())
                        assertEquals(
                            Base64.getDecoder().decode(SELF_WRAPPED_KEY).toList(),
                            rows.getBytes(1).toList(),
                        )
                        assertEquals(deviceId, rows.getString(2), "owner wrapper is the first device")
                    }
                }
            }

            assertEquals(
                1,
                adminQueryInt(
                    "select count(*) from account_identities where account_id = ?::uuid and issuer = ? and subject = ?",
                    accountId,
                    signer.issuer,
                    subject,
                ),
            )
            assertEquals(1, assertionUsesCount(jti))
            assertEquals(
                DmTestSigner.DEFAULT_NOW + 120 + 60,
                adminQueryInt("select extract(epoch from expires_at)::bigint from assertion_uses where jti = ?", jti).toLong(),
            )

            // Tokens work: the wrap is readable with the access token, and refresh rotates.
            val wrapResponse = client.get("/v1/personal-key-wraps") {
                header("Authorization", "Bearer $accessToken")
            }
            assertEquals(HttpStatusCode.OK, wrapResponse.status)
            val wrapBody = bodyOf(wrapResponse)
            assertEquals(deviceId, wrapBody["deviceId"]!!.jsonPrimitive.content)
            assertEquals(
                Base64.getDecoder().decode(SELF_WRAPPED_KEY).toList(),
                Base64.getUrlDecoder().decode(wrapBody["wrappedKey"]!!.jsonPrimitive.content).toList(),
            )
            assertEquals(deviceId, wrapBody["wrapperDeviceId"]!!.jsonPrimitive.content)

            val refreshed = client.refresh(refreshToken)
            assertEquals(HttpStatusCode.OK, refreshed.status)
            val refreshBody = bodyOf(refreshed)
            assertTrue(refreshBody["accessToken"]!!.jsonPrimitive.content.isNotEmpty())
            assertTrue(refreshBody["refreshToken"]!!.jsonPrimitive.content.isNotEmpty())
            assertNotEquals(refreshToken, refreshBody["refreshToken"]!!.jsonPrimitive.content)
        }

    @Test
    fun `display name uses the assertion name when present otherwise falls back to the request name`() =
        testApplication {
            val fx = dmFixture()
            application { module(fx.config) }

            val firstSubject = DmTestSigner.uniqueSubject()
            val first = client.exchange(
                signer.assertion(firstSubject, name = "Assertion Name"),
                name = "Request Name",
                address = nextAddress(),
            )
            assertEquals(HttpStatusCode.OK, first.status)
            val firstGroup = bodyOf(first)["groupId"]!!.jsonPrimitive.content
            db.tenant(firstGroup) { connection ->
                assertEquals(
                    "Assertion Name",
                    connection.prepareStatement("select name from groups").use { s ->
                        s.executeQuery().use { r -> r.next(); r.getString(1) }
                    },
                )
                assertEquals(
                    "Request Name",
                    connection.prepareStatement("select name from devices").use { s ->
                        s.executeQuery().use { r -> r.next(); r.getString(1) }
                    },
                )
            }

            val blankNameSubject = DmTestSigner.uniqueSubject()
            val second = client.exchange(
                signer.assertion(blankNameSubject, name = ""),
                name = "Fallback Phone",
                address = nextAddress(),
            )
            assertEquals(HttpStatusCode.OK, second.status)
            val secondGroup = bodyOf(second)["groupId"]!!.jsonPrimitive.content
            db.tenant(secondGroup) { connection ->
                assertEquals(
                    "Fallback Phone",
                    connection.prepareStatement("select name from groups").use { s ->
                        s.executeQuery().use { r -> r.next(); r.getString(1) }
                    },
                )
                assertEquals(
                    "Fallback Phone",
                    connection.prepareStatement("select display_name from members").use { s ->
                        s.executeQuery().use { r -> r.next(); r.getString(1) }
                    },
                )
            }
        }

    @Test
    fun `US1 scenario 2 a new subject without an android self-wrap is E_FIRST_DEVICE and writes nothing`() =
        testApplication {
            val fx = dmFixture()
            application { module(fx.config) }
            val before = globalCounts()

            val missingWrap = DmTestSigner.uniqueSubject()
            val missingJti = DmTestSigner.newJti()
            val missing = client.exchange(
                signer.assertion(missingWrap, jti = missingJti),
                platform = "android",
                selfWrappedKey = null,
            )
            assertEquals(HttpStatusCode.Conflict, missing.status)
            assertEquals("E_FIRST_DEVICE", errorCode(missing))

            val windows = DmTestSigner.uniqueSubject()
            val windowsJti = DmTestSigner.newJti()
            val windowsResponse = client.exchange(
                signer.assertion(windows, jti = windowsJti),
                platform = "windows",
                selfWrappedKey = SELF_WRAPPED_KEY,
            )
            assertEquals(HttpStatusCode.Conflict, windowsResponse.status)
            assertEquals("E_FIRST_DEVICE", errorCode(windowsResponse))

            val server = DmTestSigner.uniqueSubject()
            val serverJti = DmTestSigner.newJti()
            val serverResponse = client.exchange(
                signer.assertion(server, jti = serverJti),
                platform = "digitalmate-server",
                selfWrappedKey = SELF_WRAPPED_KEY,
            )
            assertEquals(HttpStatusCode.Conflict, serverResponse.status)
            assertEquals("E_FIRST_DEVICE", errorCode(serverResponse))

            assertEquals(before, globalCounts(), "a refused first device must write nothing")
            assertEquals(0, assertionUsesCount(missingJti))
            assertEquals(0, assertionUsesCount(windowsJti))
            assertEquals(0, assertionUsesCount(serverJti))
            assertEquals(0, identityCount(missingWrap))
            assertEquals(0, identityCount(windows))
            assertEquals(0, identityCount(server))
        }

    @Test
    fun `US1 scenario 3 an existing subject gets a waiting device and no wrap in the same personal group`() =
        testApplication {
            val fx = dmFixture()
            application { module(fx.config) }
            val subject = DmTestSigner.uniqueSubject()
            val firstJti = DmTestSigner.newJti()
            val first = client.exchange(
                signer.assertion(subject, jti = firstJti, name = "Phone Owner"),
                name = "Pixel 8",
            )
            assertEquals(HttpStatusCode.OK, first.status)
            val firstBody = bodyOf(first)
            val accountId = firstBody["accountId"]!!.jsonPrimitive.content
            val groupId = firstBody["groupId"]!!.jsonPrimitive.content
            val firstDevice = firstBody["deviceId"]!!.jsonPrimitive.content

            val androidJti = DmTestSigner.newJti()
            val android = client.exchange(
                signer.assertion(subject, jti = androidJti),
                platform = "android",
                selfWrappedKey = null,
            )
            assertEquals(HttpStatusCode.OK, android.status)
            val androidBody = bodyOf(android)
            assertEquals("false", androidBody["provisioned"]!!.jsonPrimitive.content)
            assertEquals("waiting", androidBody["keyState"]!!.jsonPrimitive.content)
            assertEquals(accountId, androidBody["accountId"]!!.jsonPrimitive.content)
            assertEquals(groupId, androidBody["groupId"]!!.jsonPrimitive.content)
            val androidDevice = androidBody["deviceId"]!!.jsonPrimitive.content
            assertNotEquals(firstDevice, androidDevice)

            val serverJti = DmTestSigner.newJti()
            val server = client.exchange(
                signer.assertion(subject, jti = serverJti),
                platform = "digitalmate-server",
                name = "DigitalMate server",
                selfWrappedKey = null,
            )
            assertEquals(HttpStatusCode.OK, server.status)
            val serverBody = bodyOf(server)
            assertEquals("false", serverBody["provisioned"]!!.jsonPrimitive.content)
            assertEquals("waiting", serverBody["keyState"]!!.jsonPrimitive.content)
            assertEquals(accountId, serverBody["accountId"]!!.jsonPrimitive.content)
            assertEquals(groupId, serverBody["groupId"]!!.jsonPrimitive.content)
            val serverDevice = serverBody["deviceId"]!!.jsonPrimitive.content

            db.tenant(groupId) { connection ->
                assertEquals(3, connection.singleInt("select count(*) from devices"))
                assertEquals(1, connection.singleInt("select count(*) from personal_key_wraps"))
                connection.prepareStatement(
                    "select platform from devices where id = ?::uuid",
                ).use { statement ->
                    statement.setString(1, serverDevice)
                    statement.executeQuery().use { rows ->
                        assertTrue(rows.next())
                        assertEquals("digitalmate-server", rows.getString(1))
                    }
                }
            }
            assertEquals(1, identityCount(subject))
            assertEquals(1, assertionUsesCount(firstJti))
            assertEquals(1, assertionUsesCount(androidJti))
            assertEquals(1, assertionUsesCount(serverJti))

            val androidWraps = client.get("/v1/personal-key-wraps") {
                header("Authorization", "Bearer ${androidBody["accessToken"]!!.jsonPrimitive.content}")
            }
            assertEquals(HttpStatusCode.NotFound, androidWraps.status)
            assertEquals("E_KEY", errorCode(androidWraps))
            val serverWraps = client.get("/v1/personal-key-wraps") {
                header("Authorization", "Bearer ${serverBody["accessToken"]!!.jsonPrimitive.content}")
            }
            assertEquals(HttpStatusCode.NotFound, serverWraps.status)
            assertEquals("E_KEY", errorCode(serverWraps))

            // A self-wrap on an existing account is E_SCHEMA and writes nothing at all.
            val before = globalCounts()
            val selfWrapJti = DmTestSigner.newJti()
            val selfWrap = client.exchange(
                signer.assertion(subject, jti = selfWrapJti),
                platform = "android",
                selfWrappedKey = SELF_WRAPPED_KEY,
            )
            assertEquals(HttpStatusCode.BadRequest, selfWrap.status)
            assertEquals("E_SCHEMA", errorCode(selfWrap))
            assertEquals(before, globalCounts(), "selfWrappedKey on an existing account must write nothing")
            assertEquals(0, assertionUsesCount(selfWrapJti))
        }

    @Test
    fun `US1 scenario 4 invalid assertions answer uniform E_AUTH and write nothing`() = testApplication {
        val fx = dmFixture()
        application { module(fx.config) }
        val before = globalCounts()
        val invalidCases = listOf(
            "malformed-jws",
            "wrong-issuer",
            "wrong-audience",
            "bad-signature",
            "unknown-kid",
            "expired-beyond-leeway",
        )

        for (name in invalidCases) {
            val assertion = signer.fixtureCaseAssertion(name)
            val response = client.exchange(assertion, selfWrappedKey = null, address = nextAddress())
            assertEquals(HttpStatusCode.Unauthorized, response.status, name)
            val body = bodyOf(response)
            assertEquals("E_AUTH", body["code"]!!.jsonPrimitive.content, name)
            assertEquals(AUTH_ERROR_MESSAGE, body["message"]!!.jsonPrimitive.content, name)
            val text = response.bodyAsText()
            assertFalse(text.contains(assertion), "$name must not echo the assertion")
            assertFalse(text.contains("reason", ignoreCase = true), "$name must not expose a reason")
            assertFalse(text.contains("signature", ignoreCase = true), "$name must not expose a detail")
        }

        assertEquals(before, globalCounts(), "invalid assertions must write nothing")
        assertEquals(0, assertionUsesCount("a1b2c3d4e5f60718293a4b5c"))
        assertTrue(events.isNotEmpty(), "the verifier should log rejection reasons")
        for ((_, fields) in events) {
            for (value in fields.values) {
                assertFalse(value.contains("local-principal"), "raw subject must never be logged")
                assertFalse(value.contains("attacker-sub"), "raw subject must never be logged")
                assertFalse(value.contains("eyJ"), "assertion must never be logged")
            }
        }
    }

    @Test
    fun `an identity-backed account without a personal space still answers uniform E_AUTH`() = testApplication {
        val fx = dmFixture()
        application { module(fx.config) }
        val subject = DmTestSigner.uniqueSubject()
        val first = client.exchange(signer.assertion(subject), platform = "android")
        assertEquals(HttpStatusCode.OK, first.status)
        val groupId = bodyOf(first)["groupId"]!!.jsonPrimitive.content

        // Corrupt data: remove the account's personal group while its
        // account_identities row remains. An unauthenticated caller who guesses
        // the (issuer, subject) must still see the uniform 401 E_AUTH.
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement("delete from groups where id = ?::uuid").use {
                it.setString(1, groupId)
                assertEquals(1, it.executeUpdate())
            }
        }
        val before = globalCounts()
        val jti = DmTestSigner.newJti()
        val response = client.exchange(
            signer.assertion(subject, jti = jti),
            platform = "android",
            selfWrappedKey = null,
        )

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        val body = bodyOf(response)
        assertEquals("E_AUTH", body["code"]!!.jsonPrimitive.content)
        assertEquals(AUTH_ERROR_MESSAGE, body["message"]!!.jsonPrimitive.content)
        val text = response.bodyAsText()
        assertFalse(text.contains("E_TENANT"))
        assertFalse(text.contains("personal", ignoreCase = true))
        assertEquals(before, globalCounts(), "the refusal must write nothing")
        assertEquals(0, assertionUsesCount(jti))
    }

    @Test
    fun `US1 scenario 4 a replayed assertion is E_AUTH and leaves one device and identity`() =
        testApplication {
            val fx = dmFixture()
            application { module(fx.config) }
            val subject = DmTestSigner.uniqueSubject()
            val jti = DmTestSigner.newJti()
            val assertion = signer.assertion(subject, jti = jti)

            val first = client.exchange(assertion, platform = "android")
            assertEquals(HttpStatusCode.OK, first.status)
            val firstBody = bodyOf(first)
            val groupId = firstBody["groupId"]!!.jsonPrimitive.content

            val replay = client.exchange(assertion, platform = "android", selfWrappedKey = null)
            assertEquals(HttpStatusCode.Unauthorized, replay.status)
            val replayBody = bodyOf(replay)
            assertEquals("E_AUTH", replayBody["code"]!!.jsonPrimitive.content)
            assertEquals(AUTH_ERROR_MESSAGE, replayBody["message"]!!.jsonPrimitive.content)
            val text = replay.bodyAsText()
            assertFalse(text.contains(assertion))
            assertFalse(text.contains("replay", ignoreCase = true))

            db.tenant(groupId) { connection ->
                assertEquals(1, connection.singleInt("select count(*) from devices"))
            }
            assertEquals(1, identityCount(subject))
            assertEquals(1, assertionUsesCount(jti))
        }

    @Test
    fun `US1 scenario 4 a deleted account is refused as E_AUTH and never resurrected`() = testApplication {
        val fx = dmFixture()
        application { module(fx.config) }
        val subject = DmTestSigner.uniqueSubject()
        val first = client.exchange(signer.assertion(subject), platform = "android")
        assertEquals(HttpStatusCode.OK, first.status)
        val accountId = bodyOf(first)["accountId"]!!.jsonPrimitive.content
        val groupId = bodyOf(first)["groupId"]!!.jsonPrimitive.content

        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement("update accounts set deleted_at = now() where id = ?::uuid").use {
                it.setString(1, accountId)
                assertEquals(1, it.executeUpdate())
            }
        }
        val before = globalCounts()
        val newJti = DmTestSigner.newJti()
        val deletedExchange = client.exchange(
            signer.assertion(subject, jti = newJti),
            platform = "android",
            selfWrappedKey = null,
        )

        assertEquals(HttpStatusCode.Unauthorized, deletedExchange.status)
        assertEquals("E_AUTH", errorCode(deletedExchange))
        assertEquals(AUTH_ERROR_MESSAGE, bodyOf(deletedExchange)["message"]!!.jsonPrimitive.content)
        assertEquals(before, globalCounts(), "a deleted account refusal must write nothing")
        db.tenant(groupId) { connection ->
            assertEquals(1, connection.singleInt("select count(*) from devices"), "no device may be added")
        }
        assertEquals(1, identityCount(subject))
        assertEquals(0, assertionUsesCount(newJti))
        assertEquals(
            1,
            adminQueryInt("select count(*) from accounts where id = ?::uuid and deleted_at is not null", accountId),
        )
    }

    @Test
    fun `US1 scenario 5 digitalmate mode blocks phone routes and refresh still works`() = testApplication {
        val fx = dmFixture(smsEnabled = true)
        application { module(fx.config) }

        for (path in listOf("/v1/accounts", "/v1/session", "/v1/session/otp", "/v1/session/otp/verify")) {
            val response = client.postRaw(path, "{}")
            assertEquals(HttpStatusCode.NotFound, response.status, path)
            assertEquals("E_AUTH_MODE", errorCode(response), path)
        }

        val exchange = client.exchange(signer.assertion(DmTestSigner.uniqueSubject()))
        assertEquals(HttpStatusCode.OK, exchange.status)
        val refreshToken = bodyOf(exchange)["refreshToken"]!!.jsonPrimitive.content
        val refreshed = client.refresh(refreshToken)
        assertEquals(HttpStatusCode.OK, refreshed.status)
        assertTrue(bodyOf(refreshed)["accessToken"]!!.jsonPrimitive.content.isNotEmpty())
    }

    @Test
    fun `US1 scenario 5 digitalmate mode answers E_AUTH_MODE even when accounts and OTP are absent`() =
        testApplication {
            application { module(digitalMateWithoutAccountsConfig()) }

            for (path in listOf("/v1/accounts", "/v1/session", "/v1/session/otp", "/v1/session/otp/verify")) {
                val response = client.postRaw(path, "{}")
                assertEquals(HttpStatusCode.NotFound, response.status, path)
                assertEquals("E_AUTH_MODE", errorCode(response), path)
            }
        }

    @Test
    fun `US1 scenario 6 standalone mode refuses exchange and still signs up`() = testApplication {
        application { module(standaloneConfig()) }
        val assertion = signer.assertion(DmTestSigner.uniqueSubject())

        val exchange = client.exchange(assertion)

        assertEquals(HttpStatusCode.NotFound, exchange.status)
        assertEquals("E_AUTH_MODE", errorCode(exchange))

        val signUp = client.signUp("+1557" + PHONE_COUNTER.incrementAndGet().toString().padStart(7, '0'))
        assertEquals(HttpStatusCode.Created, signUp.status)
        val body = bodyOf(signUp)
        assertTrue(body.containsKey("accountId"))
        assertTrue(body.containsKey("deviceId"))
        assertFalse(body.containsKey("provisioned"), "sign-up body must stay AccountCreated")
        assertFalse(body.containsKey("keyState"), "sign-up body must stay AccountCreated")
    }

    @Test
    fun `a failure after the account insert rolls back assertion, identity and every tenant row`() =
        testApplication {
            val fx = dmFixture()
            application { module(fx.config) }
            installDeviceFailureTrigger()
            try {
                val before = globalCounts()
                val subject = DmTestSigner.uniqueSubject()
                val jti = DmTestSigner.newJti()
                val assertion = signer.assertion(subject, jti = jti)

                val response = runCatching { client.exchange(assertion, platform = "android") }.getOrNull()

                if (response != null) {
                    assertEquals(HttpStatusCode.InternalServerError, response.status)
                }
                assertEquals(before, globalCounts(), "a failed exchange must leave every table unchanged")
                assertEquals(0, assertionUsesCount(jti), "the jti row must roll back")
                assertEquals(0, identityCount(subject), "the identity row must roll back")
            } finally {
                dropDeviceFailureTrigger()
            }
        }

    @Test
    fun `the sixth exchange attempt from one address is E_RATE retryable`() = testApplication {
        val fx = dmFixture()
        application { module(fx.config) }
        val address = nextAddress()
        val assertion = "not-a-valid-assertion"

        repeat(5) {
            val response = client.exchange(assertion, platform = "android", address = address)
            assertEquals(HttpStatusCode.Unauthorized, response.status)
        }
        val sixth = client.exchange(assertion, platform = "android", address = address)

        assertEquals(HttpStatusCode.TooManyRequests, sixth.status)
        val body = bodyOf(sixth)
        assertEquals("E_RATE", body["code"]!!.jsonPrimitive.content)
        assertEquals("true", body["retryable"]!!.jsonPrimitive.content)
    }

    @Test
    fun `malformed schema fields are E_SCHEMA and an oversize body is 413 E_SCHEMA`() = testApplication {
        val fx = dmFixture()
        application { module(fx.config) }
        val assertion = "not-a-valid-assertion"

        suspend fun expectSchema(
            response: HttpResponse,
            status: HttpStatusCode,
            label: String,
        ) {
            assertEquals(status, response.status, label)
            assertEquals("E_SCHEMA", errorCode(response), label)
        }

        expectSchema(client.exchange(assertion, platform = "harmony", selfWrappedKey = null), HttpStatusCode.BadRequest, "platform")
        expectSchema(client.exchange(assertion, name = "   ", selfWrappedKey = null), HttpStatusCode.BadRequest, "blank name")
        expectSchema(client.exchange(assertion, name = "x".repeat(101), selfWrappedKey = null), HttpStatusCode.BadRequest, "long name")
        expectSchema(client.exchange(assertion, alg = "x448", selfWrappedKey = null), HttpStatusCode.BadRequest, "alg")
        expectSchema(
            client.exchange(
                assertion,
                publicKey = Base64.getEncoder().encodeToString(ByteArray(31)),
                selfWrappedKey = null,
            ),
            HttpStatusCode.BadRequest,
            "short public key",
        )
        expectSchema(
            client.exchange(assertion, publicKey = "!!!", selfWrappedKey = null),
            HttpStatusCode.BadRequest,
            "bad public key",
        )
        expectSchema(client.exchange(assertion, selfWrappedKey = ""), HttpStatusCode.BadRequest, "empty wrap")
        expectSchema(client.exchange(assertion, selfWrappedKey = "!!!"), HttpStatusCode.BadRequest, "bad wrap")
        expectSchema(
            client.exchange(
                assertion,
                selfWrappedKey = Base64.getEncoder().encodeToString(ByteArray(1025)),
            ),
            HttpStatusCode.BadRequest,
            "oversize wrap",
        )
        expectSchema(
            client.exchange(assertion, pushToken = "t".repeat(4097), selfWrappedKey = null),
            HttpStatusCode.BadRequest,
            "push token",
        )
        expectSchema(client.postRaw("/v1/session/exchange", "{"), HttpStatusCode.BadRequest, "malformed json")
        expectSchema(client.postRaw("/v1/session/exchange", "{}"), HttpStatusCode.BadRequest, "missing fields")
        expectSchema(
            client.exchange(assertion = "a".repeat(70_000), selfWrappedKey = null),
            HttpStatusCode.PayloadTooLarge,
            "oversize body",
        )
    }

    @Test
    fun `dm exchange wiring requires an issuer and exactly one JWKS source`() {
        val clock = AtomicLong(TOKEN_CLOCK_MS)
        val tokens = TokenIssuer(db, clock::get)
        val accounts = AccountService(db, tokens, clock = clock::get)
        val jwksFile = Files.createTempFile("t205-jwks", ".json")
        Files.writeString(jwksFile, signer.jwksJson)
        try {
            val missingIssuer = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                dmExchangeService(mapOf("HOPA_DM_JWKS_FILE" to jwksFile.toString()), db, accounts)
            }
            assertTrue(missingIssuer.message!!.contains("HOPA_DM_ISSUER"), missingIssuer.message)

            val blankIssuer = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                dmExchangeService(
                    mapOf("HOPA_DM_ISSUER" to "  ", "HOPA_DM_JWKS_FILE" to jwksFile.toString()),
                    db,
                    accounts,
                )
            }
            assertTrue(blankIssuer.message!!.contains("HOPA_DM_ISSUER"), blankIssuer.message)

            org.junit.jupiter.api.assertThrows<DmJwksException> {
                dmExchangeService(mapOf("HOPA_DM_ISSUER" to signer.issuer), db, accounts)
            }
            org.junit.jupiter.api.assertThrows<DmJwksException> {
                dmExchangeService(
                    mapOf(
                        "HOPA_DM_ISSUER" to signer.issuer,
                        "HOPA_DM_JWKS_FILE" to jwksFile.toString(),
                        "HOPA_DM_JWKS_URL" to "https://example.invalid/jwks.json",
                    ),
                    db,
                    accounts,
                )
            }

            val service = dmExchangeService(
                mapOf(
                    "HOPA_DM_ISSUER" to signer.issuer,
                    "HOPA_DM_JWKS_FILE" to jwksFile.toString(),
                ),
                db,
                accounts,
                log = log,
                clock = { Instant.ofEpochMilli(clock.get()) },
            )
            val subject = DmTestSigner.uniqueSubject()
            val outcome = service.exchange(
                ExchangeRequest(
                    assertion = signer.assertion(subject),
                    platform = "android",
                    name = "Wired Phone",
                    publicKey = PUBLIC_KEY,
                    alg = "x25519",
                    selfWrappedKey = SELF_WRAPPED_KEY,
                ),
                nextAddress(),
            )
            assertTrue(outcome is ExchangeOutcome.Ok, outcome.toString())
            assertTrue((outcome as ExchangeOutcome.Ok).value.provisioned)
        } finally {
            Files.deleteIfExists(jwksFile)
        }
    }

    companion object {
        private val ADDRESS_COUNTER = AtomicInteger(1000)
        private val PHONE_COUNTER = AtomicInteger(0)

        private fun nextAddress(): String = "198.19.0." + ADDRESS_COUNTER.incrementAndGet()
    }
}
