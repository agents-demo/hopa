package com.hopa.backend

import com.hopa.backend.accounts.AccountService
import com.hopa.backend.accounts.OtpService
import com.hopa.backend.accounts.SmsPort
import com.hopa.backend.admin.AccountRemoval
import com.hopa.backend.admin.AdminAuth
import com.hopa.backend.admin.AdminDeviceList
import com.hopa.backend.admin.AdminGroupList
import com.hopa.backend.admin.AdminSessions
import com.hopa.backend.admin.GroupLookup
import com.hopa.backend.auth.AuthPort
import com.hopa.backend.board.BoardStore
import com.hopa.backend.board.InMemoryBoardStore
import com.hopa.backend.files.BlobStore
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.groups.GroupStore
import com.hopa.backend.groups.InviteStore
import com.hopa.backend.http.RateLimiter
import com.hopa.backend.identity.AuthMode
import com.hopa.backend.identity.ExchangeService
import com.hopa.backend.log.EventLog
import com.hopa.backend.members.GroupMembership
import com.hopa.backend.members.MemberStore
import com.hopa.backend.pairing.PairingApi
import com.hopa.backend.pairing.PendingPairingService
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.personal.PersonalKeyStore
import com.hopa.backend.push.PushPort
import com.hopa.backend.store.DbProbe
import com.hopa.backend.sync.InMemorySyncStore
import com.hopa.backend.sync.SyncStore
import com.hopa.backend.tasks.DeviceDirectory
import com.hopa.backend.tasks.InMemoryTaskStore
import com.hopa.backend.tasks.TaskStore
import com.hopa.backend.trace.TraceQuery
import com.hopa.backend.trace.TraceRecorder

/**
 * Everything the application needs that comes from outside a test: the build
 * version, the auth port, the device directory and the database probe. Secrets
 * are read from the environment in [main], never defaulted here.
 */
data class ServerConfig(
    val version: String,
    val auth: AuthPort = AuthPort.DenyAll,
    /** Admin console tokens; absent when this deployment has no database. */
    val adminAuth: AdminAuth? = null,
    /** True only when the admin lookup functions were provisioned on this database. */
    val adminLookups: Boolean = true,
    /** The admin sign-in issuer; absent without a database. */
    val adminSessions: AdminSessions? = null,
    /** The admin group lookup; absent without a database. */
    val groupLookup: GroupLookup? = null,
    /** The admin account eraser; absent without a database. */
    val accountRemoval: AccountRemoval? = null,
    /** Every device across groups, for the console inventory; absent without a database. */
    val deviceList: AdminDeviceList? = null,
    /** Every group, for the console's group list; absent without a database. */
    val groupList: AdminGroupList? = null,
    val devices: DeviceDirectory = DeviceDirectory.Empty,
    /** The one in-memory presence registry shared by the gateway and device routes. */
    val registry: DeviceRegistry = DeviceRegistry(),
    val db: DbProbe = DbProbe.Unconfigured,
    val pairing: PairingApi? = null,
    val pendingPairings: PendingPairingService? = null,
    val accounts: AccountService? = null,
    /** Auth mode; standalone by default so existing deployments and tests behave as before. */
    val authMode: AuthMode = AuthMode.STANDALONE,
    /** The DigitalMate exchange service; only constructed in digitalmate mode. */
    val exchange: ExchangeService? = null,
    /** Master switch for the SMS OTP routes; false by default (no SMS provider). */
    val smsEnabled: Boolean = false,
    /** The one SMS transport, provided only when [smsEnabled] is true. */
    val sms: SmsPort? = null,
    /** The OTP state machine, constructed only when [smsEnabled] and accounts exist. */
    val otp: OtpService? = null,
    val bootstrapToken: String? = null,
    val tokenIssuer: TokenIssuer? = null,
    val tasks: TaskStore = InMemoryTaskStore(),
    /** The board log and scope-key wraps (ADR-0033); Postgres in production. */
    val boardStore: BoardStore = InMemoryBoardStore(),
    /** The per-member sync op log (V10); Postgres in production. */
    val syncStore: SyncStore = InMemorySyncStore(),
    /** The file blobs (V11); Postgres in production. Absent without a database. */
    val blobStore: BlobStore? = null,
    /** The group's members and their permissions (V7); Postgres in production. */
    val members: MemberStore = MemberStore.Empty,
    /** The account's live membership rows, checked before any tenant is set. */
    val membership: GroupMembership = GroupMembership.Empty,
    /** The group catalogue and the caller's permissions (week 4); Postgres in production. */
    val groups: GroupStore = GroupStore.Empty,
    /** Single-use group invites (V12.6); Postgres in production. */
    val invites: InviteStore = InviteStore.Empty,
    /** Personal-space key wraps (V12.3); Postgres in production. */
    val personalKeys: PersonalKeyStore = PersonalKeyStore.Empty,
    val messageLimit: RateLimiter = RateLimiter(20, 1_000),
    val log: EventLog = EventLog.None,
    val push: PushPort = PushPort.None,
    val traces: TraceRecorder = TraceRecorder.None,
    val traceQuery: TraceQuery? = null,
    /** Where the served model files and models.v1.json live; blank serves an empty manifest. */
    val modelsDir: String = "",
)
