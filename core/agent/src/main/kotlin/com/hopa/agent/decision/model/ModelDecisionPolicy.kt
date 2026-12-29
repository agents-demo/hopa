package com.hopa.agent.decision.model

import com.hopa.agent.action.AddEventToTyped
import com.hopa.agent.action.MapsLink
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.StepPolicy
import com.hopa.agent.prompt.AppCatalogBlock
import com.hopa.agent.prompt.CompactScreenRenderer
import com.hopa.agent.prompt.CompactSystemPrompt
import com.hopa.agent.prompt.ContextBudget
import com.hopa.agent.prompt.InstalledAppsBlock
import com.hopa.agent.prompt.PlanBlock
import com.hopa.agent.prompt.ScreenRenderer
import com.hopa.agent.prompt.SystemPromptBuilder
import com.hopa.catalog.routing.AppRouter
import com.hopa.catalog.routing.CatalogRoutes
import com.hopa.catalog.routing.RouterHint
import com.hopa.catalog.routing.TaskClass
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.observation.tree.NodeAnchor

/**
 * The language-model policy: it builds the prompt from the observation, asks the
 * provider and turns the reply into a [Decision]. Everything model-shaped lives
 * here, so a graph or a rule layer never has to pretend to be a model.
 */
class ModelDecisionPolicy(
    private val steps: StepPolicy,
    /** The tables this client uses; read per call, so an update applies next turn. */
    private val knowledge: () -> CatalogSnapshot,
    private val promptBuilder: SystemPromptBuilder = SystemPromptBuilder(),
    private val budget: ContextBudget = ContextBudget(),
    private val screenRenderer: ScreenRenderer = ScreenRenderer(),
    private val parser: DecisionParser = DecisionParser(),
    /** 0 keeps the whole screen; a local model passes a smaller ceiling. */
    private val screenLimit: Int = 0,
    /** A local model gets the short system prompt and compact screen list. */
    private val compact: Boolean = false,
    private val compactScreenRenderer: CompactScreenRenderer = CompactScreenRenderer(),
) : DecisionPolicy {
    override val name: String = "model"

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val context = input.context
        val observation = input.observation
        val tables = knowledge()
        val catalogTargets = CatalogRoutes.targets(context.installedApps, context.platform, tables)
        // A plan step routes its own app; without a plan the original goal does.
        val planStep = PlanBlock.current(
            steps = context.planSteps,
            foreground = observation?.app.orEmpty(),
            launched = input.launchedApps,
            step = input.step,
        )
        val routeGoal = planStep?.goal?.takeIf { it.isNotBlank() }
            ?: context.taskGoal.takeIf { it.isNotBlank() }
            ?: context.goal
        val goalPrompt = context.taskGoal.takeIf { it.isNotBlank() && it != context.goal }
            ?.let {
                "FULL GOAL: $it\n\nCURRENT STEP: ${context.goal}\n\n" +
                    "Do only the CURRENT STEP now; the full goal's other steps run after this one. " +
                    "When the current step is done, reply with one short plain-text sentence. " +
                    "Once the screen confirms it is achieved, stop; do not keep exploring other " +
                    "filters, menus or screens. Use the list already shown and do not change a " +
                    "date filter unless the step asks for a different period. " +
                    "If a detail it asks for is not on the screen or file, say it is not shown. " +
                    "When reading records from a file, image or list, report every field shown for " +
                    "each matching record, including category and note. When copying records into " +
                    "another app, keep every field (name, amount, category, note) and leave out " +
                    "any marker or instruction that only selected the row and is not part of the " +
                    "record itself."
            }
            ?: context.goal
        val task = TaskClass.of(routeGoal)
        val preferred = context.routePreferences
            .filter { it.task.equals(task?.label, ignoreCase = true) }
            .map { it.packageName.lowercase() }
            .toSet()
        val goalText = routeGoal.lowercase()
        val targets = CatalogRoutes.withInstalled(catalogTargets, context.installedApps) { app ->
            app.packageName.lowercase() in preferred || appMatchesGoal(app, goalText)
        }
        val route = AppRouter.route(routeGoal, targets, context.routePreferences)
        val known = catalogTargets.filter { it.bundle.isNotBlank() }.map { it.bundle.lowercase() }.toSet()
        val installed = if (
            context.platform.equals("android", ignoreCase = true) ||
            context.installedApps.isNotEmpty()
        ) {
            InstalledAppsBlock().text(context.installedApps, known)
        } else {
            ""
        }
        val system = if (compact) {
            val goalLower = routeGoal.lowercase()
            val compactApps = context.installedApps.asSequence()
                .filter { it.label.isNotBlank() && it.packageName.isNotBlank() }
                .filter { it.packageName.lowercase() !in known }
                .distinctBy { it.packageName }
                .sortedWith(
                    compareByDescending<com.hopa.contracts.ports.InstalledApp> {
                        appMatchesGoal(it, goalLower)
                    }.thenBy { it.label.lowercase() },
                )
                .take(
                    if (route.target?.bundle?.isNotBlank() == true) {
                        COMPACT_ROUTED_APPS_LIMIT
                    } else {
                        COMPACT_APPS_LIMIT
                    },
                )
                .toList()
            val appList = if (compactApps.isEmpty()) {
                ""
            } else {
                "\n\nAPPS:\n" + "label - package:\n" +
                    compactApps.joinToString("\n") {
                        "${it.label.take(40)} - ${it.packageName}"
                    }
            }
            val routerHint = RouterHint.text(route, input.webAvailable, input.visibleWeb)
                .takeIf { it.isNotBlank() }
                ?.let { "\n\n$it" }
                .orEmpty()
            val extras = buildList {
                context.memory.trim().takeIf { it.isNotEmpty() }?.let {
                    add("CONTEXT:\n" + it.take(COMPACT_MEMORY_CHARS))
                }
                val plan = PlanBlock.text(context.planSteps, planStep).trim()
                if (plan.isNotEmpty()) add(plan.take(COMPACT_PLAN_CHARS))
                val skills = context.skills.trim()
                if (skills.isNotEmpty()) add("SKILLS:\n" + skills.take(COMPACT_SKILLS_CHARS))
                val typed = typedFunctions(context.appFunctions).trim()
                if (typed.isNotEmpty()) add(typed.take(COMPACT_TYPED_CHARS))
                val providers = context.providers.trim()
                if (providers.isNotEmpty()) add(providers.take(COMPACT_PROVIDERS_CHARS))
            }.joinToString("\n\n")
            val extrasBlock = if (extras.isEmpty()) "" else "\n\n$extras"
            CompactSystemPrompt.TEXT + appList + routerHint + extrasBlock
        } else {
            promptBuilder.build(
                memory = context.memory,
                skills = context.skills,
                apps = listOf(
                    AppCatalogBlock.text(targets),
                    installed,
                    typedFunctions(context.appFunctions),
                ).filter { it.isNotEmpty() }.joinToString("\n\n"),
                plan = PlanBlock.text(context.planSteps, planStep),
                providers = context.providers,
                routerHint = RouterHint.text(route, input.webAvailable, input.visibleWeb),
                surfaceAvailable = observation != null,
                webAvailable = input.webAvailable,
                visibleWeb = input.visibleWeb,
                phoneAccess = context.phoneAccess,
                vision = context.vision,
            )
        }
        val notesForModel = budget.fit(input.notes).let { if (compact) it.takeLast(COMPACT_NOTES) else it }
        val fittedHistory = if (compact) {
            budget.fit(context.history)
                .takeLast(COMPACT_HISTORY_MESSAGES)
                .map { message ->
                    message.copy(content = message.content.take(COMPACT_HISTORY_CHARS))
                }
        } else {
            budget.fit(context.history)
        }
        val messages = buildList {
            add(ModelMessage("system", system))
            addAll(fittedHistory)
            add(ModelMessage("user", goalPrompt))
            // Old notes are trimmed like history: every step's screen would
            // otherwise pile up into hundreds of thousands of prompt tokens.
            // The latest screen is always placed last so it is unambiguous.
            addAll(notesForModel)
            observation?.let { add(ModelMessage("user", screenFor(it))) }
            if (input.atStepLimit) {
                add(ModelMessage("user", STEP_LIMIT))
            }
        }

        if (input.atStepLimit) {
            val reply = runCatching {
                steps.next(ModelRequest(messages, images = listOfNotNull(input.screenshot)))
            }.getOrElse { error ->
                return DecisionOutcome(
                    Decision.Failed(HopaError(ErrorCodes.MODEL, error.message ?: "model failed")),
                )
            }
            return DecisionOutcome(
                Decision.Say(ModelReplyText.clean(reply.text)),
                reply.usage,
                raw = reply.text,
                policy = name,
            )
        }

        // One malformed JSON reply should not sink a whole task. Give the
        // model the parse error and let it answer again, bounded.
        val conversation = messages.toMutableList()
        var usage = com.hopa.contracts.model.ModelUsage()
        var replyText = ""
        var proposed: com.hopa.contracts.wire.Action? = null
        var outcome: ParseOutcome? = null
        var attempt = 0
        while (attempt < MAX_PARSE_ATTEMPTS) {
            attempt += 1
            val reply = runCatching {
                steps.next(ModelRequest(conversation, images = listOfNotNull(input.screenshot)))
            }.getOrElse { error ->
                // A reasoning model can spend the whole completion budget on
                // hidden reasoning and return no content; a provider can also
                // drop one request with a transient 5xx. Retry both, bounded,
                // instead of failing a long task on a single glitch.
                val message = error.message ?: "model failed"
                val empty = message.contains("empty answer", ignoreCase = true)
                val transient = empty ||
                    Regex("""model HTTP (5\d\d|429)""").containsMatchIn(message) ||
                    message.contains("closed connection", ignoreCase = true) ||
                    message.contains("failed to connect", ignoreCase = true) ||
                    message.contains("timeout", ignoreCase = true)
                if (transient && attempt < MAX_PARSE_ATTEMPTS) {
                    if (empty) {
                        conversation += ModelMessage(
                            "user",
                            "Your previous reply was empty. Reply with exactly one JSON action " +
                                "object now, or plain text only when the task is finished.",
                        )
                    }
                    continue
                }
                return DecisionOutcome(
                    Decision.Failed(HopaError(ErrorCodes.MODEL, message)),
                    usage = usage,
                )
            }
            usage = usage.plus(reply.usage)
            replyText = reply.text
            var attemptProposed: com.hopa.contracts.wire.Action? = null
            val parsed = parser.parse(reply.text) { action ->
                val screenText = observation?.let(screenRenderer::render).orEmpty()
                val fixed = AddEventToTyped.rewrite(
                    MapsLink.rewrite(action, context.goal),
                    context.goal,
                    screenText,
                    context.installedApps.map { it.packageName.lowercase() }.toSet(),
                )
                if (fixed != action) {
                    attemptProposed = action
                }
                fixed
            }
            if (parsed.error?.code == ErrorCodes.SCHEMA && attempt < MAX_PARSE_ATTEMPTS) {
                conversation += ModelMessage("assistant", reply.text)
                conversation += ModelMessage(
                    "user",
                    "That reply was not one valid JSON action (${parsed.error.message}). " +
                        "Reply with exactly one JSON object whose \"kind\" is ui.launch, ui.tap, " +
                        "ui.type, ui.scroll, ui.back, ui.home, ui.wait or ui.observe, or with " +
                        "plain text only when the task is finished.",
                )
                continue
            }
            val candidateAction = parsed.decision?.action
            val unknownRef = candidateAction
                ?.takeIf { it.kind in SCREEN_REF_KINDS }
                ?.ref
                ?.takeIf { ref -> ref.isNotBlank() }
                ?.takeIf { ref ->
                    observation != null &&
                        hasAnyRef(observation.tree) &&
                        NodeAnchor.find(observation.tree, ref) == null
                }
            if (unknownRef != null) {
                if (attempt < MAX_PARSE_ATTEMPTS) {
                    conversation += ModelMessage("assistant", reply.text)
                    conversation += ModelMessage(
                        "user",
                        "The ref \"$unknownRef\" is not in the current ELEMENTS. Use a ref that " +
                            "is listed in the latest ELEMENTS, or answer without an action.",
                    )
                    continue
                }
                return DecisionOutcome(
                    Decision.Failed(
                        HopaError(
                            ErrorCodes.SCHEMA,
                            "ref \"$unknownRef\" is not in the current screen",
                        ),
                    ),
                    usage,
                    raw = reply.text,
                    policy = name,
                )
            }
            proposed = attemptProposed
            outcome = parsed
            break
        }
        val replyRaw = replyText
        val parsedOutcome = outcome ?: return DecisionOutcome(
            Decision.Failed(HopaError(ErrorCodes.MODEL, "no model answer")),
            usage,
            raw = replyRaw,
            policy = name,
        )
        parsedOutcome.error?.let {
            return DecisionOutcome(Decision.Failed(it), usage, raw = replyRaw, policy = name)
        }
        parsedOutcome.text?.let {
            return DecisionOutcome(
                Decision.Say(ModelReplyText.clean(it)),
                usage,
                raw = replyRaw,
                policy = name,
            )
        }

        val decision = parsedOutcome.decision
            ?: return DecisionOutcome(
                Decision.Say("I did not understand the answer."),
                usage,
                raw = replyRaw,
                policy = name,
            )
        if (decision.done) {
            return DecisionOutcome(
                Decision.Say(ModelReplyText.clean(decision.say.ifBlank { "Done." })),
                usage,
                raw = replyRaw,
                policy = name,
            )
        }
        if (decision.needUser) {
            return DecisionOutcome(
                Decision.Ask(ModelReplyText.clean(decision.say), decision.options.orEmpty()),
                usage,
                policy = name,
            )
        }
        val action = decision.action
            ?: return DecisionOutcome(
                Decision.Say(ModelReplyText.clean(decision.say.ifBlank { "Done." })),
                usage,
                raw = replyRaw,
                policy = name,
            )
        // The trail's "why": the router's reason when this step opens the app it
        // picked, otherwise the model's own sentence next to the action.
        val target = route.target
        val routedPackage = target?.bundle?.ifBlank { target.target }.orEmpty()
        val selected = if (
            action.kind == "system.addEvent" &&
            action.app.isNullOrBlank() &&
            routedPackage.isNotBlank()
        ) {
            action.copy(app = routedPackage)
        } else {
            action
        }
        val routed = target?.takeIf {
            selected.kind == "ui.launch" &&
                route.reason.isNotBlank() &&
                routedPackage.isNotBlank() &&
                routedPackage.equals(selected.app, ignoreCase = true)
        }
        val why = (if (routed != null) route.reason else ModelReplyText.clean(decision.say)).ifBlank { null }
        return DecisionOutcome(
            Decision.Act(selected),
            usage,
            raw = replyRaw,
            policy = name,
            why = why,
            rewrittenFrom = proposed,
        )
    }

    /**
     * The screen the model sees. A local client passes a ceiling because a
     * 200-node desktop tree is more prompt than a small CPU model can read
     * inside one turn; the marker says the render was cut, so the model does
     * not believe it saw everything.
     */
    private fun screenFor(observation: Observation): String {
        val text = if (compact) compactScreenRenderer.render(observation) else screenRenderer.render(observation)
        if (screenLimit <= 0 || text.length <= screenLimit) {
            return text
        }
        val marker = "\n[SCREEN TRUNCATED: showing $screenLimit of ${text.length} characters]"
        return text.take(screenLimit) + marker
    }

    /** A short block for the foreground app's typed functions, when it has any. */
    private fun typedFunctions(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty() || text.startsWith("err")) {
            return ""
        }
        return "TYPED FUNCTIONS OF THE CURRENT APP (call these instead of tapping):\n" +
            text.take(3_000) +
            "\nAfter an app.function returns, answer in plain language; " +
            "never return its JSON as the next action."
    }

    private companion object {
        const val STEP_LIMIT =
            "You have reached the step limit. Summarize what happened and answer in plain text."
        const val MAX_PARSE_ATTEMPTS = 3
        const val COMPACT_APPS_LIMIT = 100
        const val COMPACT_ROUTED_APPS_LIMIT = 16
        const val COMPACT_NOTES = 3
        const val COMPACT_HISTORY_MESSAGES = 2
        const val COMPACT_HISTORY_CHARS = 240
        const val COMPACT_MEMORY_CHARS = 500
        const val COMPACT_PLAN_CHARS = 800
        const val COMPACT_SKILLS_CHARS = 300
        const val COMPACT_TYPED_CHARS = 1_200
        const val COMPACT_PROVIDERS_CHARS = 300
        fun hasAnyRef(node: ObservationNode): Boolean = node.ref.isNotBlank() || node.children.any(::hasAnyRef)

        /**
         * A word-level app match: the goal "open files" still names "My Files",
         * and "open my notes app" names "Zebra Notes". Whole-label substring
         * matching missed both and left the model without the right package.
         */
        fun appMatchesGoal(app: com.hopa.contracts.ports.InstalledApp, goalLower: String): Boolean {
            val label = app.label.trim().lowercase()
            val packageName = app.packageName.trim().lowercase()
            if (label.isNotEmpty() && goalLower.contains(label)) return true
            if (packageName.isNotEmpty() && goalLower.contains(packageName)) return true
            val goalWords = words(goalLower) - GOAL_STOP_WORDS
            if (goalWords.isEmpty()) return false
            val labelWords = words(label).filter { it.length >= 3 && it !in GOAL_STOP_WORDS }
            if (labelWords.any { it in goalWords }) return true
            val tailWords = words(packageName.substringAfterLast('.'))
            return tailWords.any { it.length >= 3 && it in goalWords }
        }

        fun words(value: String): Set<String> =
            value.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()

        val GOAL_STOP_WORDS = setOf(
            "open", "the", "and", "for", "with", "from", "this", "that", "screen",
            "phone", "app", "apps", "use", "into", "onto", "then", "show", "tell",
            "what", "you", "see", "please", "my",
        )

        val SCREEN_REF_KINDS = setOf(
            "ui.tap",
            "ui.doubleTap",
            "ui.longPress",
            "ui.type",
            "ui.scroll",
        )
    }
}
