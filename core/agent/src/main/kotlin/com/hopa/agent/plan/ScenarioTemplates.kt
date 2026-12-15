package com.hopa.agent.plan

import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.ScenarioTemplate
import com.hopa.decision.anchor.ScenarioTemplateStep
import com.hopa.decision.anchor.ScreenMatcher

/**
 * Builds a [MissionPlan] from a known scenario template (ADR-0037): the
 * trigger's named groups fill the steps' `${...}` slots, and every filled
 * mission must parse against the anchor app's own mission templates - the
 * same conservative contract the anchors use on the user's words, so a bad
 * fill stops before anything is tapped. A `<result:...>` slot is left for
 * the runner to resolve at run time from the earlier step's collected
 * values.
 */
object ScenarioTemplates {
    private val varSlot = Regex("""\$\{(\w+)\}""")
    private val resultSlot = Regex("""<result:[A-Za-z0-9]+\.[A-Za-z0-9_]+>""")

    /** The trigger's named groups the templates reference through `${...}`. */
    fun requiredVars(template: ScenarioTemplate): Set<String> {
        val names = LinkedHashSet<String>()
        for (step in template.steps) {
            varSlot.findAll(step.mission).forEach { names += it.groupValues[1] }
            for (value in step.vars.values) varSlot.findAll(value).forEach { names += it.groupValues[1] }
        }
        return names
    }

    /**
     * The plan for a goal a known scenario covers, or null. A template whose
     * filled missions do not parse against the anchor apps does not apply
     * (the model or the person decides instead).
     */
    fun match(templates: List<ScenarioTemplate>, anchors: List<AnchorApp>, goal: String): MissionPlan? {
        for (template in templates) {
            val matcher = template.trigger.toPattern().matcher(goal)
            if (!matcher.find()) continue
            val vars = LinkedHashMap<String, String>()
            for (name in requiredVars(template)) {
                val value = runCatching { matcher.group(name) }.getOrNull() ?: continue
                vars[name] = unquote(value.trim())
            }
            val steps = template.steps.mapNotNull { step -> build(step, vars, anchors) }
            if (steps.size != template.steps.size) continue
            return MissionPlan(goal = goal, steps = steps, stopOnAppFailure = true)
        }
        return null
    }

    /**
     * One filled step, or null when the app is unknown or the filled mission
     * does not parse. `<result:...>` slots are probed with a neutral value so
     * the parse check sees the mission's final shape without inventing data.
     */
    fun build(step: ScenarioTemplateStep, vars: Map<String, String>, anchors: List<AnchorApp>): MissionPlanStep? {
        val anchor = anchors.firstOrNull { it.id == step.app || it.name == step.app } ?: return null
        val merged = HashMap(vars)
        merged.putAll(step.vars)
        val mission = ScreenMatcher.fill(step.mission, merged)
        val probe = mission.replace(resultSlot, "a value")
        val parsed = MissionParser.parse(anchor, probe)
        if (parsed.status != "OK") return null
        return MissionPlanStep(
            app = anchor.id.ifBlank { anchor.name },
            kind = step.kind,
            mission = mission,
            needs = step.needs,
            outward = step.outward,
        )
    }

    /** Surrounding matching quotes are writing marks, not part of the value. */
    private fun unquote(value: String): String {
        if (value.length >= 2 && value.first() == value.last() && value.first() in "\"'") {
            return value.substring(1, value.length - 1)
        }
        return value
    }
}
