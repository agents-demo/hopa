package com.hopa.agent.decision.credentials

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.privacy.SensitiveScreens
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * Fills a sign-in form only when the request itself gives an email/phone and
 * password. The screen is the redacted form from SensitiveLoginForm: field
 * roles and refs, never the screen text, so the password is not sent to the
 * model. Banking/password-manager packages never expose that form. Every tap
 * and typed value still goes through ActionExecutor and its gate.
 */
class CredentialLoginDecisionPolicy : DecisionPolicy {
    override val name: String = "credentials"

    private data class Credentials(
        val email: String?,
        val password: String?,
        val phone: String?,
        val name: String?,
    )

    private data class Field(
        val key: String,
        val role: String,
        val ref: String,
        val bounds: List<Int>?,
        val visible: Boolean,
    )

    private data class Form(
        val fields: List<Field>,
        val submit: Field?,
        val signature: String,
    )

    private var credentials: Credentials? = null
    private val filled = mutableSetOf<String>()
    private val tapped = mutableSetOf<String>()
    private var lastSignature = ""
    private var submitted = false
    private var submitWaits = 0
    private var attempts = 0
    private var scrolls = 0
    private var lastScrollKey = ""

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val observation = input.observation ?: return noPath()
        if (observation.text != SensitiveScreens.blockedText()) return noPath()
        val form = findForm(observation) ?: return noPath()
        val goal = listOf(input.context.taskGoal, input.context.goal)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
        val creds = credentials ?: parseCredentials(goal)?.also { credentials = it }
            ?: return DecisionOutcome(
                Decision.Say(
                    "I need the sign-in email and password to fill this form. " +
                        "I did not read or change the screen.",
                    error = com.hopa.contracts.error.HopaError(
                        com.hopa.contracts.error.ErrorCodes.BLOCKED,
                        "sign-in credentials needed",
                    ),
                ),
                policy = name,
            )
        val width = observation.screenSize.width
        val height = observation.screenSize.height

        if (form.signature != lastSignature) {
            lastSignature = form.signature
            filled.clear()
            tapped.clear()
            submitted = false
            submitWaits = 0
            attempts = 0
            scrolls = 0
            lastScrollKey = ""
        }
        if (submitted) {
            if (submitWaits < 2) {
                submitWaits += 1
                return act(Action(kind = "ui.wait", timeoutMs = 700))
            }
            if (attempts >= 1) return noPath()
            filled.clear()
            tapped.clear()
            submitted = false
            submitWaits = 0
            attempts += 1
        }

