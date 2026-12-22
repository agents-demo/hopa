package com.hopa.decision.anchor

import com.hopa.contracts.wire.Action

/**
 * One resolved entry channel or API action for a single-app task (ADR-0037).
 *
 * The task tool renders this from the single app-tasks JSON catalog; it is
 * never written by the model. Deep links/intents are navigation, not a result:
 * the anchor still reads the screen and only accepts the states in [landing];
 * anything else tries the next channel and finally falls back to the anchor UI
 * operations. An `api` channel reuses an internal HOPA action (for example
 * `system.addEvent`, `api.call` or `app.function`) and still goes through
 * ActionExecutor and the approval gate.
 *
 * [satisfiesTyped] marks missions whose entry already carried the value the UI
 * flow would have typed (Maps origin/destination); [progress] names graph
 * progress states the entry already covered (the Calendar event-template link
 * carries the date, so the picker's date-entered step is already satisfied).
 */
data class AnchorIntent(
    val packageName: String,
    val androidAction: String = "",
    val url: String = "",
    val landing: Set<String> = emptySet(),
    val satisfiesTyped: Boolean = false,
    val progress: Set<String> = emptySet(),
    /** The Action kind emitted: `system.openLink`, `system.share`, `system.addEvent`, `api.call`, ... */
    val actionKind: String = "system.openLink",
    /** Text payload for `system.share`, `system.addEvent`, provider/app-function parameters. */
    val text: String? = null,
    /** The app/provider the action targets; defaults to [packageName]. */
    val app: String? = null,
    /** Operation/function reference for `api.call` / `app.function`. */
    val ref: String? = null,
    /** The catalog channel type (deeplink, intent, api). */
    val channelType: String = "",
) {
    fun toAction(): Action = Action(
        kind = actionKind,
        app = app ?: packageName,
        url = url.takeIf { it.isNotBlank() },
        text = text,
        ref = ref,
    )
}
