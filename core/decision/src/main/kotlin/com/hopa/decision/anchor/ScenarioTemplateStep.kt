package com.hopa.decision.anchor

/** One step of a known multi-app anchor chain (ADR-0037). */
data class ScenarioTemplateStep(
    /** The anchor app id the step runs in ("maps", "gmail", ...). */
    val app: String,
    /** The mission kind of the app's template the step fills ("navigate"). */
    val kind: String,
    /** The mission template: `${vars}` from the trigger, `<result:...>` from earlier steps. */
    val mission: String,
    /** Extra variables the step supplies itself (a fixed subject, a forwarded body). */
    val vars: Map<String, String> = emptyMap(),
    /** `<app>.<slot>` values the step requires from earlier steps. */
    val needs: List<String> = emptyList(),
    /** The step sends something out (Gmail Send): the person is asked first. */
    val outward: Boolean = false,
)
