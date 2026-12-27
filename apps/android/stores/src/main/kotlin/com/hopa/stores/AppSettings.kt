package com.hopa.stores

/**
 * The gateway a fresh install points at. Pairing replaces it with the address
 * carried by the hopa://pair link, and Disconnect restores this value.
 */
const val DEFAULT_BACKEND_URL = "wss://hopa-backend-test.onrender.com/v1/gateway"

data class AppSettings(
    val provider: String = "stub",
    val endpoint: String = "https://api.deepseek.com/v1",
    val model: String = "deepseek-v4-flash",
    /** Which installed model file answers when the provider is `on-device`. */
    val activeModelId: String = "",
    val profile: String = "everyday",
    val notifyAnswers: Boolean = true,
    val selectedConversation: String = "",
    val bridgeUrl: String = "",
    val useBridge: Boolean = true,
    val accessibilityAllowed: Boolean = true,
    val tone: String = "friendly",
    val chattiness: String = "balanced",
    /** auto, background, onscreen or bridge; auto is the only one a user needs. */
    val screenPath: String = "auto",
    /** Show the numbered plan and wait for one approval before acting. */
    val planFirst: Boolean = false,
    /** Repeat a goal that worked before without asking the model. */
    val replaySkills: Boolean = true,
    /** Run a recognized command (open, back, home, scroll, wait) without a model. */
    val instantCommands: Boolean = true,
    /**
     * Where a step comes from: `auto` (a graph for known apps, the model
     * otherwise), `model` (the model only) or `graph` (graphs only).
     */
    val stepSource: String = "auto",
    /**
     * The Steps mode saved while the phone has no network. Offline Hopa runs
     * `graph` only (no model call) and remembers the model-capable mode here;
     * when a network returns it is restored and this becomes empty again.
     */
    val stepSourceBeforeOffline: String = "",
    /**
     * Ask the planner before deterministic recipe/graph/command rungs in Auto
     * mode. On by default; off restores deterministic first.
     */
    val plannerFirst: Boolean = true,
    /**
     * Let the on-device tree ranker choose a step before the model does.
     * Off by default: it needs a downloaded 140M-parameter model and it is an
     * experimental path, not a validated controller.
     */
    val treeRanker: Boolean = false,
    /**
     * Enable the 3-tier Anchor -> Hybrid (packed mmBERT + lazy CPU VLM) -> Remote
     * escalation ladder. Off by default until Android NDK parity is validated.
     */
    val hybridLadder: Boolean = false,
    /**
     * Read text from screens whose accessibility tree carries no labels.
     * Off by default: OCR captures pixels, and that needs an explicit opt-in.
     */
    val ocr: Boolean = false,
    /**
     * When the on-device model is not sure, ask the API model with the same
     * request. Off by default: it means the screen and the goal leave the phone.
     */
    val cloudFallback: Boolean = false,
    /** Attach a screenshot to each model call (needs a model that sees images). */
    val vision: Boolean = false,
    /**
     * The cut-out mascot on the page is the default. The framed plush picture
     * stays as the opt-in look for anyone who prefers the badge.
     */
    val mascotFramed: Boolean = false,
    /** Packages whose typed calls, messages and closing skip the question. */
    val trustedApps: Set<String> = emptySet(),
    /** Packages whose notifications may appear in today's digest; empty means none. */
    val notificationApps: Set<String> = emptySet(),
    /**
     * Which decision layer decides: `off` (the model, as before), `auto` (the
     * best allowed layer per action class) or a layer id. An unknown id falls
     * back to auto with a notice, never to a silent change of what executes.
     */
    val decisionMode: String = "off",
    /** Record what the layers that were not applied would have decided. */
    val shadowDecisions: Boolean = false,
    /**
     * Model licences the person accepted, as `id:sha256`. A re-downloaded or
     * updated file has a different hash and asks again.
     */
    val acceptedModelLicences: Set<String> = emptySet(),
    /** Address of the gateway this device is paired with. */
    val backendUrl: String = DEFAULT_BACKEND_URL,
    /** Identity this device was given when it joined the group. */
    val backendDeviceId: String = "",
    val backendGroupId: String = "",
    /**
     * The last sync seq this device pulled and applied. Plain metadata, not a
     * secret: a lost cursor only means the next pull replays ops it already
     * holds, which the store dedupes.
     */
    val backendSyncSeq: Long = 0,
    /**
     * The group and device [backendSyncSeq] was applied in. A seq without
     * its owner means nothing: another group's position sits above this
     * one's earliest ops, so a mismatched cursor starts again at 0.
     */
    val backendSyncGroupId: String = "",
    val backendSyncDeviceId: String = "",
    /**
     * The titles the server is known to hold, as a JSON object
     * `{"threadId":"title"}`. It survives a restart, so a title is only pushed
     * when the local one differs from this record.
     */
    val backendSyncedTitles: String = "",
    /**
     * The group [backendSyncedTitles] describes. Titles from another
     * group are not this group's history and cannot suppress a push.
     */
    val backendSyncedTitlesGroupId: String = "",
    /**
     * Bumped whenever the stored credential tuple (identity, tokens, group
     * key) is written. A pass captures it before the reads and checks it again
     * after: a change means part of the tuple was replaced under it.
     */
    val backendCredentialEpoch: Long = 0,
    /**
     * The person chose "use this phone without an account". It wins over the
     * gateway until a real sign-in clears it, so a reachable gateway cannot
     * trap them on the sign-in screen.
     */
    val accountSkipped: Boolean = false,
    /** The E.164 number this phone signed in with, shown on the Account page. */
    val backendPhone: String = "",
)
