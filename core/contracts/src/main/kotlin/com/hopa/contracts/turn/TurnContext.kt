package com.hopa.contracts.turn

import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.routing.RoutePreference

/** One step of an approved multi-app plan, as the loop sees it. */
data class PlanStep(
    val goal: String,
    /** The package the step names, or blank when no installed app matched the line. */
    val app: String = "",
)

data class TurnContext(
    val goal: String,
    /** The full user goal when [goal] is only one planned step of it. */
    val taskGoal: String = "",
    val history: List<ModelMessage> = emptyList(),
    val memory: String = "",
    val skills: String = "",
    /** What this phone can open right now; the model launches by these packages. */
    val installedApps: List<InstalledApp> = emptyList(),
    /** Which client is running: android, windows, harmonyos. */
    val platform: String = "",
    /** Send a screenshot with each model call; the model must accept images. */
    val vision: Boolean = false,

    /** Typed functions the foreground app publishes, already formatted. */
    val appFunctions: String = "",

    /** Documented provider operations, already formatted; empty when none. */
    val providers: String = "",

    /** True when the client can actually see and act on this device right now. */
    val phoneAccess: Boolean? = null,

    /** An approved multi-app plan: stop the turn at the first failed app step. */
    val stopOnAppFailure: Boolean = false,

    /** App choices the person made before; they only break a task tie. */
    val routePreferences: List<RoutePreference> = emptyList(),

    /** An approved multi-app plan, in order; empty when there is none. */
    val planSteps: List<PlanStep> = emptyList(),
)
