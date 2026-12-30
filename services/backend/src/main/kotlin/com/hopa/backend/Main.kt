package com.hopa.backend

import com.hopa.backend.accounts.AccountService
import com.hopa.backend.accounts.AdminSeed
import com.hopa.backend.accounts.LogSmsPort
import com.hopa.backend.accounts.OtpService
import com.hopa.backend.accounts.SmsPort
import com.hopa.backend.accounts.accountRoutes
import com.hopa.backend.accounts.otpRoutes
import com.hopa.backend.admin.AccountRemoval
import com.hopa.backend.admin.AdminAuth
import com.hopa.backend.admin.AdminDeviceList
import com.hopa.backend.admin.AdminGroupList
import com.hopa.backend.admin.AdminSessions
import com.hopa.backend.admin.GroupLookup
import com.hopa.backend.admin.adminRoutes
import com.hopa.backend.admin.adminSessionRoutes
import com.hopa.backend.admin.lookupRoutes
import com.hopa.backend.auth.AuthPort
import com.hopa.backend.board.InMemoryBoardStore
import com.hopa.backend.board.boardRoutes
import com.hopa.backend.board.scopeKeyRoutes
import com.hopa.backend.console.consoleRoutes
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.gateway.gatewayRoutes
import com.hopa.backend.groups.GroupStore
import com.hopa.backend.groups.InviteStore
import com.hopa.backend.groups.PgGroupStore
import com.hopa.backend.groups.PgInviteStore
import com.hopa.backend.groups.groupRoutes
import com.hopa.backend.groups.inviteRoutes
import com.hopa.backend.http.fileRoutes
import com.hopa.backend.http.healthRoutes
import com.hopa.backend.http.knowledgeRoutes
import com.hopa.backend.http.modelRoutes
import com.hopa.backend.identity.AuthMode
import com.hopa.backend.identity.dmExchangeService
import com.hopa.backend.identity.exchangeRoutes
import com.hopa.backend.log.JsonEventLog
import com.hopa.backend.members.GroupMembership
import com.hopa.backend.members.MemberStore
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.members.memberRoutes
import com.hopa.backend.pairing.PairingService
import com.hopa.backend.pairing.PendingPairingService
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.pairing.deviceRoutes
import com.hopa.backend.pairing.pairingRoutes
import com.hopa.backend.pairing.pendingPairingRoutes
import com.hopa.backend.pairing.tokenRoutes
import com.hopa.backend.personal.PersonalKeyStore
import com.hopa.backend.personal.PgPersonalKeyStore
import com.hopa.backend.personal.personalKeyRoutes
import com.hopa.backend.push.FcmSender
import com.hopa.backend.push.GuardedPush
import com.hopa.backend.push.PushPort
import com.hopa.backend.push.ServiceAccountFcmAuth
import com.hopa.backend.store.Database
import com.hopa.backend.store.DbProbe
import com.hopa.backend.store.PgBlobStore
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import com.hopa.backend.store.PgSyncStore
import com.hopa.backend.store.PgTaskStore
import com.hopa.backend.store.PostgresProbe
import com.hopa.backend.sync.InMemorySyncStore
import com.hopa.backend.sync.syncRoutes
import com.hopa.backend.tasks.DeviceDirectory
import com.hopa.backend.tasks.InMemoryTaskStore
import com.hopa.backend.tasks.TaskStore
import com.hopa.backend.trace.PgTraceStore
import com.hopa.backend.trace.TraceRecorder
import com.hopa.backend.trace.traceRoutes
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json

/** How often coalesced board wakes are checked. */
private const val BOARD_WAKE_FLUSH_SECONDS = 2L

