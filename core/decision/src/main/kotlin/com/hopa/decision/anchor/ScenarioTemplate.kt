package com.hopa.decision.anchor

/**
 * One known multi-app anchor chain, from `spec/scenarios/<name>.json`
 * (ADR-0037). The trigger's named groups feed the steps' mission templates;
 * a `<result:<app>.<slot>>` placeholder in a mission is filled at run time
 * from the earlier step's collected value.
 */
data class ScenarioTemplate(
    val name: String,
    val description: String,
    val trigger: Regex,
    val steps: List<ScenarioTemplateStep>,
)
