package com.hopa.backend.console

import com.hopa.backend.ServerConfig
import com.hopa.backend.accounts.Phones
import com.hopa.backend.admin.AccountRemoval
import com.hopa.backend.admin.AdminActionSender
import com.hopa.backend.admin.AdminIdentity
import com.hopa.backend.admin.AdminSessionOutcome
import com.hopa.backend.admin.DiagSender
import com.hopa.backend.admin.UUID_PATTERN
import com.hopa.backend.groups.InviteView
import com.hopa.backend.http.BodyTooLarge
import com.hopa.backend.http.receiveBoundedParameters
import com.hopa.backend.http.respondError
import com.hopa.backend.members.GroupMember
import com.hopa.backend.pairing.Tokens
import com.hopa.backend.pairing.remoteAddress
import com.hopa.backend.store.DeviceInventory
import com.hopa.backend.trace.TraceIds
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.html.respondHtml
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.JsonObject

/**
 * The operations console, server-rendered kotlinx.html pages behind
 * `/console`. The session is the opaque admin token in the `hopa_admin` cookie
 * (HttpOnly/Secure/SameSite=Strict); the token never appears in a URL, a log
 * or a rendered page. Every unauthenticated `/console*` request except the
 * sign-in form redirects to `/console/sign-in`.
 */

/** The states after which an action status page stops auto-refreshing. */
private val TERMINAL_ACTION_STATES = setOf("done", "failed", "cancelled")

/** One allowlisted console asset: its bytes and the content type to serve them as. */
private data class Asset(val body: ByteArray, val type: ContentType)

/**
 * The console's three committed assets, read once from the classpath. The
 * allowlist below serves only these; the 381 KB source image is never on it.
 */
private object ConsoleAssets {
    val css: ByteArray = read("/console/app.css")
    val mark80: ByteArray = read("/console/mark-80.png")
    val favicon: ByteArray = read("/console/favicon-32.png")

    private fun read(path: String): ByteArray =
        ConsoleAssets::class.java.getResourceAsStream(path)
            ?.use { it.readBytes() }
            ?: error("$path is missing from the backend resources")
}