fun Application.module(config: ServerConfig) {
    install(ContentNegotiation) {
        json(Json { explicitNulls = false; encodeDefaults = true })
    }
    healthRoutes(config)
    knowledgeRoutes(config)
    modelRoutes(config)
    pairingRoutes(config)
    pendingPairingRoutes(config)
    accountRoutes(config)
    otpRoutes(config)
    exchangeRoutes(config)
    tokenRoutes(config)
    deviceRoutes(config)
    adminRoutes(config)
    adminSessionRoutes(config)
    lookupRoutes(config)
    consoleRoutes(config)
    traceRoutes(config)
    fileRoutes(config)
    boardRoutes(config)
    syncRoutes(config)
    scopeKeyRoutes(config)
    memberRoutes(config)
    groupRoutes(config)
    inviteRoutes(config)
    personalKeyRoutes(config)
    gatewayRoutes(config)
}

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val version = System.getenv("HOPA_VERSION") ?: "0.1.0"
    val authMode = AuthMode.fromEnvironment()
    val adminLookups = when (val raw = System.getenv("HOPA_ADMIN_LOOKUPS")) {
        null -> true
        else -> raw.toBooleanStrictOrNull()
            ?: error("HOPA_ADMIN_LOOKUPS must be true or false")
    }

    // Migrations finish before the listener opens: a container that cannot
    // migrate must fail its health check, not serve against half a schema.
    // The admin lookups are a separate, optional history: managed Postgres
    // providers without a superuser set HOPA_ADMIN_LOOKUPS=false.
    val database = Database.fromEnvironment()
    database?.migrate()
    if (database != null && adminLookups) database.applyAdminLookups()
    database?.let { db ->
        AdminSeed(db).upsertFromEnv(
            System.getenv("HOPA_ADMIN_EMAIL"),
            System.getenv("HOPA_ADMIN_PASSWORD"),
        )
    }

    val auth: PgAuth? = database?.let(::PgAuth)
    // The registry exists before the issuer: a reused refresh token must both
    // cut the durable device and close its live socket.
    val registry = DeviceRegistry()
    val pgDevices: PgDevices? = database?.let(::PgDevices)
    val devices: DeviceDirectory = pgDevices ?: DeviceDirectory.Empty
    val tokens = database?.let { db ->
        TokenIssuer(
            db,
            onRevoke = { deviceId, groupId ->
                pgDevices?.revokeDevice(deviceId, groupId)
                auth?.revoke(deviceId)
                registry.kick(deviceId)
            },
        )
    }

    val fcmProject = System.getenv("HOPA_FCM_PROJECT")
    val fcmCredentials = System.getenv("HOPA_FCM_CREDENTIALS")
    val push: PushPort = if (fcmProject != null && fcmCredentials != null) {
        GuardedPush(
            FcmSender(
                projectId = fcmProject,
                auth = ServiceAccountFcmAuth(fcmCredentials),
            ),
        )
    } else {
        PushPort.None
    }

    // Board wakes held back by coalescing go out once their window has passed.
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "board-wake-flush").apply { isDaemon = true }
    }.scheduleWithFixedDelay(
        { runCatching { push.flushBoardWakes() } },
        BOARD_WAKE_FLUSH_SECONDS,
        BOARD_WAKE_FLUSH_SECONDS,
        TimeUnit.SECONDS,
    )

    val traceStore = database?.let { PgTraceStore(it) }
    val eventLog = JsonEventLog()

    val accountService: AccountService? = if (database != null && tokens != null) {
        AccountService(database, tokens = tokens)
    } else {
        null
    }

    // SMS OTP is off by default: no transport is wired and the routes answer
    // E_UNSUPPORTED. Enabling it also swaps in the dev-only LogSmsPort, which is
    // the only transport this deployment ships.
    val smsEnabled = System.getenv("HOPA_SMS_ENABLED") == "true"
    val sms: SmsPort? = if (smsEnabled) LogSmsPort() else null
    val otp: OtpService? = if (smsEnabled && sms != null && accountService != null) {
        OtpService(accountService, sms)
    } else {
        null
    }

    // DigitalMate identity config is required only in digitalmate mode;
    // standalone mode must not touch HOPA_DM_* at all.
    val exchange = if (authMode == AuthMode.DIGITALMATE) {
        val db = database ?: error("HOPA_AUTH_MODE=digitalmate requires a database")
        val accounts = accountService ?: error("HOPA_AUTH_MODE=digitalmate requires account storage")
        dmExchangeService(System.getenv(), db, accounts, eventLog)
    } else {
        null
    }

    val config = ServerConfig(
        version = version,
        auth = auth ?: AuthPort.DenyAll,
        adminAuth = database?.let(::AdminAuth),
        adminLookups = adminLookups,
        adminSessions = database?.let(::AdminSessions),
        groupLookup = database?.let { GroupLookup(it, eventLog) },
        accountRemoval = if (database != null && pgDevices != null) {
            AccountRemoval(database, pgDevices, registry::kick, eventLog)
        } else {
            null
        },
        deviceList = database?.let(::AdminDeviceList),
        // The group list reads an optional admin function; without the admin
        // history the console renders 503 instead of calling a missing function.
        groupList = if (database != null && adminLookups) AdminGroupList(database) else null,
        devices = devices,
        registry = registry,
        db = database?.let(::PostgresProbe) ?: DbProbe.Unconfigured,
        pairing = if (database != null && tokens != null) {
            PairingService(database, tokens = tokens)
        } else {
            null
        },
        pendingPairings = database?.let(::PendingPairingService),
        accounts = accountService,
        authMode = authMode,
        exchange = exchange,
        smsEnabled = smsEnabled,
        sms = sms,
        otp = otp,
        bootstrapToken = System.getenv("HOPA_BOOTSTRAP_TOKEN"),
        tokenIssuer = tokens,
        tasks = database?.let { PgTaskStore(it) } ?: InMemoryTaskStore(),
        boardStore = database?.let { PgBoardStore(it) } ?: InMemoryBoardStore(),
        syncStore = database?.let { PgSyncStore(it) } ?: InMemorySyncStore(),
        blobStore = database?.let(::PgBlobStore),
        members = database?.let { PgMemberStore(it, registry) } ?: MemberStore.Empty,
        membership = database?.let { PgGroupMembership(it) } ?: GroupMembership.Empty,
        groups = database?.let { PgGroupStore(it) } ?: GroupStore.Empty,
        invites = database?.let { PgInviteStore(it) } ?: InviteStore.Empty,
        personalKeys = database?.let { PgPersonalKeyStore(it) } ?: PersonalKeyStore.Empty,
        push = push,
        traces = traceStore ?: TraceRecorder.None,
        traceQuery = traceStore,
        log = eventLog,
    )

    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        module(config)
    }.start(wait = true)
}
