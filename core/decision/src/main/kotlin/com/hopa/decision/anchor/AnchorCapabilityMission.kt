package com.hopa.decision.anchor

/**
 * One model-facing mission shape of an anchor app, generated from
 * `spec/anchors/<app>/app.json`, `prompts.json` and `app-tasks.v1.json`.
 * Regexes stay in `app.json` for [MissionParser]; the model only ever sees
 * this clean contract (kind, typed fields, choices, template and examples).
 */
data class AnchorCapabilityMission(
    val kind: String,
    val description: String = "",
    val fields: Map<String, String> = emptyMap(),
    val choices: Map<String, List<String>> = emptyMap(),
    val defaults: Map<String, String> = emptyMap(),
    val templates: List<String> = emptyList(),
    val examples: List<String> = emptyList(),
)