fun Application.consoleRoutes(config: ServerConfig) {
    val diag = DiagSender.from(config)
    val actions = AdminActionSender.from(config)

    routing {
        // Public: the stylesheet and the two icon derivatives must load on the
        // sign-in page too. Allowlisted by name — no path join, no listing.
        get("/console/assets/{name}") {
            val asset = when (call.parameters["name"]) {
                "app.css" -> Asset(ConsoleAssets.css, ContentType.Text.CSS)
                "mark-80.png" -> Asset(ConsoleAssets.mark80, ContentType.Image.PNG)
                "favicon-32.png" -> Asset(ConsoleAssets.favicon, ContentType.Image.PNG)
                else -> null
            } ?: run {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            call.response.header(HttpHeaders.CacheControl, "public, max-age=86400")
            call.response.header("X-Content-Type-Options", "nosniff")
            call.respondBytes(asset.body, asset.type)
        }

        get("/console/sign-in") {
            call.respondHtml(HttpStatusCode.OK, ConsoleViews.signIn(error = false, shell = shell(config, null)))
        }

        post("/console/sign-in") {
            val sessions = config.adminSessions
            if (sessions == null) {
                call.respondHtml(HttpStatusCode.Unauthorized, ConsoleViews.signIn(error = true, shell = shell(config, null)))
                return@post
            }
            // Login CSRF: a cross-site form POST could otherwise sign this
            // browser into the attacker's admin account. Reject when a browser
            // Origin names a different host than the one this request reached.
            if (call.crossSite()) {
                call.respond(HttpStatusCode.Forbidden)
                return@post
            }
            val params = try {
                call.receiveBoundedParameters()
            } catch (_: BodyTooLarge) {
                call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    "E_SCHEMA",
                    "request body is larger than 64 KiB",
                )
                return@post
            }
            val email = params["email"].orEmpty()
            val password = params["password"].orEmpty()
            when (val outcome = sessions.signIn(email, password, remoteAddress(call))) {
                is AdminSessionOutcome.Ok -> {
                    call.response.cookies.append(
                        Cookie(
                            name = "hopa_admin",
                            value = outcome.value.token,
                            path = "/",
                            secure = call.secureCookie(),
                            httpOnly = true,
                            extensions = mapOf("SameSite" to "Strict"),
                        ),
                    )
                    call.response.headers.append(HttpHeaders.Location, "/console")
                    call.respond(HttpStatusCode.SeeOther)
                }

                is AdminSessionOutcome.Refused ->
                    call.respondHtml(HttpStatusCode.Unauthorized, ConsoleViews.signIn(error = true, shell = shell(config, null)))
            }
        }

        post("/console/sign-out") {
            call.consoleAdminOrRedirect(config) ?: return@post
            // The same login-CSRF guard as sign-in and account removal: a
            // cross-site post must never clear this browser's admin session.
            if (call.crossSite()) {
                call.respond(HttpStatusCode.Forbidden)
                return@post
            }
            // Expire the cookie in place: same name/path/scope as sign-in, zero
            // max-age so the browser drops it immediately. A POST, not a GET, so
            // a link or prefetch can never clear the session.
            call.response.cookies.append(
                Cookie(
                    name = "hopa_admin",
                    value = "",
                    path = "/",
                    maxAge = 0,
                    secure = call.secureCookie(),
                    httpOnly = true,
                    extensions = mapOf("SameSite" to "Strict"),
                ),
            )
            call.response.headers.append(HttpHeaders.Location, "/console/sign-in")
            call.respond(HttpStatusCode.SeeOther)
        }

        get("/console") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            call.respondHtml(
                HttpStatusCode.OK,
                ConsoleViews.overview(overviewStats(config), shell(config, admin)),
            )
        }

        get("/console/lookup") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            if (!call.consoleLookupsOr503(config, admin)) return@get
            val lookup = config.groupLookup
            if (lookup == null) {
                call.respondHtml(HttpStatusCode.ServiceUnavailable, ConsoleViews.error(503, "group lookup is not configured", shell(config, admin)))
                return@get
            }
            val query = call.request.queryParameters["query"]?.trim().orEmpty()
            val reveal = call.request.queryParameters["reveal"] == "1"
            if (query.isEmpty()) {
                call.respondHtml(
                    HttpStatusCode.OK,
                    ConsoleViews.lookupForm("Enter a phone number, member id or group id.", shell(config, admin)),
                )
                return@get
            }
            if (Phones.normalize(query) == null && !UUID_PATTERN.matches(query)) {
                call.respondHtml(
                    HttpStatusCode.BadRequest,
                    ConsoleViews.lookupError(query, "query must be an E.164 phone number or a uuid", shell(config, admin)),
                )
                return@get
            }
            val rows = lookup.lookup(admin.adminId, query).map { row ->
                ConsoleLookupRow(
                    groupId = row.groupId,
                    memberId = row.memberId,
                    displayName = row.displayName,
                    maskedPhone = row.phone?.let { "…" + it.takeLast(4) },
                    verified = row.verified,
                    accountStatus = row.accountStatus,
                    queueDepth = config.db.queueDepth(row.groupId),
                    devices = config.devicesFor(row.groupId),
                    // The full number only on an explicit request, and only into
                    // the response: it still never reaches the access log.
                    fullPhone = if (reveal) row.phone else null,
                )
            }
            call.respondHtml(HttpStatusCode.OK, ConsoleViews.lookupResults(query, rows, shell(config, admin)))
        }

        get("/console/groups") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            if (!call.consoleLookupsOr503(config, admin)) return@get
            val groups = config.groupList
            if (groups == null) {
                call.respondHtml(
                    HttpStatusCode.ServiceUnavailable,
                    ConsoleViews.error(503, "group list is not configured", shell(config, admin)),
                )
                return@get
            }
            call.respondHtml(
                HttpStatusCode.OK,
                ConsoleViews.groups(
                    groups.list().map {
                        ConsoleGroupRow(
                            id = it.id,
                            name = it.name,
                            kind = it.kind,
                            type = it.type,
                            memberCount = it.memberCount,
                        )
                    },
                    shell(config, admin),
                ),
            )
        }

        get("/console/group/{id}") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            if (!call.consoleLookupsOr503(config, admin)) return@get
            val groupId = call.parameters["id"].orEmpty()
                .takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (groupId == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "group id must be a uuid", shell(config, admin)))
                return@get
            }
            val groups = config.groupList
            if (groups == null) {
                call.respondHtml(
                    HttpStatusCode.ServiceUnavailable,
                    ConsoleViews.error(503, "group list is not configured", shell(config, admin)),
                )
                return@get
            }
            val all = groups.list()
            val group = all.firstOrNull { it.id == groupId }
            if (group == null) {
                call.respondHtml(HttpStatusCode.NotFound, ConsoleViews.error(404, "no such group", shell(config, admin)))
                return@get
            }
            val inventory = config.devices as? DeviceInventory
            val members = config.members.list(groupId)
            val namesById = members.associate { it.id to it.displayName }
            val personalByAccount = all
                .filter { it.kind == "personal" && it.ownerAccountId != null }
                .associateBy { it.ownerAccountId!! }
            val memberRows = members.map { member ->
                val personal = member.accountId?.let(personalByAccount::get)
                // A member's devices live in that member's own personal group,
                // never in this shared group. The admin read is still scoped to
                // the one personal group named here.
                val devices = personal
                    ?.let { inventory?.adminList(it.id) }
                    .orEmpty()
                    .map { device ->
                        ConsoleDevice(
                            id = device.id,
                            platform = device.platform,
                            name = device.name,
                            lastSeenAt = device.lastSeenAt,
                            revokedAt = device.revokedAt,
                            online = config.registry.online(device.id),
                        )
                    }
                ConsoleMemberRow(
                    id = member.id,
                    displayName = member.displayName,
                    kind = member.kind,
                    hasAccount = member.hasAccount,
                    grants = member.grants.map { grant ->
                        ConsoleGrant(
                            permission = grant.permission,
                            subject = grant.subjectMemberId?.let { namesById[it] ?: it },
                        )
                    },
                    pendingKey = member.pendingKey,
                    online = member.online,
                    personalGroupId = personal?.id,
                    personalGroupName = personal?.name,
                    devices = devices,
                )
            }
            val now = Instant.now()
            val inviteRows = config.invites.list(groupId)
                .map { invite -> inviteRow(invite, now, members, namesById) }
                .sortedWith(compareBy({ inviteRank(it.state) }, { it.expiresAt }))
            call.respondHtml(
                HttpStatusCode.OK,
                ConsoleViews.group(
                    group = ConsoleGroupSummary(
                        id = group.id,
                        name = group.name,
                        kind = group.kind,
                        type = group.type,
                        memberCount = group.memberCount,
                    ),
                    members = memberRows,
                    invites = inviteRows,
                    shell = shell(config, admin),
                ),
            )
        }

        get("/console/phones") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            if (!call.consoleLookupsOr503(config, admin)) return@get
            val list = config.deviceList
            if (list == null) {
                call.respondHtml(
                    HttpStatusCode.ServiceUnavailable,
                    ConsoleViews.error(503, "device inventory is not configured", shell(config, admin)),
                )
                return@get
            }
            val reveal = call.request.queryParameters["reveal"]
            val rows = list.list()
            if (reveal != null) {
                val phone = rows.firstOrNull { it.deviceId == reveal }?.phone
                if (phone != null) {
                    // The reveal is the deliberate PII read; the list itself only
                    // ever renders the masked tail.
                    config.log.event(
                        "admin.pii.reveal",
                        mapOf(
                            "admin_id" to admin.adminId,
                            "query_kind" to "device",
                            "query_hash" to Tokens.hex(Tokens.hash(phone)).take(16),
                        ),
                    )
                }
            }
            call.respondHtml(
                HttpStatusCode.OK,
                ConsoleViews.phones(
                    rows.map { row ->
                        ConsolePhoneRow(
                            deviceId = row.deviceId,
                            groupId = row.groupId,
                            platform = row.platform,
                            name = row.name,
                            online = config.registry.online(row.deviceId),
                            lastSeenAt = row.lastSeenAt,
                            revoked = row.revoked,
                            maskedPhone = row.phone?.let { "…" + it.takeLast(4) },
                            fullPhone = if (reveal == row.deviceId) row.phone else null,
                        )
                    },
                    shell(config, admin),
                ),
            )
        }

        get("/console/device/{id}") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            val deviceId = call.parameters["id"].orEmpty()
                .takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (deviceId == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "device id must be a uuid", shell(config, admin)))
                return@get
            }
            val group = call.groupOrNull()
            if (group == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "group is required and must be a uuid", shell(config, admin)))
                return@get
            }
            val inventory = config.devices as? DeviceInventory
            if (inventory == null) {
                call.respondHtml(HttpStatusCode.ServiceUnavailable, ConsoleViews.error(503, "device inventory is not configured", shell(config, admin)))
                return@get
            }
            val row = inventory.adminList(group).firstOrNull { it.id == deviceId }
            if (row == null) {
                call.respondHtml(HttpStatusCode.NotFound, ConsoleViews.error(404, "no such device in this group", shell(config, admin)))
                return@get
            }
            call.respondHtml(
                HttpStatusCode.OK,
                ConsoleViews.device(
                    ConsoleDevice(
                        id = row.id,
                        platform = row.platform,
                        name = row.name,
                        lastSeenAt = row.lastSeenAt,
                        revokedAt = row.revokedAt,
                        online = config.registry.online(row.id),
                    ),
                    group = group,
                    shell = shell(config, admin),
                ),
            )
        }

        post("/console/device/{id}/diag") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@post
            val deviceId = call.parameters["id"].orEmpty()
                .takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (deviceId == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "device id must be a uuid", shell(config, admin)))
                return@post
            }
            val params = try {
                call.receiveBoundedParameters()
            } catch (_: BodyTooLarge) {
                call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    "E_SCHEMA",
                    "request body is larger than 64 KiB",
                )
                return@post
            }
            val group = params["group"]
                ?.takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (group == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "group is required and must be a uuid", shell(config, admin)))
                return@post
            }
            val type = params["type"].orEmpty()
            when (val result = diag.send(admin.adminId, deviceId, group, type, JsonObject(emptyMap()))) {
                is DiagSender.Result.Accepted -> call.respondHtml(
                    HttpStatusCode.Accepted,
                    ConsoleViews.diagAccepted(result.taskId, result.trace, result.state, deviceId, shell(config, admin)),
                )

                is DiagSender.Result.Refused -> call.respondHtml(
                    result.status,
                    ConsoleViews.error(result.status.value, result.message, shell(config, admin)),
                )
            }
        }

        post("/console/action") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@post
            // The same login-CSRF guard as the sign-in and removal forms: a
            // cross-site post must never author an action on someone's device.
            if (call.crossSite()) {
                call.respond(HttpStatusCode.Forbidden)
                return@post
            }
            val params = try {
                call.receiveBoundedParameters()
            } catch (_: BodyTooLarge) {
                call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    "E_SCHEMA",
                    "request body is larger than 64 KiB",
                )
                return@post
            }
            val group = params["group"]
                ?.takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            val device = params["device"]
                ?.takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (group == null || device == null) {
                call.respondHtml(
                    HttpStatusCode.BadRequest,
                    ConsoleViews.error(400, "group and device must be uuids", shell(config, admin)),
                )
                return@post
            }
            val goal = params["goal"].orEmpty()
            // The nonce is the form's fresh UUID, used as the task's messageId.
            // A missing or malformed nonce is minted here rather than refused;
            // the form always sends one, so a replay still dedupes.
            val nonce = params["nonce"]
                ?.takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
                ?: UUID.randomUUID().toString()
            when (val result = actions.send(admin.adminId, device, group, goal, nonce)) {
                is AdminActionSender.Result.Accepted -> call.respondHtml(
                    HttpStatusCode.Accepted,
                    ConsoleViews.actionAccepted(
                        taskId = result.taskId,
                        state = result.state,
                        trace = result.trace,
                        target = device,
                        group = group,
                        shell = shell(config, admin),
                    ),
                )

                is AdminActionSender.Result.Refused -> call.respondHtml(
                    result.status,
                    ConsoleViews.error(result.status.value, result.message, shell(config, admin)),
                )
            }
        }

        get("/console/action/{taskId}") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@get
            val taskId = call.parameters["taskId"].orEmpty()
                .takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (taskId == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "task id must be a uuid", shell(config, admin)))
                return@get
            }
            val group = call.groupOrNull()
            if (group == null) {
                call.respondHtml(HttpStatusCode.BadRequest, ConsoleViews.error(400, "group is required and must be a uuid", shell(config, admin)))
                return@get
            }
            val task = config.tasks.find(taskId, group)
            if (task == null) {
                call.respondHtml(HttpStatusCode.NotFound, ConsoleViews.error(404, "no such action in this group", shell(config, admin)))
                return@get
            }
            // A non-terminal task past its deadline is labelled "expired,
            // unclaimed" read-only: the row is not touched here. Expiry itself is
            // claimed on the tenant's next hello, so this page may show the label
            // before a device has connected to close it.
            val expired = task.state !in TERMINAL_ACTION_STATES && task.deadlineAt <= System.currentTimeMillis()
            // The span timeline and the event kinds in sequence. The task's trace
            // is a traceparent; the trace store keys spans by its 32-hex id, so it
            // is stripped here. Only operation, timing and status reach the page,
            // and only the event kinds — never a body or a sealed blob.
            val spans = config.traceQuery
                ?.let { query -> TraceIds.traceId(task.trace)?.let { query.spans(group, it) } }
                .orEmpty()
                .map { ConsoleSpan(operation = it.operation, startedAt = it.startedAt, durationMs = it.durationMs, status = it.status) }
            val events = config.tasks.eventKinds(task.id, group)
            call.respondHtml(
                HttpStatusCode.OK,
                ConsoleViews.actionStatus(
                    taskId = task.id,
                    state = task.state,
                    trace = task.trace,
                    target = task.to,
                    group = group,
                    createdAt = Instant.ofEpochMilli(task.ts).toString(),
                    terminal = task.state in TERMINAL_ACTION_STATES,
                    expired = expired,
                    spans = spans,
                    events = events,
                    shell = shell(config, admin),
                ),
            )
        }

        post("/console/account/remove") {
            val admin = call.consoleAdminOrRedirect(config) ?: return@post
            // The same login-CSRF guard as the sign-in form: a cross-site post
            // must never delete a group.
            if (call.crossSite()) {
                call.respond(HttpStatusCode.Forbidden)
                return@post
            }
            val removal = config.accountRemoval
            val lookup = config.groupLookup
            if (removal == null || lookup == null) {
                call.respondHtml(
                    HttpStatusCode.ServiceUnavailable,
                    ConsoleViews.error(503, "account removal is not configured", shell(config, admin)),
                )
                return@post
            }
            val params = try {
                call.receiveBoundedParameters()
            } catch (_: BodyTooLarge) {
                call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    "E_SCHEMA",
                    "request body is larger than 64 KiB",
                )
                return@post
            }
            val group = params["group"]
                ?.takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            val member = params["member"]
                ?.takeIf { UUID_PATTERN.matches(it) }
                ?.let { UUID.fromString(it).toString() }
            if (group == null || member == null) {
                call.respondHtml(
                    HttpStatusCode.BadRequest,
                    ConsoleViews.error(400, "group and member are required uuids", shell(config, admin)),
                )
                return@post
            }
            val row = lookup.lookup(admin.adminId, group)
                ?.firstOrNull { it.memberId == member }
            if (row == null || row.accountStatus == "none") {
                call.respondHtml(
                    HttpStatusCode.BadRequest,
                    ConsoleViews.error(400, "no account behind this member", shell(config, admin)),
                )
                return@post
            }
            val tail = row.phone?.takeLast(4)
            // The page shows "…4998"; accept either the four digits or the
            // exact text it asked for, so following the label always works.
            val typed = params["confirm"]?.trim()?.removePrefix("…")
            if (tail == null || typed != tail) {
                call.respondHtml(
                    HttpStatusCode.BadRequest,
                    ConsoleViews.error(400, "type the last four digits shown to confirm", shell(config, admin)),
                )
                return@post
            }
            when (val outcome = removal.remove(admin.adminId, row.groupId, row.memberId)) {
                is AccountRemoval.Outcome.Removed -> call.respondHtml(
                    HttpStatusCode.OK,
                    ConsoleViews.removed(outcome.groupId, outcome.devices, shell(config, admin)),
                )

                is AccountRemoval.Outcome.Refused -> call.respondHtml(
                    HttpStatusCode.BadRequest,
                    ConsoleViews.error(400, outcome.message, shell(config, admin)),
                )
            }
        }

        // Catch-all for unknown `/console` sub-paths, registered last so the
        // defined routes above always win. An unauthenticated caller is sent to
        // the sign-in form; an authenticated caller gets an empty 404 (no page
        // content, no token leak).
        route("/console/{...}") {
            handle {
                if (call.consoleIdentity(config) == null) {
                    call.respondRedirect("/console/sign-in")
                } else {
                    call.respond(HttpStatusCode.NotFound)
                }
            }
        }
    }
}