        val values = assignValues(form.fields, creds)
        val next = form.fields.firstOrNull { it.key !in filled && values[it.key] != null }
        if (next != null) {
            val value = values.getValue(next.key)
            if (!isOnScreen(next, width, height)) {
                scrollIfUseful(form.signature, next.key, next.bounds, height)?.let { return it }
            }
            if (next.key !in tapped) {
                tapped += next.key
                val bounds = next.bounds
                val action = if (bounds != null && bounds.size == 4) {
                    Action(
                        kind = "ui.tap",
                        x = (bounds[0] + bounds[2]) / 2,
                        y = (bounds[1] + bounds[3]) / 2,
                        timeoutMs = 3000,
                    )
                } else {
                    Action(kind = "ui.tap", ref = next.ref, timeoutMs = 3000)
                }
                return act(action)
            }
            filled += next.key
            return act(Action(kind = "ui.type", ref = next.ref, text = value, timeoutMs = 3000))
        }
        val submit = form.submit ?: return noPath()
        if (!isOnScreen(submit, width, height)) {
            scrollIfUseful(form.signature, submit.key, submit.bounds, height)?.let { return it }
        }
        submitted = true
        submitWaits = 0
        return act(Action(kind = "ui.tap", ref = submit.ref, timeoutMs = 3000))
    }

    private fun scrollIfUseful(
        signature: String,
        key: String,
        bounds: List<Int>?,
        screenHeight: Int,
    ): DecisionOutcome? {
        if (scrolls >= 5) return null
        val marker = "$signature|$key|${bounds?.joinToString(",").orEmpty()}"
        if (marker == lastScrollKey) return null
        lastScrollKey = marker
        scrolls += 1
        val top = bounds?.getOrNull(1) ?: 0
        val direction = if (top > 0) "down" else "up"
        return act(Action(kind = "ui.scroll", direction = direction, timeoutMs = 3000))
    }

    private fun isOnScreen(field: Field, width: Int, height: Int): Boolean {
        if (!field.visible) return false
        val bounds = field.bounds ?: return true
        if (bounds.size != 4) return true
        val top = bounds[1]
        val bottom = bounds[3]
        return bottom > 0 && top < height && bounds[2] > 0 && bounds[0] < width
    }

    private fun assignValues(fields: List<Field>, creds: Credentials): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val used = mutableSetOf<String>()
        for (field in fields) {
            val value = when (field.role) {
                "email" -> creds.email ?: creds.phone
                "password" -> creds.password
                "phone" -> creds.phone ?: creds.email
                "name" -> creds.name
                else -> null
            } ?: continue
            out[field.key] = value
            used += field.role
        }
        val remaining = buildList {
            creds.email?.let { if ("email" !in used) add(it) }
            creds.phone?.let { if ("phone" !in used) add(it) }
            creds.name?.let { if ("name" !in used) add(it) }
            creds.password?.let { if ("password" !in used) add(it) }
        }.toMutableList()
        for (field in fields) {
            if (field.key in out || field.role != "generic") continue
            val next = remaining.firstOrNull() ?: break
            out[field.key] = next
            remaining.removeAt(0)
        }
        return out
    }

    private fun parseCredentials(goal: String): Credentials? {
        val email = EMAIL.find(goal)?.value
        val password = PASSWORD.find(goal)?.groupValues?.getOrNull(1)
        val phone = PHONE.find(goal)?.groupValues?.getOrNull(1)
        val name = NAME.find(goal)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        if (password.isNullOrBlank()) return null
        if (email.isNullOrBlank() && phone.isNullOrBlank()) return null
        return Credentials(email, password, phone, name)
    }

    private fun findForm(observation: Observation): Form? {
        val fields = mutableListOf<Field>()
        var submit: Field? = null
        fun walk(node: ObservationNode) {
            val role = node.description
            if (role.startsWith("login:field:")) {
                val parts = role.split(':')
                if (parts.size >= 4) {
                    fields += Field(
                        key = "${parts[2]}:${parts.drop(3).joinToString(":")}",
                        role = parts.drop(3).joinToString(":"),
                        ref = node.ref,
                        bounds = node.bounds,
                        visible = node.visible,
                    )
                }
            } else if (role == "login:submit" && node.clickable) {
                val candidate = Field("submit", "submit", node.ref, node.bounds, node.visible)
                val current = submit
                if (current == null ||
                    (candidate.bounds?.getOrNull(3) ?: Int.MIN_VALUE) >=
                    (current.bounds?.getOrNull(3) ?: Int.MIN_VALUE)
                ) {
                    submit = candidate
                }
            }
            node.children.forEach(::walk)
        }
        walk(observation.tree)
        val chosenSubmit = submit
        if (fields.isEmpty() && chosenSubmit == null) return null
        val signature = fields.joinToString(",") { it.key } + "|" + !chosenSubmit?.ref.isNullOrBlank()
        return Form(fields, chosenSubmit, signature)
    }

    private fun act(action: Action): DecisionOutcome =
        DecisionOutcome(Decision.Act(action), policy = name)

    private fun noPath(): DecisionOutcome = DecisionOutcome(Decision.NoPath, policy = name)

    private companion object {
        val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
        val PASSWORD = Regex(
            """(?i)\bpassword\b\s*(?:is\s+|[:=]\s*)?["']?([^\s,.;"'()]+)""",
        )
        val PHONE = Regex(
            """(?i)\b(?:phone(?:\s+number)?|mobile|tel)\b\s*(?:is\s+|[:=]\s*)?["']?(\+?\d{6,15})""",
        )
        val NAME = Regex(
            """(?i)\bname\b\s*(?:is\s+|[:=]\s*)?["']?([A-Za-z][A-Za-z.'-]*(?:\s+[A-Z][A-Za-z.'-]*)?)""",
        )
    }
}
