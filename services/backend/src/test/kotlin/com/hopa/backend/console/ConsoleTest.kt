package com.hopa.backend.console

import com.hopa.backend.ServerConfig
import com.hopa.backend.accounts.AccountOutcome
import com.hopa.backend.accounts.AccountService
import com.hopa.backend.accounts.Passwords
import com.hopa.backend.accounts.SignUpRequest
import com.hopa.backend.admin.AdminAuth
import com.hopa.backend.admin.AccountRemoval
import com.hopa.backend.admin.AdminDeviceList
import com.hopa.backend.admin.AdminGroupList
import com.hopa.backend.admin.AdminSessions
import com.hopa.backend.admin.GroupLookup
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.groups.PgGroupStore
import com.hopa.backend.groups.PgInviteStore
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.log.EventLog
import com.hopa.backend.module
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.pairing.Tokens
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import com.hopa.backend.store.PgTaskStore
import com.hopa.backend.store.PostgresProbe
import com.hopa.backend.trace.PgTraceStore
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.channels.Channel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The admin console pages: server-rendered kotlinx.html behind `/console`,
 * authenticated by the `hopa_admin` cookie holding the opaque admin token.
 * The test client is plain HTTP, so the cookie is sent explicitly.
 */
class ConsoleTest {
    private val db = PostgresHarness.appDatabase()
    private val events = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
    private val log = EventLog { name, fields -> events += name to fields }
    private val traceStore = PgTraceStore(db)
    private val random = java.security.SecureRandom()

    @BeforeEach
    fun setUp() {
        events.clear()
    }

    private fun config(
        registry: DeviceRegistry = DeviceRegistry(),
        adminLookups: Boolean = true,
    ) = ServerConfig(
        version = "0.1.0",
        auth = PgAuth(db),
        adminLookups = adminLookups,
        devices = PgDevices(db),
        db = PostgresProbe(db),
        tasks = PgTaskStore(db),
        log = log,
        registry = registry,
        adminAuth = AdminAuth(db),
        adminSessions = AdminSessions(db),
        groupLookup = GroupLookup(db, log),
        accountRemoval = AccountRemoval(db, PgDevices(db), registry::kick, log),
        deviceList = AdminDeviceList(db),
        groupList = AdminGroupList(db),
        members = PgMemberStore(db, registry),
        groups = PgGroupStore(db),
        invites = PgInviteStore(db),
        traces = traceStore,
        traceQuery = traceStore,
    )

    // -- fixtures -----------------------------------------------------------

    private data class Admin(val id: String, val token: String)

    private data class Fixture(
        val groupId: String,
        val memberId: String,
        val accountId: String,
        val phone: String,
        val deviceId: String,
    )

    /** Mints an admin session row directly, for the cookie-authenticated tests. */
    private fun seedAdminSession(): Admin {
        val adminId = UUID.randomUUID().toString()
        val token = Tokens.mint()
        db.read { connection ->
            connection.prepareStatement(
                "insert into admins(id, email, password_hash, role) " +
                    "values (?::uuid, ?, 'not-used', 'admin')",
            ).use {
                it.setString(1, adminId)
                it.setString(2, "admin-${UUID.randomUUID()}@hopa.test")
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into admin_sessions(id, admin_id, token_hash, expires_at) " +
                    "values (gen_random_uuid(), ?::uuid, ?, ?)",
            ).use {
                it.setString(1, adminId)
                it.setBytes(2, Tokens.hash(token))
                it.setTimestamp(3, Timestamp.from(Instant.ofEpochMilli(System.currentTimeMillis() + 3_600_000)))
                it.executeUpdate()
            }
        }
        return Admin(adminId, token)
    }