/** The console session: the opaque admin token held in the `hopa_admin` cookie. */
private fun ApplicationCall.consoleIdentity(config: ServerConfig): AdminIdentity? {
    val token = request.cookies["hopa_admin"]?.takeIf { it.isNotEmpty() }
    return token?.let { config.adminAuth?.adminFor(it) }
}

/** The shell chrome every page shares: version, live DB state, admin email. */
private fun shell(config: ServerConfig, admin: AdminIdentity?): Shell =
    Shell(version = config.version, db = config.db.status(), adminEmail = admin?.email)

/**
 * The Overview's four stats and six most recent devices, computed only from the
 * device inventory and the live registry — nothing is invented. An absent
 * inventory (no database) is empty, never a guess.
 */
private fun overviewStats(config: ServerConfig): ConsoleOverview {
    val rows = config.deviceList?.list().orEmpty()
    val recent = rows
        .sortedByDescending { it.lastSeenAt }
        .take(6)
        .map { row ->
            ConsoleRecentDevice(
                id = row.deviceId,
                name = row.name,
                platform = row.platform,
                groupId = row.groupId,
                lastSeenAt = row.lastSeenAt,
                online = config.registry.online(row.deviceId),
                revoked = row.revoked,
            )
        }
    return ConsoleOverview(
        devices = rows.size,
        online = rows.count { config.registry.online(it.deviceId) },
        groups = rows.map { it.groupId }.toSet().size,
        revoked = rows.count { it.revoked },
        recent = recent,
    )
}

