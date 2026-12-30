package com.hopa.embed.link

import com.hopa.approval.UiApprovalGateway
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.pairing.ExchangeClient
import com.hopa.backend.pairing.X25519Keys
import com.hopa.contracts.json.HopaJson
import com.hopa.contracts.turn.TurnResult
import com.hopa.embed.AssertionProvider
import com.hopa.embed.BackendConfig
import com.hopa.embed.BackendStatus
import com.hopa.embed.link.remote.RemoteFileOutcome
import com.hopa.embed.link.session.PushTokenSource
import com.hopa.embed.link.session.SessionFixtures
import com.hopa.runtime.RunGate
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackendSignInTest {
    private data class Call(val method: String, val path: String, val body: JsonObject?)

    private fun auth(
        settings: SessionFixtures.FakeSettings,
        onSignedIn: suspend () -> Unit = {},
        onSignedOut: suspend () -> Unit = {},
        deviceName: String = "Pixel 8",
        pushToken: () -> String? = { "push-token-secret" },
        refresh: suspend () -> String? = { null },
        pollIntervalMs: Long = 10L,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) = BackendSignIn(
        settings = settings,
        onSignedIn = onSignedIn,
        onSignedOut = onSignedOut,
        deviceName = deviceName,
        pushToken = pushToken,
        refreshAccessToken = refresh,
        exchangeFactory = { ExchangeClient(it) },
        keyWrapFactory = { KeyWrapClient(it) },
        dispatcher = dispatcher,
        pollIntervalMs = pollIntervalMs,
    )

    private fun jsonBody(request: RecordedRequest): JsonObject =
        HopaJson.element.parseToJsonElement(request.body.readUtf8()).jsonObject

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun exchangeResponse(
        provisioned: Boolean,
        keyState: String,
        deviceId: String = "d1",
        groupId: String = "g1",
        suffix: String = "1",
    ): String = """{"accountId":"a1","deviceId":"$deviceId","groupId":"$groupId",
        "accessToken":"access-secret-token-$suffix",
        "refreshToken":"refresh-secret-token-$suffix",
        "expiresAt":"2026-12-30T00:00:00Z",
        "provisioned":$provisioned,"keyState":"$keyState"}""".trimIndent()

    private suspend fun awaitCondition(timeoutMs: Long = 5_000L, condition: suspend () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(5)
        }
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    @Test
    fun `first sign-in creates and self-wraps a content key after E_FIRST_DEVICE`() = runBlocking {
        val assertions = ArrayDeque(listOf("assertion-secret-1", "assertion-secret-2"))
        var providerCalls = 0
        val provider = AssertionProvider {
            providerCalls += 1
            assertions.removeFirst()
        }
        val bodies = CopyOnWriteArrayList<JsonObject>()
        val exchangeCalls = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/v1/session/exchange") {
                    val body = jsonBody(request)
                    bodies += body
                    exchangeCalls.incrementAndGet()
                    return if (body["selfWrappedKey"] == null) {
                        MockResponse().setResponseCode(409)
                            .setBody("""{"code":"E_FIRST_DEVICE"}""")
                    } else {
                        MockResponse().setResponseCode(200)
                            .setBody(exchangeResponse(provisioned = true, keyState = "held"))
                    }
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val settings = SessionFixtures.FakeSettings()
            val signedIn = AtomicInteger()
            val auth = auth(settings, onSignedIn = { signedIn.incrementAndGet() })
            val baseUrl = server.url("/").toString()
            auth.configure(
                BackendConfig(baseUrl = baseUrl, assertions = provider),
            )
            val callbacks = CopyOnWriteArrayList<BackendStatus>()
            auth.signIn { callbacks += it }
            awaitCondition { callbacks.lastOrNull() == BackendStatus.SIGNED_IN(keyHeld = true) }
            assertEquals(BackendStatus.SIGNED_IN(keyHeld = true), auth.status())
            assertEquals(listOf(BackendStatus.SIGNED_IN(keyHeld = true)), callbacks.toList())
            awaitCondition { exchangeCalls.get() == 2 }
            assertEquals(2, providerCalls)
            assertEquals(1, signedIn.get())

            assertEquals(2, bodies.size)
            val first = bodies[0]
            val second = bodies[1]
            assertNull(first["selfWrappedKey"])
            assertEquals("assertion-secret-1", first.string("assertion"))
            assertEquals("assertion-secret-2", second.string("assertion"))
            assertEquals("android", second.string("platform"))
            assertEquals("Pixel 8", second.string("name"))
            assertEquals("x25519", second.string("alg"))
            assertEquals("push-token-secret", second.string("pushToken"))
            val publicKey = second.string("publicKey")!!
            val publicBytes = Base64.getUrlDecoder().decode(publicKey)
            assertEquals(32, publicBytes.size)
            assertFalse(publicKey.contains('='))
            assertEquals(publicKey, first.string("publicKey"))
            val selfWrappedKey = second.string("selfWrappedKey")!!
            val wrapped = Base64.getUrlDecoder().decode(selfWrappedKey)
            assertEquals(60, wrapped.size)

            val storedPrivate = Base64.getDecoder().decode(settings.backendPrivateKey())
            val storedContent = Base64.getDecoder().decode(settings.backendContentKey())
            assertEquals(32, storedContent.size)
            val unwrapped = KeyWrap.unwrapByDevice(wrapped, publicBytes, storedPrivate)
            assertArrayEquals(storedContent, unwrapped)

            assertEquals(BackendUrls.gatewayUrl(baseUrl), settings.snapshot.backendUrl)
            assertEquals("d1", settings.snapshot.backendDeviceId)
            assertEquals("g1", settings.snapshot.backendGroupId)
            assertEquals("", settings.snapshot.backendPhone)
            assertEquals("access-secret-token-1", settings.backendAccessToken())
            assertEquals("refresh-secret-token-1", settings.backendRefreshToken())
            assertTrue(settings.snapshot.backendCredentialEpoch > 0)

            val secrets = listOf(
                "assertion-secret-1",
                "assertion-secret-2",
                "access-secret-token-1",
                "refresh-secret-token-1",
                selfWrappedKey,
                settings.backendPrivateKey(),
                settings.backendContentKey(),
                Base64.getEncoder().encodeToString(storedContent),
            )
            val allStatuses = callbacks + auth.status()
            for (status in allStatuses) {
                for (secret in secrets) {
                    assertFalse(status.toString().contains(secret), "status leaked a secret: $status")
                }
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `second device waits then unwraps the wrap into the stored content key`() = runBlocking {
        val originalContentKey = ByteArray(32) { index -> (index + 1).toByte() }
        val wrapperPrivate = X25519Keys.generatePrivateKey()
        val wrapperPublic = X25519Keys.publicKeyBytes(wrapperPrivate)
        val getCalls = AtomicInteger()
        val exchangeBodies = CopyOnWriteArrayList<JsonObject>()
        val releaseWrap = CountDownLatch(1)
        var recipientPublic: ByteArray? = null
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/v1/session/exchange") {
                    val body = jsonBody(request)
                    exchangeBodies += body
                    recipientPublic = Base64.getUrlDecoder().decode(body.string("publicKey")!!)
                    return MockResponse().setResponseCode(200)
                        .setBody(exchangeResponse(provisioned = false, keyState = "waiting", deviceId = "d2", suffix = "2"))
                }
                if (request.method == "GET" && request.path == "/v1/personal-key-wraps") {
                    val number = getCalls.incrementAndGet()
                    if (number == 1) {
                        return MockResponse().setResponseCode(404)
                            .setBody("""{"code":"E_KEY"}""")
                    }
                    releaseWrap.await(5, TimeUnit.SECONDS)
                    val wrapped = KeyWrap.wrapForDevice(originalContentKey, recipientPublic!!, wrapperPrivate)
                    val body = """{"deviceId":"d2","wrappedKey":"${base64Url(wrapped)}",
                        "wrappedAt":"2026-12-30T00:00:00Z","wrapperDeviceId":"phone-1",
                        "wrapperPublicKey":"${base64Url(wrapperPublic)}"}""".trimIndent()
                    return MockResponse().setResponseCode(200).setBody(body)
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val settings = SessionFixtures.FakeSettings()
            val auth = auth(settings, pollIntervalMs = 20L)
            auth.configure(
                BackendConfig(
                    baseUrl = server.url("/").toString(),
                    assertions = AssertionProvider { "assertion-second-secret" },
                ),
            )
            val callbacks = CopyOnWriteArrayList<BackendStatus>()
            auth.signIn { callbacks += it }
            awaitCondition { callbacks.lastOrNull() == BackendStatus.SIGNED_IN(keyHeld = false) }
            assertEquals(BackendStatus.SIGNED_IN(keyHeld = false), auth.status())
            awaitCondition { getCalls.get() >= 2 }
            assertEquals("", settings.backendContentKey())
            assertEquals(BackendStatus.SIGNED_IN(keyHeld = false), auth.status())
            assertEquals(1, exchangeBodies.size)
            assertNull(exchangeBodies.single()["selfWrappedKey"])
            assertEquals("access-secret-token-2", settings.backendAccessToken())
            assertTrue(settings.backendPrivateKey().isNotBlank())

            releaseWrap.countDown()
            awaitCondition { callbacks.lastOrNull() == BackendStatus.SIGNED_IN(keyHeld = true) }
            assertEquals(BackendStatus.SIGNED_IN(keyHeld = true), auth.status())
            assertEquals(
                listOf(
                    BackendStatus.SIGNED_IN(keyHeld = false),
                    BackendStatus.SIGNED_IN(keyHeld = true),
                ),
                callbacks.toList(),
            )
            val stored = Base64.getDecoder().decode(settings.backendContentKey())
            assertArrayEquals(originalContentKey, stored)
            delay(100)
            assertEquals(2, getCalls.get())
        } finally {
            releaseWrap.countDown()
            server.shutdown()
        }
    }

    @Test
    fun `sign-out cancels waiting poll and clears every stored secret`() = runBlocking {
        val getCalls = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/v1/session/exchange") {
                    jsonBody(request)
                    return MockResponse().setResponseCode(200)
                        .setBody(exchangeResponse(provisioned = false, keyState = "waiting", deviceId = "d2", suffix = "2"))
                }
                if (request.method == "GET" && request.path == "/v1/personal-key-wraps") {
                    getCalls.incrementAndGet()
                    return MockResponse().setResponseCode(404).setBody("""{"code":"E_KEY"}""")
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val signedOut = AtomicInteger()
        try {
            val settings = SessionFixtures.FakeSettings()
            val auth = auth(settings, onSignedOut = { signedOut.incrementAndGet() }, pollIntervalMs = 20L)
            auth.configure(
                BackendConfig(
                    baseUrl = server.url("/").toString(),
                    assertions = AssertionProvider { "assertion-cancel-secret" },
                ),
            )
            auth.signIn {}
            awaitCondition { auth.status() == BackendStatus.SIGNED_IN(keyHeld = false) }
            awaitCondition { getCalls.get() >= 2 }

            auth.signOut()
            assertEquals(BackendStatus.SIGNED_OUT, auth.status())
            awaitCondition {
                settings.backendAccessToken().isBlank() &&
                    settings.backendRefreshToken().isBlank() &&
                    settings.backendPrivateKey().isBlank() &&
                    settings.backendContentKey().isBlank() &&
                    settings.snapshot.backendDeviceId.isBlank() &&
                    settings.snapshot.backendGroupId.isBlank() &&
                    signedOut.get() == 1
            }
            delay(100)
            val afterCancel = getCalls.get()
            delay(100)
            assertEquals(afterCancel, getCalls.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `server refusal codes map to ERROR with the code and store nothing`() = runBlocking {
        val cases = listOf(
            "E_AUTH" to 401,
            "E_SCHEMA" to 400,
            "E_AUTH_MODE" to 404,
            "E_RATE" to 429,
        )
        for ((code, statusCode) in cases) {
            val server = MockWebServer()
            server.enqueue(
                MockResponse().setResponseCode(statusCode)
                    .setBody("""{"code":"$code","retryable":${code == "E_RATE"}}"""),
            )
            server.start()
            try {
                val settings = SessionFixtures.FakeSettings()
                val before = settings.snapshot
                val auth = auth(settings)
                auth.configure(
                    BackendConfig(
                        baseUrl = server.url("/").toString(),
                        assertions = AssertionProvider { "assertion-refusal-secret" },
                    ),
                )
                val callbacks = CopyOnWriteArrayList<BackendStatus>()
                auth.signIn { callbacks += it }
                awaitCondition { callbacks.lastOrNull() == BackendStatus.ERROR(code) }
                assertEquals(BackendStatus.ERROR(code), auth.status())
                assertEquals(listOf(BackendStatus.ERROR(code)), callbacks.toList())
                assertEquals(before, settings.snapshot)
                assertEquals("", settings.backendAccessToken())
                assertEquals("", settings.backendRefreshToken())
                assertEquals("", settings.backendPrivateKey())
                assertEquals("", settings.backendContentKey())
            } finally {
                server.shutdown()
            }
        }
    }

    @Test
    fun `a refused first-device retry maps the error and persists nothing`() = runBlocking {
        val calls = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = jsonBody(request)
                calls.incrementAndGet()
                return if (body["selfWrappedKey"] == null) {
                    MockResponse().setResponseCode(409).setBody("""{"code":"E_FIRST_DEVICE"}""")
                } else {
                    MockResponse().setResponseCode(401).setBody("""{"code":"E_AUTH"}""")
                }
            }
        }
        server.start()
        try {
            val settings = SessionFixtures.FakeSettings()
            val before = settings.snapshot
            val auth = auth(settings)
            auth.configure(
                BackendConfig(
                    baseUrl = server.url("/").toString(),
                    assertions = AssertionProvider { "assertion-retry-secret" },
                ),
            )
            val callbacks = CopyOnWriteArrayList<BackendStatus>()
            auth.signIn { callbacks += it }
            awaitCondition { callbacks.lastOrNull() == BackendStatus.ERROR("E_AUTH") }
            assertEquals(2, calls.get())
            assertEquals(BackendStatus.ERROR("E_AUTH"), auth.status())
            assertEquals(before, settings.snapshot)
            assertEquals("", settings.backendContentKey())
            assertEquals("", settings.backendPrivateKey())
            assertEquals("", settings.backendAccessToken())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `network failure and 503 map to OFFLINE`() = runBlocking {
        val down = MockWebServer()
        down.start()
        val downUrl = down.url("/").toString()
        down.shutdown()
        val downSettings = SessionFixtures.FakeSettings()
        val downAuth = auth(downSettings)
        downAuth.configure(
            BackendConfig(
                baseUrl = downUrl,
                assertions = AssertionProvider { "assertion-offline-secret" },
            ),
        )
        val downCallbacks = CopyOnWriteArrayList<BackendStatus>()
        downAuth.signIn { downCallbacks += it }
        awaitCondition { downCallbacks.lastOrNull() == BackendStatus.OFFLINE }
        assertEquals(BackendStatus.OFFLINE, downAuth.status())
        assertEquals("", downSettings.backendAccessToken())

        val busy = MockWebServer()
        busy.enqueue(MockResponse().setResponseCode(503))
        busy.start()
        try {
            val busySettings = SessionFixtures.FakeSettings()
            val busyAuth = auth(busySettings)
            busyAuth.configure(
                BackendConfig(
                    baseUrl = busy.url("/").toString(),
                    assertions = AssertionProvider { "assertion-busy-secret" },
                ),
            )
            val busyCallbacks = CopyOnWriteArrayList<BackendStatus>()
            busyAuth.signIn { busyCallbacks += it }
            awaitCondition { busyCallbacks.lastOrNull() == BackendStatus.OFFLINE }
            assertEquals(BackendStatus.OFFLINE, busyAuth.status())
            assertEquals("", busySettings.backendAccessToken())
        } finally {
            busy.shutdown()
        }
    }

    @Test
    fun `missing config and a throwing provider map to NO_ISSUER`() = runBlocking {
        val settings = SessionFixtures.FakeSettings()
        val unconfigured = auth(settings)
        val noConfigCallbacks = CopyOnWriteArrayList<BackendStatus>()
        unconfigured.signIn { noConfigCallbacks += it }
        assertEquals(BackendStatus.ERROR("NO_ISSUER"), unconfigured.status())
        assertEquals(listOf(BackendStatus.ERROR("NO_ISSUER")), noConfigCallbacks.toList())
        assertEquals("", settings.backendAccessToken())

        val requests = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                return MockResponse().setResponseCode(200)
            }
        }
        server.start()
        try {
            val throwSettings = SessionFixtures.FakeSettings()
            val throwing = auth(throwSettings)
            throwing.configure(
                BackendConfig(
                    baseUrl = server.url("/").toString(),
                    assertions = AssertionProvider { throw IllegalStateException("provider-secret-jwt") },
                ),
            )
            val callbacks = CopyOnWriteArrayList<BackendStatus>()
            throwing.signIn { callbacks += it }
            awaitCondition { callbacks.lastOrNull() == BackendStatus.ERROR("NO_ISSUER") }
            assertEquals(BackendStatus.ERROR("NO_ISSUER"), throwing.status())
            assertEquals(listOf(BackendStatus.ERROR("NO_ISSUER")), callbacks.toList())
            assertEquals(0, requests.get())
            assertEquals("", throwSettings.backendAccessToken())
            assertFalse(callbacks.joinToString().contains("provider-secret-jwt"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `initial status reflects a stored identity and content key`() = runBlocking {
        val empty = auth(SessionFixtures.FakeSettings())
        delay(50)
        assertEquals(BackendStatus.SIGNED_OUT, empty.status())

        val withKey = SessionFixtures.FakeSettings().paired("ws://x/v1/gateway")
        withKey.setBackendContentKey(Base64.getEncoder().encodeToString(ByteArray(32) { 7 }))
        val keyAuth = auth(withKey)
        awaitCondition { keyAuth.status() == BackendStatus.SIGNED_IN(keyHeld = true) }

        val withoutKey = SessionFixtures.FakeSettings().paired("ws://x/v1/gateway")
        val waitingAuth = auth(withoutKey)
        awaitCondition { waitingAuth.status() == BackendStatus.SIGNED_IN(keyHeld = false) }
    }

    @Test
    fun `sign-out clears a stored identity and disconnects the session`() = runBlocking {
        val settings = SessionFixtures.FakeSettings().paired("ws://x/v1/gateway")
        settings.setBackendContentKey(Base64.getEncoder().encodeToString(ByteArray(32) { 9 }))
        val signedOut = AtomicInteger()
        val auth = auth(settings, onSignedOut = { signedOut.incrementAndGet() })
        awaitCondition { auth.status() == BackendStatus.SIGNED_IN(keyHeld = true) }
        auth.signOut()
        assertEquals(BackendStatus.SIGNED_OUT, auth.status())
        awaitCondition {
            settings.backendAccessToken().isBlank() &&
                settings.backendRefreshToken().isBlank() &&
                settings.backendPrivateKey().isBlank() &&
                settings.backendContentKey().isBlank() &&
                settings.snapshot.backendDeviceId.isBlank() &&
                signedOut.get() == 1
        }
        assertEquals("", settings.snapshot.backendGroupId)
    }

    @Test
    fun `secrets never appear in statuses callbacks or log records`() = runBlocking {
        val logger = Logger.getLogger("")
        val records = CopyOnWriteArrayList<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                records += record.message.orEmpty()
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        logger.addHandler(handler)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = jsonBody(request)
                return if (body["selfWrappedKey"] == null) {
                    MockResponse().setResponseCode(409).setBody("""{"code":"E_FIRST_DEVICE"}""")
                } else {
                    MockResponse().setResponseCode(200)
                        .setBody(exchangeResponse(provisioned = true, keyState = "held", suffix = "leak"))
                }
            }
        }
        server.start()
        try {
            val settings = SessionFixtures.FakeSettings()
            val auth = auth(settings)
            auth.configure(
                BackendConfig(
                    baseUrl = server.url("/").toString(),
                    assertions = AssertionProvider { "assertion-leak-secret" },
                ),
            )
            val callbacks = CopyOnWriteArrayList<BackendStatus>()
            auth.signIn { callbacks += it }
            awaitCondition { callbacks.lastOrNull() == BackendStatus.SIGNED_IN(keyHeld = true) }
            val storedPrivate = settings.backendPrivateKey()
            val storedContent = settings.backendContentKey()
            val decodedContent = Base64.getDecoder().decode(storedContent)
            val allStatuses = callbacks.toList() + listOf(
                auth.status(),
                BackendStatus.SIGNED_OUT,
                BackendStatus.SIGNING_IN,
                BackendStatus.SIGNED_IN(keyHeld = false),
                BackendStatus.OFFLINE,
                BackendStatus.ERROR("E_AUTH"),
            )
            val secrets = listOf(
                "assertion-leak-secret",
                "access-secret-token-leak",
                "refresh-secret-token-leak",
                storedPrivate,
                storedContent,
                Base64.getEncoder().encodeToString(decodedContent),
            )
            for (status in allStatuses) {
                for (secret in secrets) {
                    assertFalse(status.toString().contains(secret))
                }
            }
            for (line in records) {
                for (secret in secrets) {
                    assertFalse(line.contains(secret), "log leaked a secret")
                }
            }
        } finally {
            logger.removeHandler(handler)
            server.shutdown()
        }
    }

    @Test
    fun `embedded backend link wires auth through ports settings and session`() = runBlocking {
        val bodies = CopyOnWriteArrayList<JsonObject>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/v1/session/exchange") {
                    bodies += jsonBody(request)
                    return MockResponse().setResponseCode(200)
                        .setBody(exchangeResponse(provisioned = false, keyState = "waiting", deviceId = "d2", suffix = "3"))
                }
                if (request.method == "GET" && request.path == "/v1/personal-key-wraps") {
                    return MockResponse().setResponseCode(404).setBody("""{"code":"E_KEY"}""")
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val settings = SessionFixtures.FakeSettings()
        val fakeLink = SessionFixtures.FakeLink(
            credentials = com.hopa.backend.pairing.BackendCredentials(
                deviceId = "d2",
                groupId = "g1",
                accessToken = "access-secret-token-3",
                refreshToken = "refresh-secret-token-3",
                expiresAt = "",
                gatewayUrl = "ws://x/v1/gateway",
            ),
            pushToken = { null },
            refresh = { null },
        )
        val link = EmbeddedBackendLink(
            settings = settings,
            currentSettings = { settings.snapshot },
            runGate = RunGate(),
            gateway = UiApprovalGateway(timeoutMillis = 100),
            processed = ProcessedTaskLog(load = { emptyMap() }, save = {}),
            run = { TurnResult("Done.") },
            receiveFile = { RemoteFileOutcome.Failed("E_AGENT", false, "not used") },
            startService = {},
            stopService = {},
            ports = BackendLinkPorts(pushToken = PushTokenSource { "link-push-token" }),
            deviceName = "Pixel 8",
            appVersion = "0.1.0",
            linkFactory = { _, _, _, _, _ -> fakeLink },
            authPollIntervalMs = 20L,
        )
        try {
            link.auth.configure(
                BackendConfig(
                    baseUrl = server.url("/").toString(),
                    assertions = AssertionProvider { "assertion-link-secret" },
                ),
            )
            val callbacks = CopyOnWriteArrayList<BackendStatus>()
            link.auth.signIn { callbacks += it }
            awaitCondition { callbacks.lastOrNull() == BackendStatus.SIGNED_IN(keyHeld = false) }
            assertEquals(1, bodies.size)
            assertEquals("Pixel 8", bodies.single().string("name"))
            assertEquals("android", bodies.single().string("platform"))
            assertEquals("link-push-token", bodies.single().string("pushToken"))
            assertEquals("d2", settings.snapshot.backendDeviceId)
            link.auth.signOut()
            awaitCondition { settings.backendAccessToken().isBlank() }
            assertEquals(BackendStatus.SIGNED_OUT, link.auth.status())
            assertEquals("", settings.backendPrivateKey())
        } finally {
            link.auth.signOut()
            link.session.disconnect()
            server.shutdown()
        }
    }
}