    /** Inserts an admin with a known password, for the sign-in form tests. */
    private fun seedAdmin(email: String, password: String) {
        val adminId = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into admins(id, email, password_hash, role) values (?::uuid, ?, ?, 'admin')",
            ).use {
                it.setString(1, adminId)
                it.setString(2, email)
                it.setString(3, Passwords.hash(password.toCharArray()))
                it.executeUpdate()
            }
        }
    }

    /** A unique E.164 phone whose last four digits are `4567`. */
    private fun uniquePhone(): String =
        "+9725" + (1..7).joinToString("") { random.nextInt(10).toString() } + "4567"

    /** A verified account linked to an owner member of a group of one. */
    private fun seedAccountGroup(
        phone: String = uniquePhone(),
        displayName: String = "Alice",
    ): Fixture {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        val accountId = UUID.randomUUID().toString()
        val deviceId = newDevice()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash, verified_at) " +
                    "values (?::uuid, ?, 'hash', now())",
            ).use {
                it.setString(1, accountId)
                it.setString(2, phone)
                it.executeUpdate()
            }
        }
        db.tenant(groupId) { connection ->
            connection.prepareStatement("insert into groups(id, name, kind, type) values (?::uuid, 'Home', 'shared', 'family')").use {
                it.setString(1, groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', ?, ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, displayName)
                it.setString(4, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.setString(3, memberId)
                it.executeUpdate()
            }
        }
        return Fixture(groupId, memberId, accountId, phone, deviceId)
    }

    private fun addDevice(group: String, member: String, platform: String, name: String, seen: Boolean = false): String {
        val device = newDevice()
        // [seen] stamps `last_seen_at`, so the Overview's six most recent rows
        // put this device first even when earlier tests left devices behind.
        val columns = "id, group_id, member_id, platform, name" + if (seen) ", last_seen_at" else ""
        val values = "?::uuid, ?::uuid, ?::uuid, ?, ?" + if (seen) ", now()" else ""
        db.tenant(group) { connection ->
            connection.prepareStatement("insert into devices($columns) values ($values)").use {
                it.setString(1, device)
                it.setString(2, group)
                it.setString(3, member)
                it.setString(4, platform)
                it.setString(5, name)
                it.executeUpdate()
            }
        }
        return device
    }

    private data class PersonalSpace(val groupId: String, val memberId: String)

    /**
     * The account's personal space (ADR-0034 §2). A member's devices live here,
     * not in the shared group the console page is for.
     */
    private fun seedPersonalSpace(accountId: String, displayName: String): PersonalSpace {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) " +
                    "values (?::uuid, ?, 'personal', null, ?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.setString(2, displayName)
                it.setString(3, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id, kind) " +
                    "values (?::uuid, ?::uuid, 'owner', ?, ?::uuid, 'person')",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, displayName)
                it.setString(4, accountId)
                it.executeUpdate()
            }
        }
        return PersonalSpace(groupId, memberId)
    }

    private fun grant(group: String, member: String, permission: String, subject: String? = null) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission, subject_member_id) " +
                    "values (?::uuid, ?::uuid, ?, ?::uuid)",
            ).use {
                it.setString(1, group)
                it.setString(2, member)
                it.setString(3, permission)
                it.setString(4, subject)
                it.executeUpdate()
            }
        }
    }

    /** Seeds a task and a task event whose bodies carry the sentinel strings. */
    private fun seedSentinelTask(
        group: String,
        member: String,
        device: String,
        taskSentinel: String,
        eventSentinel: String,
    ) {
        val taskId = UUID.randomUUID().toString()
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into tasks(id, group_id, member_id, from_device, to_device, message_id, " +
                    "state, trace_id, body, deadline_at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, null, ?::uuid, ?::uuid, 'queued', ?, ?, now() + interval '1 hour')",
            ).use {
                it.setString(1, taskId)
                it.setString(2, group)
                it.setString(3, member)
                it.setString(4, device)
                it.setString(5, UUID.randomUUID().toString())
                it.setString(6, "trace-$taskSentinel")
                it.setBytes(7, """{"sentinel":"$taskSentinel"}""".toByteArray(Charsets.UTF_8))
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into task_events(task_id, group_id, member_id, seq, kind, body, at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 0, 'create', ?, now())",
            ).use {
                it.setString(1, taskId)
                it.setString(2, group)
                it.setString(3, member)
                it.setBytes(4, """{"eventSentinel":"$eventSentinel"}""".toByteArray(Charsets.UTF_8))
                it.executeUpdate()
            }
        }
    }

    /** Seeds a task with a controllable state and deadline, returning its id. */
    private fun seedTask(
        group: String,
        member: String,
        device: String,
        state: String,
        deadline: String,
    ): String {
        val taskId = UUID.randomUUID().toString()
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into tasks(id, group_id, member_id, from_device, to_device, message_id, " +
                    "state, trace_id, body, deadline_at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, null, ?::uuid, ?::uuid, ?, ?, ?, $deadline)",
            ).use {
                it.setString(1, taskId)
                it.setString(2, group)
                it.setString(3, member)
                it.setString(4, device)
                it.setString(5, UUID.randomUUID().toString())
                it.setString(6, state)
                it.setString(7, "trace-${UUID.randomUUID()}")
                it.setBytes(8, "{}".toByteArray(Charsets.UTF_8))
                it.executeUpdate()
            }
        }
        return taskId
    }

    /**
     * Seeds a task whose trace has real spans and whose events carry the given
     * kinds, with sentinel strings in the task body and every event body. The
     * spans get explicit increasing `started_at`s so their render order is
     * deterministic, and distinct durations so each row is assertable.
     */
    private fun seedTracedTask(
        group: String,
        member: String,
        device: String,
        traceId: String,
        spans: List<Triple<String, Long, String>>,
        kinds: List<String>,
        taskSentinel: String,
        eventSentinel: String,
    ): String {
        val taskId = UUID.randomUUID().toString()
        val traceparent = "00-$traceId-${"0".repeat(16)}-01"
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into tasks(id, group_id, member_id, from_device, to_device, message_id, " +
                    "state, trace_id, body, deadline_at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, null, ?::uuid, ?::uuid, 'queued', ?, ?, now() + interval '1 hour')",
            ).use {
                it.setString(1, taskId)
                it.setString(2, group)
                it.setString(3, member)
                it.setString(4, device)
                it.setString(5, UUID.randomUUID().toString())
                it.setString(6, traceparent)
                it.setBytes(7, """{"sentinel":"$taskSentinel"}""".toByteArray(Charsets.UTF_8))
                it.executeUpdate()
            }
            kinds.forEachIndexed { seq, kind ->
                connection.prepareStatement(
                    "insert into task_events(task_id, group_id, member_id, seq, kind, body, at) " +
                        "values (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, now())",
                ).use {
                    it.setString(1, taskId)
                    it.setString(2, group)
                    it.setString(3, member)
                    it.setInt(4, seq)
                    it.setString(5, kind)
                    it.setBytes(6, """{"eventSentinel":"$eventSentinel-$seq"}""".toByteArray(Charsets.UTF_8))
                    it.executeUpdate()
                }
            }
            spans.forEachIndexed { idx, (operation, startedAt, status) ->
                connection.prepareStatement(
                    "insert into trace_spans(group_id, trace_id, span_id, operation, device_id, task_id, started_at, duration_ms, status) " +
                        "values (?::uuid, ?, ?, ?, ?::uuid, ?::uuid, ?, ?, ?)",
                ).use {
                    it.setString(1, group)
                    it.setString(2, traceId)
                    it.setString(3, "%016x".format(idx))
                    it.setString(4, operation)
                    it.setString(5, device)
                    it.setString(6, taskId)
                    it.setTimestamp(7, Timestamp.from(Instant.ofEpochMilli(startedAt)))
                    it.setLong(8, 10L + idx)
                    it.setString(9, status)
                    it.executeUpdate()
                }
            }
        }
        return taskId
    }

    // -- HTTP helpers -------------------------------------------------------

    private suspend fun HttpClient.console(token: String?, path: String): HttpResponse =
        get(path) {
            if (token != null) header("Cookie", "hopa_admin=$token")
        }

    private suspend fun HttpClient.signInForm(
        email: String,
        password: String,
        block: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse =
        submitForm(
            url = "/console/sign-in",
            formParameters = Parameters.build {
                append("email", email)
                append("password", password)
            },
            block = block,
        )

    private suspend fun HttpClient.diagForm(
        token: String,
        device: String,
        group: String,
        type: String,
    ): HttpResponse = submitForm(
        url = "/console/device/$device/diag",
        formParameters = Parameters.build {
            append("type", type)
            append("group", group)
        },
    ) {
        header("Cookie", "hopa_admin=$token")
    }

    private suspend fun HttpClient.actionForm(
        token: String,
        group: String,
        device: String,
        goal: String,
        nonce: String = UUID.randomUUID().toString(),
        block: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = submitForm(
        url = "/console/action",
        formParameters = Parameters.build {
            append("group", group)
            append("device", device)
            append("goal", goal)
            append("nonce", nonce)
        },
    ) {
        header("Cookie", "hopa_admin=$token")
        block()
    }

    // -- tests --------------------------------------------------------------

    @Test
    fun `unauthenticated console redirects to sign-in and the form itself does not`() = testApplication {
        application { module(config()) }
        val noRedirect = createClient { followRedirects = false }

        val form = noRedirect.get("/console/sign-in")
        assertEquals(HttpStatusCode.OK, form.status)

        for (path in listOf(
            "/console",
            "/console/lookup?query=x",
            "/console/groups",
            "/console/group/00000000-0000-0000-0000-000000000000",
            "/console/device/00000000-0000-0000-0000-000000000000?group=00000000-0000-0000-0000-000000000000",
        )) {
            val response = noRedirect.get(path)
            assertEquals(HttpStatusCode.Found, response.status, path)
            assertEquals("/console/sign-in", response.headers[HttpHeaders.Location], path)
        }
    }

    @Test
    fun `sign-in over http sets a non-secure cookie and never echoes the token`() = testApplication {
        val email = "admin-${UUID.randomUUID()}@hopa.test"
        val password = "correct horse battery staple"
        seedAdmin(email, password)
        application { module(config()) }

        val wrong = client.signInForm(email, "wrong password")
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertTrue(wrong.bodyAsText().contains("Email or password is not valid"))

        val ok = client.signInForm(email, password)
        assertEquals(HttpStatusCode.SeeOther, ok.status)
        assertEquals("/console", ok.headers[HttpHeaders.Location])

        val setCookie = ok.headers[HttpHeaders.SetCookie]
        assertNotNull(setCookie)
        assertTrue(setCookie!!.contains("hopa_admin="), setCookie)
        assertTrue(setCookie.contains("HttpOnly"), setCookie)
        // Plain HTTP: a Secure cookie would be dropped by the browser and bounce
        // the console straight back to the sign-in form.
        assertFalse(setCookie.contains("Secure"), setCookie)
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie)
        assertTrue(setCookie.contains("Path=/"), setCookie)

        val token = setCookie.substringAfter("hopa_admin=").substringBefore(";")
        assertTrue(token.isNotBlank())
        assertFalse(ok.bodyAsText().contains(token), "the token must not be in the sign-in response")

        val console = client.console(token, "/console")
        assertEquals(HttpStatusCode.OK, console.status)
        assertFalse(console.bodyAsText().contains(token), "the token must not be in a rendered page")
    }

    @Test
    fun `sign-in behind a TLS proxy sets a secure cookie`() = testApplication {
        val email = "admin-${UUID.randomUUID()}@hopa.test"
        val password = "correct horse battery staple"
        seedAdmin(email, password)
        application { module(config()) }

        val ok = client.signInForm(email, password) {
            header("X-Forwarded-Proto", "https")
        }
        assertEquals(HttpStatusCode.SeeOther, ok.status)
        val setCookie = ok.headers[HttpHeaders.SetCookie]
        assertNotNull(setCookie)
        assertTrue(setCookie!!.contains("Secure"), setCookie)
        assertTrue(setCookie.contains("HttpOnly"), setCookie)
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie)
    }

    @Test
    fun `a signed-in lookup page shows the group id and the masked phone`() = testApplication {
        val phone = uniquePhone()
        val fixture = seedAccountGroup(phone = phone)
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.console(admin.token, "/console/lookup?query=${fixture.groupId}")
        assertEquals(HttpStatusCode.OK, response.status)
        val html = response.bodyAsText()
        assertTrue(html.contains(fixture.groupId), html)
        assertTrue(html.contains("…4567"), html)
        assertFalse(html.contains(phone), "the full phone must not appear")
        assertTrue(html.contains("Reveal number"), "the page must offer the reveal")
    }

    @Test
    fun `revealing the number shows it and writes its own access line`() = testApplication {
        val phone = uniquePhone()
        val fixture = seedAccountGroup(phone = phone)
        val admin = seedAdminSession()
        application { module(config()) }
        client.console(admin.token, "/console/lookup?query=${fixture.groupId}")
        val afterMasked = events.count { it.first == "admin.pii.read" }

        val revealed = client.console(
            admin.token,
            "/console/lookup?query=${fixture.groupId}&reveal=1",
        )

        assertEquals(HttpStatusCode.OK, revealed.status)
        val html = revealed.bodyAsText()
        assertTrue(html.contains(phone), "the revealed page must carry the full number")
        assertEquals(afterMasked + 1, events.count { it.first == "admin.pii.read" })
        assertTrue(events.none { it.second.containsValue(phone) }, "no access line carries the phone")
    }

    @Test
    fun `a reveal link is built from the group id, not the phone`() = testApplication {
        val phone = uniquePhone()
        val fixture = seedAccountGroup(phone = phone)
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(
            admin.token,
            "/console/lookup?query=${fixture.groupId}",
        ).bodyAsText()

        assertTrue(html.contains("reveal=1"), html)
        assertFalse(html.contains(phone), "a link must never carry the phone")
    }

    @Test
    fun `the lookup page lists both devices with their online state`() = testApplication {
        val fixture = seedAccountGroup()
        addDevice(fixture.groupId, fixture.memberId, "windows", "Desk")
        val admin = seedAdminSession()
        val registry = DeviceRegistry()
        registry.join(
            DeviceRegistry.Session(
                DeviceIdentity(fixture.deviceId, fixture.groupId, fixture.memberId),
                Channel(Channel.UNLIMITED),
            ),
        )
        application { module(config(registry)) }

        val html = client.console(admin.token, "/console/lookup?query=${fixture.groupId}").bodyAsText()
        assertTrue(html.contains("Pixel"), html)
        assertTrue(html.contains("Desk"), html)
        assertTrue(html.contains("online"), html)
        assertTrue(html.contains("offline"), html)
    }

    @Test
    fun `a diag form post returns 202 and the page shows the audit confirmation`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.diagForm(admin.token, fixture.deviceId, fixture.groupId, "diag.ping")
        assertEquals(HttpStatusCode.Accepted, response.status)
        val html = response.bodyAsText()
        assertTrue(html.contains("Task id"), html)
        assertTrue(html.contains("Trace"), html)
        assertTrue(html.contains("State"), html)

        val audits = events.filter { it.first == "diag.send" }
        assertEquals(1, audits.size)
        val fields = audits.single().second
        assertEquals(setOf("admin_id", "group_id", "device_id", "task_id", "trace"), fields.keys)
        assertEquals(admin.id, fields["admin_id"])
        assertEquals(fixture.groupId, fields["group_id"])
        assertEquals(fixture.deviceId, fields["device_id"])

        // The confirmation page names the identifiers, never a body.
        val taskId = fields["task_id"]!!
        val trace = fields["trace"]!!
        assertTrue(html.contains(taskId), html)
        assertTrue(html.contains(trace), html)
        assertTrue(html.contains("queued"), html)
    }

    @Test
    fun `no page renders task payloads or events`() = testApplication {
        val fixture = seedAccountGroup()
        val taskSentinel = "SENTINEL_TASK_${UUID.randomUUID()}"
        val eventSentinel = "SENTINEL_EVENT_${UUID.randomUUID()}"
        seedSentinelTask(fixture.groupId, fixture.memberId, fixture.deviceId, taskSentinel, eventSentinel)
        val admin = seedAdminSession()
        application { module(config()) }

        for (path in listOf(
            "/console",
            "/console/lookup?query=${fixture.groupId}",
            "/console/device/${fixture.deviceId}?group=${fixture.groupId}",
        )) {
            val html = client.console(admin.token, path).bodyAsText()
            assertFalse(html.contains(taskSentinel), "task sentinel leaked on $path")
            assertFalse(html.contains(eventSentinel), "event sentinel leaked on $path")
        }

        val diag = client.diagForm(admin.token, fixture.deviceId, fixture.groupId, "diag.ping")
        assertFalse(diag.bodyAsText().contains(taskSentinel))
        assertFalse(diag.bodyAsText().contains(eventSentinel))
    }

    @Test
    fun `an HTML-injection display name is escaped`() = testApplication {
        val fixture = seedAccountGroup(displayName = "<script>alert(1)</script>")
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(admin.token, "/console/lookup?query=${fixture.groupId}").bodyAsText()
        assertTrue(html.contains("&lt;script&gt;"), html)
        assertFalse(html.contains("<script>"), html)
    }

    @Test
    fun `unknown console sub-paths redirect unauthenticated and 404 authenticated`() = testApplication {
        val admin = seedAdminSession()
        application { module(config()) }
        val noRedirect = createClient { followRedirects = false }

        val unauth = noRedirect.get("/console/does-not-exist")
        assertEquals(HttpStatusCode.Found, unauth.status)
        assertEquals("/console/sign-in", unauth.headers[HttpHeaders.Location])

        val auth = noRedirect.get("/console/does-not-exist") {
            header("Cookie", "hopa_admin=${admin.token}")
        }
        assertEquals(HttpStatusCode.NotFound, auth.status)
        assertFalse(auth.bodyAsText().contains(admin.token), "an unknown path must not leak the token")
    }

    @Test
    fun `the device page needs a group`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        var response = client.console(admin.token, "/console/device/${fixture.deviceId}")
        assertEquals(HttpStatusCode.BadRequest, response.status)

        response = client.console(admin.token, "/console/device/${fixture.deviceId}?group=not-a-uuid")
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `a device page for another group is 404`() = testApplication {
        val fixture = seedAccountGroup()
        val other = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.console(
            admin.token,
            "/console/device/${other.deviceId}?group=${fixture.groupId}",
        )
        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `sign-in rejects a cross-site Origin`() = testApplication {
        val email = "admin-${UUID.randomUUID()}@hopa.test"
        val password = "correct horse battery staple"
        seedAdmin(email, password)
        application { module(config()) }

        val response = client.submitForm(
            url = "/console/sign-in",
            formParameters = Parameters.build {
                append("email", email)
                append("password", password)
            },
        ) {
            header("Origin", "https://evil.example")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertFalse(
            response.headers.contains(HttpHeaders.SetCookie),
            "a cross-site sign-in must not set the admin cookie",
        )
    }

    @Test
    fun `an oversized sign-in form is refused with 413`() = testApplication {
        val email = "admin-${UUID.randomUUID()}@hopa.test"
        application { module(config()) }

        val response = client.submitForm(
            url = "/console/sign-in",
            formParameters = Parameters.build {
                append("email", "a".repeat(70_000))
                append("password", "x")
            },
        )

        assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
    }

    @Test
    fun `the console removes an account when the tail matches`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.removeAccount(
            admin.token,
            fixture.groupId,
            fixture.memberId,
            confirm = fixture.phone.takeLast(4),
        )

        assertEquals(HttpStatusCode.OK, response.status)
        val html = response.bodyAsText()
        assertTrue(html.contains("Account removed"), html)
        assertFalse(groupExists(fixture.groupId), "the group must be gone")
        assertFalse(accountExists(fixture.accountId), "the account row must be gone")
        val audited = events.single { it.first == "admin.account.remove" }
        assertEquals(admin.id, audited.second["admin_id"])
        assertEquals(fixture.groupId, audited.second["group_id"])
        assertFalse(audited.second.containsKey("phone"))
    }

    @Test
    fun `the tail may be typed with the leading ellipsis the page shows`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.removeAccount(
            admin.token,
            fixture.groupId,
            fixture.memberId,
            confirm = "…${fixture.phone.takeLast(4)}",
        )

        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertFalse(groupExists(fixture.groupId))
    }

    @Test
    fun `a wrong tail deletes nothing`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.removeAccount(
            admin.token,
            fixture.groupId,
            fixture.memberId,
            confirm = "0000",
        )

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(groupExists(fixture.groupId))
        assertTrue(accountExists(fixture.accountId))
        assertTrue(events.none { it.first == "admin.account.remove" })
    }

    @Test
    fun `a cross-site removal is refused and deletes nothing`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.removeAccount(
            admin.token,
            fixture.groupId,
            fixture.memberId,
            confirm = fixture.phone.takeLast(4),
        ) {
            header("Origin", "https://evil.example")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertTrue(groupExists(fixture.groupId))
        assertTrue(accountExists(fixture.accountId))
    }

    @Test
    fun `the erased phone can register again`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val removed = client.removeAccount(
            admin.token,
            fixture.groupId,
            fixture.memberId,
            fixture.phone.takeLast(4),
        )
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())

        // The console route's own account service is not wired in this test
        // config, so the re-registration rule is pinned on the service itself.
        val accounts = AccountService(db, TokenIssuer(db))
        val outcome = accounts.signUp(
            SignUpRequest(
                phone = fixture.phone,
                password = "hopademo2026",
                platform = "android",
                name = "Pixel",
                publicKey = base64Key(),
                alg = "x25519",
                selfWrappedKey = base64Key(),
            ),
            remoteAddress = "198.51.100.9",
        )

        assertTrue(outcome is AccountOutcome.Ok, outcome.toString())
    }

    /** A fresh 32-byte key as standard base64, which the account routes accept. */
    @Test
    fun `the devices page lists phones and PCs across groups`() = testApplication {
        val first = seedAccountGroup(phone = uniquePhone())
        val second = seedAccountGroup(phone = uniquePhone())
        addDevice(second.groupId, second.memberId, "windows", "Desk")
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.console(admin.token, "/console/phones")

        assertEquals(HttpStatusCode.OK, response.status)
        val html = response.bodyAsText()
        assertTrue(html.contains("Pixel"), html)
        assertTrue(html.contains("Desk"), html)
        assertTrue(html.contains(first.groupId), html)
        assertTrue(html.contains(second.groupId), html)
    }

    @Test
    fun `the devices page masks the phone until one row is revealed`() = testApplication {
        val phone = uniquePhone()
        val fixture = seedAccountGroup(phone = phone)
        val admin = seedAdminSession()
        application { module(config()) }

        val masked = client.console(admin.token, "/console/phones").bodyAsText()
        assertTrue(masked.contains("…4567"), masked)
        assertFalse(masked.contains(phone), "the full phone must not appear")

        val revealed = client.console(
            admin.token,
            "/console/phones?reveal=${fixture.deviceId}",
        ).bodyAsText()
        assertTrue(revealed.contains(phone), "the revealed row must carry the number")
        val audit = events.single { it.first == "admin.pii.reveal" }
        assertEquals(admin.id, audit.second["admin_id"])
        assertFalse(audit.second.containsValue(phone), "the reveal line must not carry the phone")
    }

    // -- groups -------------------------------------------------------------

    @Test
    fun `the groups page lists every group and links to its page`() = testApplication {
        val first = seedAccountGroup(displayName = "First-${UUID.randomUUID()}")
        val second = seedAccountGroup(displayName = "Second-${UUID.randomUUID()}")
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.console(admin.token, "/console/groups")

        assertEquals(HttpStatusCode.OK, response.status)
        val html = response.bodyAsText()
        assertTrue(html.contains("All groups"), html)
        assertTrue(html.contains(first.groupId), html)
        assertTrue(html.contains(second.groupId), html)
        assertTrue(html.contains("href=\"/console/group/${first.groupId}\""), html)
        assertTrue(html.contains("href=\"/console/group/${second.groupId}\""), html)
        // The lookup form and the existing route stay reachable.
        assertTrue(html.contains("action=\"/console/lookup\""), html)
        assertTrue(html.contains("href=\"/console/groups\""), html)
    }

    @Test
    fun `the group page renders members, grants, pendingKey and invites by state`() = testApplication {
        val memberName = "Alice-${UUID.randomUUID()}"
        val personalName = "Personal-${UUID.randomUUID()}"
        val fixture = seedAccountGroup(displayName = memberName)
        val personal = seedPersonalSpace(fixture.accountId, personalName)
        addDevice(personal.groupId, personal.memberId, "windows", "Studio")
        grant(fixture.groupId, fixture.memberId, "group.manage")
        val admin = seedAdminSession()
        val invites = PgInviteStore(db)
        val pendingSecret = "SENTINEL_INVITE_${UUID.randomUUID()}"
        val acceptedSecret = "SENTINEL_INVITE_${UUID.randomUUID()}"
        val expiredSecret = "SENTINEL_INVITE_${UUID.randomUUID()}"
        val pending = invites.insert(
            fixture.groupId,
            fixture.memberId,
            "parent",
            Tokens.hash(pendingSecret),
            System.currentTimeMillis() + 3_600_000,
        )!!
        val accepted = invites.insert(
            fixture.groupId,
            fixture.memberId,
            "child",
            Tokens.hash(acceptedSecret),
            System.currentTimeMillis() + 3_600_000,
        )!!
        invites.insert(
            fixture.groupId,
            fixture.memberId,
            "member",
            Tokens.hash(expiredSecret),
            System.currentTimeMillis() - 1_000,
        )
        db.tenant(fixture.groupId) { connection ->
            connection.prepareStatement(
                "update group_invites set accepted_at = now(), accepted_by_account_id = ?::uuid " +
                    "where id = ?::uuid",
            ).use {
                it.setString(1, fixture.accountId)
                it.setString(2, accepted.id)
                it.executeUpdate()
            }
        }
        application { module(config()) }

        val response = client.console(admin.token, "/console/group/${fixture.groupId}")

        assertEquals(HttpStatusCode.OK, response.status)
        val html = response.bodyAsText()
        // The shared group's members and grants, and the derived key state.
        assertTrue(html.contains(memberName), html)
        assertTrue(html.contains("group.manage"), html)
        assertTrue(html.contains("Pending key"), html)
        assertTrue(html.contains("pending"), html)
        // Devices come from the member's personal group, not this shared group.
        assertTrue(html.contains("Studio"), html)
        assertTrue(html.contains(personalName), html)
        assertTrue(html.contains("?group=${personal.groupId}"), html)
        // Both invites render by state; neither secret nor its hash appears.
        assertTrue(html.contains("parent"), html)
        assertTrue(html.contains("child"), html)
        assertTrue(html.contains("member"), html)
        assertTrue(html.contains("accepted"), html)
        assertTrue(html.contains("expired"), html)
        assertFalse(html.contains(pendingSecret), "a pending invite secret leaked")
        assertFalse(html.contains(acceptedSecret), "an accepted invite secret leaked")
        assertFalse(html.contains(expiredSecret), "an expired invite secret leaked")
        assertFalse(
            html.contains(Tokens.hex(Tokens.hash(pendingSecret))),
            "a pending invite hash leaked",
        )
        assertFalse(
            html.contains(Tokens.hex(Tokens.hash(acceptedSecret))),
            "an accepted invite hash leaked",
        )
        assertFalse(
            html.contains(Tokens.hex(Tokens.hash(expiredSecret))),
            "an expired invite hash leaked",
        )
        assertTrue(pending.kind == "parent", pending.kind)
    }

    @Test
    fun `a group page for another group does not leak that group's members`() = testApplication {
        val wantedName = "Wanted-${UUID.randomUUID()}"
        val strangerName = "Stranger-${UUID.randomUUID()}"
        val first = seedAccountGroup(displayName = wantedName)
        val second = seedAccountGroup(displayName = strangerName)
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(admin.token, "/console/group/${first.groupId}").bodyAsText()

        assertTrue(html.contains(wantedName), html)
        assertTrue(html.contains(first.groupId), html)
        assertFalse(html.contains(strangerName), "another group's member leaked")
        assertFalse(html.contains(second.groupId), "another group's id leaked")
        assertFalse(html.contains(second.deviceId), "another group's device leaked")
    }

    @Test
    fun `a missing group is 404 and a non-uuid group is 400`() = testApplication {
        val admin = seedAdminSession()
        application { module(config()) }

        assertEquals(
            HttpStatusCode.NotFound,
            client.console(admin.token, "/console/group/${UUID.randomUUID()}").status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.console(admin.token, "/console/group/not-a-uuid").status,
        )
    }

    @Test
    fun `console lookup pages answer 503 when admin lookups are disabled`() = testApplication {
        // Keep the admin-backed stores wired: the route guard, not a null store,
        // must answer 503 when the deployment skipped the admin functions.
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config(adminLookups = false)) }

        for (path in listOf(
            "/console/groups",
            "/console/group/${fixture.groupId}",
            "/console/lookup?query=${fixture.groupId}",
            "/console/phones",
        )) {
            val response = client.console(admin.token, path)
            assertEquals(HttpStatusCode.ServiceUnavailable, response.status, path)
            assertTrue(response.bodyAsText().contains("admin lookups are not provisioned"), path)
        }
    }

    // -- send an action -----------------------------------------------------

    @Test
    fun `the group page shows a send-an-action form`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(admin.token, "/console/lookup?query=${fixture.groupId}").bodyAsText()
        assertTrue(html.contains("Send an action"), html)
        assertTrue(html.contains("action=\"/console/action\""), html)
        assertTrue(html.contains("name=\"goal\""), html)
        assertTrue(html.contains("name=\"nonce\""), html)
    }

    @Test
    fun `an action for a device in another group is refused with no row`() = testApplication {
        val fixture = seedAccountGroup()
        val other = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.actionForm(admin.token, fixture.groupId, other.deviceId, "goal")
        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertEquals(0, taskCount(fixture.groupId))
        assertTrue(events.none { it.first == "admin.action.send" }, "no audit line may be written")
    }

    @Test
    fun `an empty goal is refused with 422`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.actionForm(admin.token, fixture.groupId, fixture.deviceId, "   ")
        assertEquals(HttpStatusCode.UnprocessableEntity, response.status)
        assertEquals(0, taskCount(fixture.groupId))
    }

    @Test
    fun `the status page shows the state and never the goal text`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val goal = "secret goal ${UUID.randomUUID()}"
        val accepted = client.actionForm(admin.token, fixture.groupId, fixture.deviceId, goal)
        assertEquals(HttpStatusCode.Accepted, accepted.status)
        assertFalse(accepted.bodyAsText().contains(goal), "the accepted page must not render the goal")

        val audit = events.single { it.first == "admin.action.send" }.second
        val taskId = audit["task_id"]!!
        val trace = audit["trace"]!!

        val status = client.console(admin.token, "/console/action/$taskId?group=${fixture.groupId}")
        assertEquals(HttpStatusCode.OK, status.status)
        val html = status.bodyAsText()
        assertTrue(html.contains("queued"), html)
        assertTrue(html.contains(trace), html)
        assertFalse(html.contains(goal), "the status page must never render the goal")
    }

    @Test
    fun `a stale non-terminal task is labelled expired, unclaimed`() = testApplication {
        val fixture = seedAccountGroup()
        val taskId = seedTask(
            fixture.groupId,
            fixture.memberId,
            fixture.deviceId,
            "queued",
            "now() - interval '1 minute'",
        )
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(
            admin.token,
            "/console/action/$taskId?group=${fixture.groupId}",
        ).bodyAsText()

        assertTrue(html.contains("expired, unclaimed"), html)
        // The row is not mutated: the state stays queued, only the label changes.
        assertTrue(html.contains("queued"), html)
    }

    @Test
    fun `the status page renders the span timeline in order`() = testApplication {
        val fixture = seedAccountGroup()
        val traceId = "a".repeat(32)
        val taskId = seedTracedTask(
            group = fixture.groupId,
            member = fixture.memberId,
            device = fixture.deviceId,
            traceId = traceId,
            spans = listOf(
                Triple("route", 1_000L, "ok"),
                Triple("deliver", 2_000L, "ok"),
                Triple("ack", 3_000L, "ok"),
            ),
            kinds = listOf("create", "deliver", "ack"),
            taskSentinel = "T_${UUID.randomUUID()}",
            eventSentinel = "E_${UUID.randomUUID()}",
        )
        val admin = seedAdminSession()
        application { module(config()) }

        val status = client.console(
            admin.token,
            "/console/action/$taskId?group=${fixture.groupId}",
        )
        assertEquals(HttpStatusCode.OK, status.status)
        val html = status.bodyAsText()

        // Each span renders as its own mono table cell; the trace table is the
        // only place `<td class="mono">route</td>` etc. can appear, so the
        // positions are unambiguous (unlike a bare "ack", which "Back to the
        // group" also contains).
        val routeAt = html.indexOf("<td class=\"mono\">route</td>")
        val deliverAt = html.indexOf("<td class=\"mono\">deliver</td>")
        val ackAt = html.indexOf("<td class=\"mono\">ack</td>")
        assertTrue(routeAt >= 0, html)
        assertTrue(deliverAt > routeAt, "spans must render in order: $html")
        assertTrue(ackAt > deliverAt, "spans must render in order: $html")
        assertTrue(html.contains(" ms"), "a span duration must render: $html")
    }

    @Test
    fun `the status page renders the event kinds in sequence`() = testApplication {
        val fixture = seedAccountGroup()
        val traceId = "b".repeat(32)
        val kinds = listOf("create", "deliver", "ack", "expired", "undeliverable", "cancel.ignored")
        val taskId = seedTracedTask(
            group = fixture.groupId,
            member = fixture.memberId,
            device = fixture.deviceId,
            traceId = traceId,
            spans = emptyList(),
            kinds = kinds,
            taskSentinel = "T_${UUID.randomUUID()}",
            eventSentinel = "E_${UUID.randomUUID()}",
        )
        val admin = seedAdminSession()
        application { module(config()) }

        val status = client.console(
            admin.token,
            "/console/action/$taskId?group=${fixture.groupId}",
        )
        assertEquals(HttpStatusCode.OK, status.status)
        val html = status.bodyAsText()

        // Each kind renders inside its own mono span, so ordering is asserted on
        // the wrapped token, not the bare word ("ack" would also match "Back").
        var previous = -1
        for (kind in kinds) {
            val at = html.indexOf("<span class=\"mono\">$kind</span>")
            assertTrue(at >= 0, "$kind missing: $html")
            assertTrue(at > previous, "events must render in sequence ($kind): $html")
            previous = at
        }
    }

    @Test
    fun `a task body and event body never appear on the status page`() = testApplication {
        val fixture = seedAccountGroup()
        val traceId = "c".repeat(32)
        val taskSentinel = "SENTINEL_TASK_${UUID.randomUUID()}"
        val eventSentinel = "SENTINEL_EVENT_${UUID.randomUUID()}"
        val taskId = seedTracedTask(
            group = fixture.groupId,
            member = fixture.memberId,
            device = fixture.deviceId,
            traceId = traceId,
            spans = listOf(Triple("route", 1_000L, "ok")),
            kinds = listOf("create", "deliver"),
            taskSentinel = taskSentinel,
            eventSentinel = eventSentinel,
        )
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(
            admin.token,
            "/console/action/$taskId?group=${fixture.groupId}",
        ).bodyAsText()

        assertTrue(html.contains("route"), html)
        assertTrue(html.contains("create"), html)
        assertFalse(html.contains(taskSentinel), "the task body must not render: $html")
        assertFalse(html.contains(eventSentinel), "the event body must not render: $html")
    }

    @Test
    fun `a cross-site action post is refused`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.actionForm(admin.token, fixture.groupId, fixture.deviceId, "goal") {
            header("Origin", "https://evil.example")
        }
        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertEquals(0, taskCount(fixture.groupId))
    }

    @Test
    fun `a non-uuid group or device is refused with 400`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        var response = client.actionForm(admin.token, "not-a-uuid", fixture.deviceId, "goal")
        assertEquals(HttpStatusCode.BadRequest, response.status)

        response = client.actionForm(admin.token, fixture.groupId, "not-a-uuid", "goal")
        assertEquals(HttpStatusCode.BadRequest, response.status)

        assertEquals(0, taskCount(fixture.groupId))
    }

    // -- sign out ------------------------------------------------------------

    @Test
    fun `an authenticated sign-out clears the cookie and redirects to sign-in`() = testApplication {
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.post("/console/sign-out") {
            header("Cookie", "hopa_admin=${admin.token}")
        }

        assertEquals(HttpStatusCode.SeeOther, response.status)
        assertEquals("/console/sign-in", response.headers[HttpHeaders.Location])

        val setCookie = response.headers[HttpHeaders.SetCookie]
        assertNotNull(setCookie)
        assertTrue(setCookie!!.contains("hopa_admin="), setCookie)
        assertTrue(setCookie.contains("Max-Age=0"), setCookie)
        assertTrue(setCookie.contains("HttpOnly"), setCookie)
        // Plain HTTP: the clearing cookie must carry the same (non-Secure) flag
        // as the sign-in cookie, or the browser keeps the old session.
        assertFalse(setCookie.contains("Secure"), setCookie)
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie)
        assertTrue(setCookie.contains("Path=/"), setCookie)
    }

    @Test
    fun `sign-out behind a TLS proxy clears a secure cookie`() = testApplication {
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.post("/console/sign-out") {
            header("Cookie", "hopa_admin=${admin.token}")
            header("X-Forwarded-Proto", "https")
        }

        assertEquals(HttpStatusCode.SeeOther, response.status)
        val setCookie = response.headers[HttpHeaders.SetCookie]
        assertNotNull(setCookie)
        assertTrue(setCookie!!.contains("Max-Age=0"), setCookie)
        assertTrue(setCookie.contains("Secure"), setCookie)
    }

    @Test
    fun `a cross-site sign-out is refused and the cookie stays`() = testApplication {
        val admin = seedAdminSession()
        application { module(config()) }

        val response = client.post("/console/sign-out") {
            header("Cookie", "hopa_admin=${admin.token}")
            header("Origin", "https://evil.example")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertFalse(response.headers.contains(HttpHeaders.SetCookie), "a cross-site sign-out must not clear the cookie")
    }

    @Test
    fun `an unauthenticated sign-out redirects to sign-in`() = testApplication {
        application { module(config()) }

        val response = client.post("/console/sign-out")
        assertEquals(HttpStatusCode.Found, response.status)
        assertEquals("/console/sign-in", response.headers[HttpHeaders.Location])
    }

    // -- shell and assets ----------------------------------------------------

    @Test
    fun `the assets route serves the three files and 404s anything else`() = testApplication {
        application { module(config()) }

        val css = client.get("/console/assets/app.css")
        assertEquals(HttpStatusCode.OK, css.status)
        assertEquals(ContentType.Text.CSS, css.contentType()?.withoutParameters())
        assertTrue(css.bodyAsText().contains("--paper"), "the stylesheet must carry the palette tokens")
        assertEquals("public, max-age=86400", css.headers[HttpHeaders.CacheControl])
        assertEquals("nosniff", css.headers["X-Content-Type-Options"])

        val mark = client.get("/console/assets/mark-80.png")
        assertEquals(HttpStatusCode.OK, mark.status)
        assertEquals(ContentType.Image.PNG, mark.contentType()?.withoutParameters())
        val markBytes = mark.bodyAsBytes()
        assertTrue(markBytes.isNotEmpty())
        assertTrue(markBytes.size < 50_000, "the 381 KB source must never be served")

        val favicon = client.get("/console/assets/favicon-32.png")
        assertEquals(HttpStatusCode.OK, favicon.status)
        assertEquals(ContentType.Image.PNG, favicon.contentType()?.withoutParameters())
        val faviconBytes = favicon.bodyAsBytes()
        assertTrue(faviconBytes.isNotEmpty())
        assertTrue(faviconBytes.size < 10_000, "the tab icon is the 32px derivative, not the source")

        val missing = client.get("/console/assets/nope.css")
        assertEquals(HttpStatusCode.NotFound, missing.status)
    }

    @Test
    fun `every signed-in page carries the shell, the rail and the mark`() = testApplication {
        val fixture = seedAccountGroup()
        val admin = seedAdminSession()
        application { module(config()) }

        for (path in listOf(
            "/console",
            "/console/lookup?query=${fixture.groupId}",
            "/console/phones",
            "/console/device/${fixture.deviceId}?group=${fixture.groupId}",
        )) {
            val html = client.console(admin.token, path).bodyAsText()
            assertTrue(html.contains("/console/assets/app.css"), "$path: stylesheet link")
            assertTrue(html.contains("/console/assets/favicon-32.png"), "$path: favicon link")
            assertTrue(html.contains("/console/assets/mark-80.png"), "$path: rail mark")
            assertTrue(html.contains("href=\"/console\""), "$path: Overview rail link")
            assertTrue(html.contains("href=\"/console/groups\""), "$path: Groups rail link")
            assertTrue(html.contains("href=\"/console/phones\""), "$path: Devices rail link")
            assertTrue(html.contains("aria-current=\"page\""), "$path: active rail item")
            assertTrue(html.contains("action=\"/console/sign-out\""), "$path: sign-out form")
            assertTrue(html.contains("Sign out"), "$path: sign-out label")
        }
    }

    @Test
    fun `the sign-in page carries the stylesheet and favicon but no rail`() = testApplication {
        application { module(config()) }

        val html = client.get("/console/sign-in").bodyAsText()
        assertTrue(html.contains("/console/assets/app.css"), html)
        assertTrue(html.contains("/console/assets/favicon-32.png"), html)
        assertFalse(html.contains("/console/assets/mark-80.png"), "the rail mark has no place on sign-in")
        assertFalse(html.contains("Sign out"), "no session to sign out of")
    }

    @Test
    fun `status renders as a dot and a word`() = testApplication {
        val fixture = seedAccountGroup()
        addDevice(fixture.groupId, fixture.memberId, "windows", "Desk")
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(admin.token, "/console/lookup?query=${fixture.groupId}").bodyAsText()
        assertTrue(html.contains("class=\"status"), html)
        assertTrue(html.contains("class=\"dot\""), html)
        assertTrue(html.contains("offline"), html)
    }

    @Test
    fun `the overview shows the four real stats and the recent devices`() = testApplication {
        val fixture = seedAccountGroup()
        addDevice(fixture.groupId, fixture.memberId, "windows", "Desk", seen = true)
        val admin = seedAdminSession()
        application { module(config()) }

        val html = client.console(admin.token, "/console").bodyAsText()
        assertTrue(html.contains("Online now"), html)
        assertTrue(html.contains("Revoked"), html)
        assertTrue(html.contains("stat-card"), html)
        assertTrue(html.contains("Pixel"), html)
        assertTrue(html.contains("Desk"), html)
    }

    private fun base64Key(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return java.util.Base64.getEncoder().encodeToString(bytes)
    }

    private fun groupExists(groupId: String): Boolean = db.tenant(groupId) { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("select count(*) from groups").use { rows ->
                rows.next()
                rows.getInt(1) > 0
            }
        }
    }

    private fun accountExists(accountId: String): Boolean = db.read { connection ->
        connection.prepareStatement("select count(*) from accounts where id = ?::uuid").use {
            it.setString(1, accountId)
            it.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1) > 0
            }
        }
    }

    private fun taskCount(group: String): Int = db.tenant(group) { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("select count(*) from tasks").use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
    }

    private suspend fun HttpClient.removeAccount(
        token: String,
        group: String,
        member: String,
        confirm: String,
        block: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = submitForm(
        url = "/console/account/remove",
        formParameters = Parameters.build {
            append("group", group)
            append("member", member)
            append("confirm", confirm)
        },
    ) {
        header("Cookie", "hopa_admin=$token")
        block()
    }
}