/** Resolves the cookie identity, redirecting to the sign-in form when absent. */
private suspend fun ApplicationCall.consoleAdminOrRedirect(config: ServerConfig): AdminIdentity? {
    val identity = consoleIdentity(config)
    if (identity == null) {
        respondRedirect("/console/sign-in")
    }
    return identity
}

/**
 * The console pages that read tenant rows through the optional admin functions
 * answer a stable 503 when the deployment skipped them. Without this guard a
 * missing `admin_*` function surfaces as a 500 instead of the sign-in page's
 * 503 neighbour. The sign-in and sign-out pages never call an admin function.
 */
private suspend fun ApplicationCall.consoleLookupsOr503(config: ServerConfig, admin: AdminIdentity): Boolean {
    if (config.adminLookups) return true
    respondHtml(
        HttpStatusCode.ServiceUnavailable,
        ConsoleViews.error(503, "admin lookups are not provisioned on this database", shell(config, admin)),
    )
    return false
}

/** The `group` query parameter as a canonical uuid, or null. */
private fun ApplicationCall.groupOrNull(): String? =
    request.queryParameters["group"]
        ?.takeIf { UUID_PATTERN.matches(it) }
        ?.let { UUID.fromString(it).toString() }

/**
 * True when the request carries an `Origin` whose host differs from the host it
 * reached. Browsers send `Origin` on cross-site form POSTs; a matching or absent
 * Origin (curl, tests) is not cross-site. The console is browser-only, so this is
 * the login-CSRF guard.
 */
