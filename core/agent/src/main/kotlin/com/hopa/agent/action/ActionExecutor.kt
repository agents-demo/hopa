package com.hopa.agent.action

import com.hopa.agent.classify.ActionKindRules
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.RiskLevel
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.json.ObservationHasher
import com.hopa.contracts.ports.BrowserPort
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.SandboxPort
import com.hopa.contracts.ports.ScreenReaderPort
import com.hopa.contracts.ports.SystemPort
import com.hopa.contracts.turn.ExecutionResult
import com.hopa.contracts.turn.ProviderCallPort
import com.hopa.contracts.turn.ProviderCallRequest
import com.hopa.contracts.turn.ProviderWriteRefusedException
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Approver
import com.hopa.contracts.wire.Observation
import com.hopa.observation.tree.NodeAnchor
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.RunRecorder

class ActionExecutor(
    private val device: DevicePort,
    private val browser: BrowserPort?,
    private val system: SystemPort?,
    private val sandbox: SandboxPort?,
    /** Where a shown comparison goes; null when the host has no table. */
    private val comparisons: com.hopa.contracts.turn.ComparisonPort? = null,
    /**
     * The gate settings to use for this step. A supplier, because a setting can
     * change between steps while a run is in flight, and because one executor
     * serves the main turn and the parallel runs; each step reads one immutable
     * snapshot instead of sharing a mutable list.
     */
    private val policy: () -> ApprovalPolicy,
    private val approval: ApprovalGateway,
    private val recorder: RunRecorder,
    private val factory: RunRecordFactory,
    private val clock: Clock,
    private val scrollGeometry: ScrollGeometry = ScrollGeometry(),
    private val selector: PathSelector? = null,
    /** Called for each tier left behind, so the host can show the fallback. */
    private val onFallback: (String) -> Unit = {},
    /** The provider API channel; null when the host has no registry or keystore. */
    private val providerCalls: ProviderCallPort? = null,
    /** Local/multimodal screen reading; null when this host has no VLM. */
    private val screenReader: ScreenReaderPort? = null,
) {
    suspend fun execute(
        runId: String,
        step: Int,
        traceId: String,
        action: Action,
        before: Observation,
    ): ExecutionResult {
        val gate = policy()
        // The selector may replace a UI launch with a URI (intent) and may offer
        // further tiers. Everything below uses the chosen action, so the approval
        // and the record describe what actually runs.
        val attempts = selector?.plan(action)
            ?.takeIf { it.isNotEmpty() }
            ?.map { Attempt(it.action, it.tier.wire) }
            ?: listOf(Attempt(action, ""))
        val intended = attempts.first()
        // What the ref points at, kept so a recipe can find the same control
        // after the tree has been redrawn.
        val targetKey = intended.action.ref?.takeIf { it.isNotBlank() }
            ?.let { ref -> NodeAnchor.find(before.tree, ref)?.let(NodeAnchor::key) }
        val classification = gate.classify(intended.action, before)
        val needsApproval = gate.requiresApproval(intended.action, before)
        // One question for the whole action, asked before any tier runs. A
        // fallback retries a path, never the person's decision. The answer
        // carries its source device so the record can name who approved (P4).
        val decision = if (needsApproval) {
            approval.decide(gate.request(intended.action, before))
        } else {
            null
        }
        val approved = decision?.allow
        val approver = decision?.let { Approver(device = it.device, at = clock.nowMillis()) }
        val beforeHash = ObservationHasher.hashOf(before)

        if (needsApproval && approved != true) {
            val record = factory.draft(
                runId = runId,
                step = step,
                traceId = traceId,
                action = recordedAction(intended.action, before),
                classification = label(classification),
                tier = intended.tier,
                approved = false,
                approver = approver,
                observation = before,
                beforeHash = beforeHash,
                afterHash = beforeHash,
                verified = false,
                executed = false,
                targetKey = targetKey,
                error = ErrorCodes.REFUSED,
            ).let { recorder.append(it) }
            return ExecutionResult(record, before, "I did not run that.")
        }

        // The approval UI may cover the app being driven (HOPA's own sheet).
        // Return to the reviewed app and re-resolve the approved control in the
        // restored tree before acting; never tap a stale ref or coordinate on
        // whatever screen the approval left showing.
        var runnable = attempts
        if (needsApproval && approved == true && before.app.isNotBlank()) {
            val foreground = runCatching { device.foreground() }.getOrDefault("")
            if (foreground.isNotBlank() && !foreground.equals(before.app, ignoreCase = true)) {
                // Leaving the approval UI with Back usually returns to the exact
                // task screen beneath it; launching the package can reset to its
                // home activity, so try Back first and relaunch only as fallback.
                // Back is asynchronous and a closing approval sheet can swallow
                // the first press: wait for the reviewed app to come back before
                // giving up, pressing Back again only while the approval UI is
                // still in front.
                var restored: Observation? = null
                runCatching { device.pressBack() }
                for (attempt in 0 until RESTORE_ATTEMPTS) {
                    clock.sleep(RESTORE_SETTLE_MS)
                    val seen = runCatching { device.observe() }.getOrNull()
                    if (seen != null && seen.app.equals(before.app, ignoreCase = true)) {
                        restored = seen
                        break
                    }
                    if (attempt < RESTORE_ATTEMPTS - 1) {
                        val now = runCatching { device.foreground() }.getOrDefault(foreground)
                        if (now.isBlank() || now.equals(foreground, ignoreCase = true)) {
                            runCatching { device.pressBack() }
                        }
                    }
                }
                if (restored == null) {
                    restored = runCatching {
                        device.launch(before.app)
                        clock.sleep(RESTORE_SETTLE_MS)
                        device.observe()
                    }.getOrNull()
                }
                val remapped = if (restored != null && restored.app.equals(before.app, ignoreCase = true)) {
                    remapApprovedAttempts(attempts, before, restored, beforeHash)
                } else {
                    null
                }
                if (remapped == null) {
                    val record = factory.draft(
                        runId = runId,
                        step = step,
                        traceId = traceId,
                        action = recordedAction(intended.action, before),
                        classification = label(classification),
                        tier = intended.tier,
                        approved = true,
                        approver = approver,
                        observation = before,
                        beforeHash = beforeHash,
                        afterHash = beforeHash,
                        verified = false,
                        executed = false,
                        targetKey = targetKey,
                        error = ErrorCodes.DEVICE,
                    ).let { recorder.append(it) }
                    return ExecutionResult(
                        record,
                        before,
                        "I could not return to the app after the approval, so I did not act.",
                    )
                }
                runnable = remapped
            }
        }

        var index = 0
        while (index < runnable.size) {
            val attempt = runnable[index]
            val outcome = runCatching {
                val text = executeAction(attempt.action, before, runId, step)
                // A granted typed call leaves one audit line; nothing else in
                // the turn is recorded as a grant use.
                if (attempt.action.kind == "app.function") {
                    com.hopa.catalog.registry.Grants.audit(
                        app = attempt.action.app.orEmpty(),
                        scope = "act",
                        action = attempt.action.ref.orEmpty(),
                        runId = runId,
                        step = step,
                    )
                }
                val after = runCatching { device.observe() }.getOrDefault(before)
                val afterHash = ObservationHasher.hashOf(after)
                val changed = afterHash != beforeHash
                val verified = text.isNotEmpty() || attempt.action.kind in setOf(
                    // device.type already waited until the field carried the
                    // value; some apps do not expose that value back in the
                    // accessibility tree, so a same-hash observation must not
                    // mark a successful text entry as a no-op.
                    "ui.type", "ui.observe", "ui.readScreen", "ui.wait", "ui.back", "ui.home", "ui.stop",
                ) || changed
                val record = factory.draft(
                    runId = runId,
                    step = step,
                    traceId = traceId,
                    action = recordedAction(attempt.action, before),
                    classification = label(classification),
                    tier = attempt.tier,
                    approved = approved,
                    approver = approver,
                    observation = after,
                    beforeHash = beforeHash,
                    afterHash = afterHash,
                    verified = verified,
                    executed = true,
                    targetKey = targetKey,
                ).let { recorder.append(it) }
                ExecutionResult(record, after, text)
            }
            val success = outcome.getOrNull()
            if (success != null) {
                return success
            }

            val error = outcome.exceptionOrNull()!!
            // A write the person declined is a decision, not a device failure:
            // record it as refused and stop, never retry it as another tier.
            if (error is ProviderWriteRefusedException) {
                val record = factory.draft(
                    runId = runId,
                    step = step,
                    traceId = traceId,
                    action = recordedAction(attempt.action, before),
                    classification = if (error.payment) "payment" else "sensitive",
                    tier = attempt.tier,
                    approved = false,
                    approver = null,
                    observation = before,
                    beforeHash = beforeHash,
                    afterHash = beforeHash,
                    verified = false,
                    executed = false,
                    targetKey = targetKey,
                    error = ErrorCodes.REFUSED,
                ).let { recorder.append(it) }
                return ExecutionResult(record, before, "I did not run that.")
            }
            // A grant renewal the person declined is the same decision as any
            // other no: the step did not run, and the turn ends on E_REFUSED
            // instead of reporting a device failure and asking again.
            if (error is GrantRenewalRefused) {
                val record = factory.draft(
                    runId = runId,
                    step = step,
                    traceId = traceId,
                    action = recordedAction(attempt.action, before),
                    classification = label(classification),
                    tier = attempt.tier,
                    approved = false,
                    approver = null,
                    observation = before,
                    beforeHash = beforeHash,
                    afterHash = beforeHash,
                    verified = false,
                    executed = false,
                    targetKey = targetKey,
                    error = ErrorCodes.REFUSED,
                ).let { recorder.append(it) }
                return ExecutionResult(record, before, "I did not run that.")
            }
            val next = runnable.getOrNull(index + 1)
            if (error is UnsupportedOperationException && next != null) {
                // An unavailable tier is not a device failure. Leave it visibly
                // and try the next tier; never fall through silently.
                onFallback(
                    "tier ${attempt.tier} unavailable (${ErrorCodes.UNSUPPORTED}); " +
                        "falling back to ${next.tier}",
                )
                index++
                continue
            }

            // Either the last tier is unavailable, or the device actually broke.
            // A device error is never retried: only unavailable tiers fall through.
            val code = if (error is UnsupportedOperationException) {
                ErrorCodes.UNSUPPORTED
            } else {
                ErrorCodes.DEVICE
            }
            val record = factory.draft(
                runId = runId,
                step = step,
                traceId = traceId,
                action = recordedAction(attempt.action, before),
                classification = label(classification),
                tier = attempt.tier,
                approved = approved,
                approver = approver,
                observation = before,
                beforeHash = beforeHash,
                afterHash = beforeHash,
                verified = false,
                executed = false,
                targetKey = targetKey,
                error = code,
            ).let { recorder.append(it) }
            return ExecutionResult(record, before, "I could not do that: ${error.message ?: code}")
        }
        throw IllegalStateException("no path was attempted")
    }

    /** One candidate path: the action to run and the wire name of its tier. */
    private data class Attempt(val action: Action, val tier: String)

    /**
     * Re-point approved ref/coordinate actions at the restored screen. A ref
     * is only a position in one tree, so the node is matched again by its
     * anchor; a coordinate action is only allowed when the whole screen is the
     * one the person reviewed. Anything else returns null (do not act).
     */
    private fun remapApprovedAttempts(
        attempts: List<Attempt>,
        before: Observation,
        restored: Observation,
        beforeHash: String,
    ): List<Attempt>? {
        val sameScreen = ObservationHasher.hashOf(restored) == beforeHash
        return attempts.map { attempt ->
            val ref = attempt.action.ref
            if (ref.isNullOrBlank()) {
                if (!sameScreen) return null
                attempt
            } else {
                val anchor = NodeAnchor.find(before.tree, ref)?.let(NodeAnchor::key) ?: return null
                val newRef = NodeAnchor.refOf(restored.tree, anchor) ?: return null
                attempt.copy(action = attempt.action.copy(ref = newRef))
            }
        }
    }

    private suspend fun executeAction(
        action: Action,
        before: Observation,
        runId: String,
        step: Int,
    ): String {
        // The same table the parser uses: an incomplete step is a mistake, not a
        // gesture at a guess.
        action.kindOrNull()?.let { kind ->
            ActionKindRules.missing(kind, action)?.let { throw IllegalArgumentException(it) }
        }
        when (action.kind) {
            "ui.observe" -> return ""
            "ui.readScreen" -> {
                val reader = screenReader
                    ?: throw UnsupportedOperationException(
                        "screen reading needs a local or configured vision model",
                    )
                return reader.readScreen(
                    question = action.text.orEmpty(),
                    frames = action.frames ?: 1,
                    intervalMs = action.intervalMs ?: 1_500,
                    waitForChange = action.waitForChange == true,
                    seedImage = device.lastScreenshot(),
                )
            }
            "ui.tap" -> device.tap(action.ref, action.x, action.y)
            "ui.doubleTap" -> device.doubleTap(action.ref, action.x, action.y)
            "ui.longPress" -> device.longPress(action.ref, action.x, action.y)

            "ui.type" -> device.type(action.text.orEmpty(), action.ref)
            "ui.swipe" -> device.swipe(
                action.x ?: 500,
                action.y ?: 1500,
                action.toX ?: 500,
                action.toY ?: 500,
            )

            "ui.scroll" -> {
                // A model often sends direction together with a point (for
                // example the centre of the list it means), without toX/toY.
                // Those coordinates are an anchor, not a zero-length swipe.
                val explicitPath = action.x != null && action.y != null &&
                    action.toX != null && action.toY != null
                val points = if (explicitPath) {
                    intArrayOf(action.x!!, action.y!!, action.toX!!, action.toY!!)
                } else {
                    scrollGeometry.swipe(
                        before.screenSize,
                        action.direction.orEmpty(),
                        anchorX = action.x,
                        anchorY = action.y,
                    )
                }
                device.swipe(points[0], points[1], points[2], points[3])
            }

            "ui.back" -> device.pressBack()
            "ui.home" -> device.pressHome()
            "ui.launch" -> {
                device.launch(action.app.orEmpty())
                return ""
            }

            "app.function" -> {
                val app = action.app.orEmpty()
                val function = action.ref.orEmpty()
                require(app.isNotBlank()) { "app.function needs an app" }
                require(function.isNotBlank()) { "app.function needs a function" }
                // A revoked or expired grant fails closed on the next step; an
                // app that never had a grant keeps today's behaviour.
                if (com.hopa.catalog.registry.Grants.refused(app)) {
                    // A revoked or expired grant is asked for at the moment it
                    // is needed, not only in Settings; a yes renews the act
                    // scope, a no keeps the turn refused. An autonomous run has
                    // no person to ask, so it stays fail-closed.
                    if (policy().isAutonomous()) {
                        throw IllegalStateException(com.hopa.catalog.registry.Grants.reason(app))
                    }
                    val renewed = approval.approve(
                        com.hopa.contracts.approval.ApprovalRequest(
                            title = "Let HOPA act in $app?",
                            body = "The grant for this app was revoked or expired.",
                            amount = "",
                            merchant = "",
                            consequence = "HOPA may tap and type in this app until you " +
                                "revoke it in Connected apps.",
                            isPayment = false,
                            action = action,
                            rememberPackage = app,
                        ),
                    )
                    if (!renewed) {
                        throw GrantRenewalRefused(app)
                    }
                    com.hopa.catalog.registry.Grants.store?.grant(app, listOf("act"))
                }
                val parameters = action.text.orEmpty().ifBlank { "{}" }
                val parsed = runCatching {
                    kotlinx.serialization.json.Json.parseToJsonElement(parameters)
                }.getOrNull()
                require(parsed is kotlinx.serialization.json.JsonObject) {
                    "app.function parameters must be a JSON object"
                }
                return device.appFunction(app, function, parameters)
            }

            "ui.stop" -> device.stop(action.app.orEmpty())

            "ui.wait" -> clock.sleep(action.timeoutMs.toLong())
            "web.navigate" -> {
                val port = browser ?: throw UnsupportedOperationException("no browser")
                return port.navigate(action.url ?: action.text.orEmpty())
            }

            "web.read" -> {
                val port = browser ?: throw UnsupportedOperationException("no browser")
                return port.read()
            }

            "web.click" -> {
                val port = browser ?: throw UnsupportedOperationException("no browser")
                port.click(action.ref.orEmpty())
            }

            "web.type" -> {
                val port = browser ?: throw UnsupportedOperationException("no browser")
                port.type(action.text.orEmpty(), action.ref)
            }

            "system.openLink" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                port.openLink(action.url ?: action.text.orEmpty())
                return "opened, not confirmed"
            }

            "system.share" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                val text = action.text.orEmpty()
                val app = action.app.orEmpty()
                if (app.isNotBlank()) {
                    port.shareTo(app, text)
                } else {
                    port.share(text)
                }
            }

            "system.sendMessage" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                port.sendMessage(action.app.orEmpty(), action.text.orEmpty())
            }

            "system.call" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                port.call(action.text.orEmpty())
            }

            "system.setAlarm" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                val clockTime = parseClock(action.text.orEmpty())
                port.setAlarm(clockTime[0], clockTime[1], "")
            }

            "system.addEvent" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                val event = EventText.parse(action.text.orEmpty())
                    ?: throw IllegalArgumentException(
                        "system.addEvent needs title|time, e.g. Coffee|tomorrow 10:00",
                    )
                port.addEvent(
                    event.title,
                    event.startMillis,
                    event.endMillis,
                    event.description,
                    action.app.orEmpty(),
                )
                return "event editor opened, not saved"
            }

            "system.setTimer" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                val timer = TimerText.parse(action.text.orEmpty())
                    ?: throw IllegalArgumentException("system.setTimer needs a duration in text")
                port.setTimer(timer.seconds, timer.label)
                return "timer set: ${timer.seconds}s"
            }

            "system.uninstall" -> {
                val port = system ?: throw UnsupportedOperationException("no system port")
                port.uninstall(action.app ?: action.text.orEmpty())
            }

            "sandbox.run" -> {
                val port = sandbox ?: throw UnsupportedOperationException("no sandbox")
                return port.run(action.text.orEmpty())
            }

            "compare.show" -> {
                val rows = ComparisonPayload.parse(action.text.orEmpty())
                if (rows.isEmpty()) {
                    throw IllegalArgumentException(
                        "compare.show needs at least one valid row " +
                            "(source, title, price, currency, http url)",
                    )
                }
                comparisons?.show(rows)
                return "Compared ${rows.size} sources."
            }

            "api.call" -> {
                val port = providerCalls
                    ?: throw UnsupportedOperationException("no provider API channel")
                val provider = action.app.orEmpty()
                val operation = action.ref.orEmpty()
                require(provider.isNotBlank()) { "api.call needs the provider in app" }
                require(operation.isNotBlank()) { "api.call needs the operation in ref" }
                val parameters = action.text.orEmpty().ifBlank { "{}" }
                val parsed = runCatching {
                    kotlinx.serialization.json.Json.parseToJsonElement(parameters)
                }.getOrNull()
                require(parsed is kotlinx.serialization.json.JsonObject) {
                    "api.call parameters must be a JSON object"
                }
                val request = ProviderCallRequest(
                    provider = provider,
                    operation = operation,
                    parameters = parameters,
                    runId = runId,
                    step = step,
                )
                // Resolution happens before the network: an undeclared operation
                // is a refusal with a reason, not a 404 from the provider.
                val info = port.resolve(request)
                if (info.write) {
                    val allow = approval.approve(
                        com.hopa.contracts.approval.ApprovalRequest(
                            title = if (info.payment) {
                                "Confirm payment"
                            } else {
                                "Allow this change?"
                            },
                            body = if (info.payment) {
                                "Money may leave your account. HOPA cannot undo a payment."
                            } else {
                                "${info.provider} will run ${info.operation}."
                            },
                            amount = info.amount,
                            merchant = info.merchant,
                            consequence = info.description.ifBlank {
                                "This changes data at ${info.provider}."
                            },
                            isPayment = info.payment,
                            action = action,
                            rememberPackage = null,
                        ),
                    )
                    if (!allow) {
                        throw ProviderWriteRefusedException(
                            "the ${info.operation} write was not approved",
                            payment = info.payment,
                        )
                    }
                }
                val result = port.call(request, approved = info.write)
                // One audit line per call, naming the provider, the operation and
                // the scope; never the token or the response body.
                com.hopa.catalog.registry.Grants.audit(
                    app = info.app,
                    scope = result.scope,
                    action = info.operation,
                    runId = runId,
                    step = step,
                    provider = info.provider,
                    status = result.status,
                )
                return result.text
            }

            // A payment is still a device gesture: the tap or the card entry the
            // person approved. Without this, an approved payment could never run.
            "payment.pay", "payment.confirm", "payment.checkout", "payment.authorize" ->
                device.tap(action.ref, action.x, action.y)

            "payment.enterCard" -> device.type(action.text.orEmpty(), action.ref)

            else -> throw UnsupportedOperationException("unsupported kind: ${action.kind}")
        }
        return ""
    }

    /** "07:30" or "7:30" to hour and minute; noon when the text makes no sense. */
    private fun parseClock(text: String): IntArray {
        val match = Regex("(\\d{1,2}):(\\d{2})").find(text) ?: return intArrayOf(12, 0)
        return intArrayOf(
            match.groupValues[1].toInt().coerceIn(0, 23),
            match.groupValues[2].toInt().coerceIn(0, 59),
        )
    }

    /**
     * Keep a typed password or code out of the persisted run record. The
     * credential policy still executes the real text through the device port,
     * but the audit trail only needs to know that a secret field was filled.
     */
    private fun recordedAction(action: Action, before: Observation): Action {
        if (action.kind != "ui.type") return action
        val ref = action.ref ?: return action
        val node = NodeAnchor.find(before.tree, ref) ?: return action
        val target = listOf(node.type, node.id, node.description, node.text).joinToString(" ")
        if (!SECRET_FIELD.containsMatchIn(target)) return action
        return action.copy(text = REDACTED_SECRET)
    }

    private companion object {
        /** How long to let Back settle before looking for the reviewed app again. */
        const val RESTORE_SETTLE_MS = 300L

        /** Back/observe rounds after an approval before falling back to a launch. */
        const val RESTORE_ATTEMPTS = 4

        const val REDACTED_SECRET = "[redacted]"

        val SECRET_FIELD = Regex(
            "(?i)password|passwd|passcode|one[- ]?time|\\botp\\b|verification code|\\bpin\\b|cvv|cvc",
        )
    }

    private fun label(level: RiskLevel): String = when (level) {
        RiskLevel.READ -> "read"
        RiskLevel.SENSITIVE -> "sensitive"
        RiskLevel.PAYMENT -> "payment"
    }
}

/**
 * The person declined to renew an app's grant when the step needed it.
 *
 * Kept separate from a device failure on purpose: a no is a decision, and the
 * executor records it as `E_REFUSED` so the turn ends instead of asking again.
 */
private class GrantRenewalRefused(app: String) : Exception("$app: the grant was not renewed")
