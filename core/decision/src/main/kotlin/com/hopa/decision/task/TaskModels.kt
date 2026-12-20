package com.hopa.decision.task

/**
 * The single-app task contract (ADR-0037): what the model break prompt hands to
 * the one-app tool. The model only selects an app and task id from the shared
 * JSON catalog and fills typed arguments; it never writes URLs, intents or API
 * payloads. The tool renders those from the catalog.
 */
data class AppTask(
    /** The catalog app id ("gmail", "maps", ...). */
    val app: String,
    /** The catalog task id ("send", "navigate", ...). */
    val task: String,
    /** Typed arguments declared by the task; values are plain strings. */
    val arguments: Map<String, String> = emptyMap(),
)

/** One typed parameter of a catalog task. */
data class TaskParam(
    /** text/email/recipient/username/phone/url/date/enum, validated like MissionParser fields. */
    val type: String,
    val required: Boolean = true,
    val values: List<String> = emptyList(),
    val default: String = "",
    val description: String = "",
    /** A valid example, used by the catalog check and the prompt digest. */
    val example: String = "",
)

/** A value derived from one parameter (Maps: mode -> travelmode / bymode). */
data class TaskDerived(
    val source: String,
    val values: Map<String, String>,
)

/**
 * One entry channel of a catalog task. Channels are tried in order:
 * deeplink -> intent -> api -> anchor UI. A channel is only a template; the
 * tool validates it before it becomes an [com.hopa.contracts.wire.Action] and
 * the action still goes through ActionExecutor and the gate.
 */
data class TaskChannel(
    /** deeplink, intent or api. */
    val type: String,
    /** The Action kind emitted: system.openLink, system.share, system.addEvent, api.call, ... */
    val actionKind: String,
    val androidAction: String = "",
    val url: String = "",
    val text: String = "",
    val urlPrefixes: List<String> = emptyList(),
    /** Argument names substituted raw into a URL (already a full URL, e.g. a link argument). */
    val rawArgs: List<String> = emptyList(),
    /** Parameter name -> type it must satisfy for this channel to apply (Gmail mailto needs an email). */
    val requires: Map<String, String> = emptyMap(),
    val provider: String = "",
    val operation: String = "",
    val function: String = "",
    val parameters: Map<String, String> = emptyMap(),
    val landing: Set<String> = emptySet(),
    val landingByMode: Map<String, Set<String>> = emptyMap(),
    val progress: Set<String> = emptySet(),
    val satisfiesTyped: Boolean = false,
)

/** The UI anchor fallback: the mission template and optional anchor mission kind. */
data class AnchorFallback(
    val kind: String = "",
    val mission: String = "",
)

/** One catalog task definition. */
data class AppTaskSpec(
    val id: String,
    val description: String = "",
    val params: Map<String, TaskParam> = emptyMap(),
    val derived: Map<String, TaskDerived> = emptyMap(),
    val channels: List<TaskChannel> = emptyList(),
    val anchor: AnchorFallback = AnchorFallback(),
)

/** One catalog app definition. */
data class AppTaskApp(
    val id: String,
    val name: String,
    val packageName: String,
    /** The anchor app id whose mission patterns and graph run the fallback. */
    val anchor: String,
    val tasks: List<AppTaskSpec>,
)

/**
 * One task resolved by the tool: the validated arguments, the channel plans in
 * priority order, and the anchor mission that runs if every channel misses.
 * [problems] non-empty means the task/arguments were rejected before any action.
 */
data class ResolvedAppTask(
    val app: AppTaskApp,
    val spec: AppTaskSpec?,
    val args: Map<String, String>,
    val channels: List<com.hopa.decision.anchor.AnchorIntent>,
    val anchorMission: String,
    val anchorKind: String = "",
    val problems: List<String> = emptyList(),
) {
    val ok: Boolean get() = problems.isEmpty()
}