private fun ApplicationCall.crossSite(): Boolean {
    val origin = request.header(HttpHeaders.Origin) ?: return false
    val originHost = runCatching { java.net.URI(origin).host }.getOrNull() ?: return false
    // A browser always sends Host; fall back to the local bind only for engines
    // (like the test host) that do not set it.
    val requestHost = request.header(HttpHeaders.Host)?.substringBefore(':') ?: request.local.serverHost
    return !originHost.equals(requestHost, ignoreCase = true)
}

/**
 * True when the session cookie must carry `Secure`: the caller reached us over
 * HTTPS. A local run is plain HTTP, and a browser rejects a `Secure` cookie set
 * over HTTP, so hard-coding it would bounce every console sign-in back to the
 * form. Behind a TLS-terminating proxy (Render) the container sees HTTP, so the
 * proxy's `X-Forwarded-Proto` is the source of truth; otherwise use the scheme
 * of the connection itself.
 */
private fun ApplicationCall.secureCookie(): Boolean {
    val forwarded = request.header("X-Forwarded-Proto")
        ?.substringBefore(',')
        ?.trim()
        ?.lowercase()
    if (!forwarded.isNullOrEmpty()) return forwarded == "https"
    return request.local.scheme.equals("https", ignoreCase = true)
}

/** One invite's derived state and display names; the secret and its hash never enter. */
private fun inviteRow(
    invite: InviteView,
    now: Instant,
    members: List<GroupMember>,
    namesById: Map<String, String>,
): ConsoleInviteRow {
    val state = when {
        invite.acceptedAt != null -> "accepted"
        runCatching { Instant.parse(invite.expiresAt) <= now }.getOrDefault(false) -> "expired"
        else -> "pending"
    }
    return ConsoleInviteRow(
        kind = invite.kind,
        state = state,
        createdBy = namesById[invite.createdBy] ?: invite.createdBy,
        expiresAt = invite.expiresAt,
        acceptedAt = invite.acceptedAt,
        acceptedBy = invite.acceptedBy?.let { accountId ->
            members.firstOrNull { it.accountId == accountId }?.displayName ?: accountId
        },
    )
}

/** Pending invites first, then accepted, then expired. */
private fun inviteRank(state: String): Int = when (state) {
    "pending" -> 0
    "accepted" -> 1
    else -> 2
}

/** The device inventory of one group with live presence attached. */
private fun ServerConfig.devicesFor(groupId: String): List<ConsoleDevice> {
    val inventory = devices as? DeviceInventory ?: return emptyList()
    return inventory.adminList(groupId).map { row ->
        ConsoleDevice(
            id = row.id,
            platform = row.platform,
            name = row.name,
            lastSeenAt = row.lastSeenAt,
            revokedAt = row.revokedAt,
            online = registry.online(row.id),
        )
    }
}
