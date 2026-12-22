package com.hopa.capabilities.accessibility.tree

import com.hopa.contracts.privacy.SensitiveScreens
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * A blocked password screen may still be a sign-in form the person explicitly
 * gave credentials for. Keep only the form controls with role tokens (no
 * labels, values or other screen text), so the local credential policy can
 * fill them without sending the password to a model or storing the screen.
 * Banking and password-manager packages stay fully blocked.
 */
internal object SensitiveLoginForm {
    data class Result(val observation: Observation, val refs: Set<String>)

    private val EDITABLE = Regex("EditText|AutoCompleteTextView|TextField", RegexOption.IGNORE_CASE)
    private val SUBMIT = Regex(
        """^\s*(?:log\s*in|login|sign\s*in|signin|continue|next|登录|登陆)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val NON_LOGIN = Regex(
        "(?i)\\b(?:verification\\s+code|one[- ]?time|otp|passcode|card\\s+number|cvv|cvc|" +
            "new\\s+password|confirm\\s+password|reset\\s+password|change\\s+password|" +
            "current\\s+password|enter\\s+pin)\\b",
    )

    private fun hasAny(text: String, vararg needles: String): Boolean =
        needles.any { text.contains(it, ignoreCase = true) }

    fun of(observation: Observation): Result? {
        val nodes = mutableListOf<ObservationNode>()
        fun walk(node: ObservationNode) {
            nodes += node
            node.children.forEach(::walk)
        }
        walk(observation.tree)

        val fields = mutableListOf<Pair<ObservationNode, String>>()
        for (node in nodes) {
            if (!EDITABLE.containsMatchIn(node.type)) continue
            val raw = listOf(node.id, node.description, node.text).joinToString(" ").lowercase()
            val role = when {
                hasAny(raw, "password", "passwd", "pwd", "密码") -> "password"
                hasAny(raw, "email", "e-mail", "邮箱", "username", "user name", "account", "账号", "帐号") ->
                    "email"
                hasAny(raw, "phone", "mobile", "手机", "电话", "tel") -> "phone"
                hasAny(raw, "name", "姓名", "名字") -> "name"
                else -> "generic"
            }
            fields += node to role
        }
        if (fields.isEmpty()) return null
        val roles = fields.map { it.second }.toMutableList()
        if ("password" !in roles && roles.size >= 2 && roles.last() == "generic") {
            roles[roles.lastIndex] = "password"
        }
        if (roles.none { it in setOf("email", "phone", "name") } && roles.first() == "generic") {
            roles[0] = "email"
        }
        // Only a real sign-in form with a password field and an explicit submit
        // control may expose its redacted roles. OTP, card, PIN and
        // password-change/reset screens stay fully blocked.
        if ("password" !in roles) return null
        val rawText = nodes
            .flatMap { listOf(it.id, it.description, it.text) }
            .joinToString(" ")
            .lowercase()
        if (NON_LOGIN.containsMatchIn(rawText)) return null
        val submitNode = nodes
            .filterNot { EDITABLE.containsMatchIn(it.type) }
            .filter { it.clickable && isSubmit(it) }
            .maxByOrNull { it.bounds?.getOrNull(3) ?: Int.MIN_VALUE }
            ?: return null

        val controls = mutableListOf<ObservationNode>()
        val refs = mutableSetOf<String>()
        fields.forEachIndexed { index, (node, _) ->
            val safe = sanitize(node, "login:field:$index:${roles[index]}")
            controls += safe
            refs += safe.ref
        }
        val safeSubmit = sanitize(submitNode, "login:submit").copy(clickable = true)
        controls += safeSubmit
        refs += safeSubmit.ref

        val safeObservation = observation.copy(
            focus = "",
            text = SensitiveScreens.blockedText(),
            tree = ObservationNode(type = "root", children = controls),
            screenshotRef = "",
            hash = "",
        )
        return Result(safeObservation, refs)
    }

    private fun isSubmit(node: ObservationNode): Boolean {
        val labels = listOf(node.text, node.description, node.id.replace('_', ' '))
        return labels.any { SUBMIT.matches(it) }
    }

    private fun sanitize(node: ObservationNode, role: String): ObservationNode = ObservationNode(
        ref = node.ref,
        type = node.type,
        text = "",
        description = role,
        id = "",
        bounds = node.bounds,
        clickable = node.clickable,
        enabled = node.enabled,
        checked = false,
        scrollable = false,
        visible = node.visible,
        focused = node.focused,
        children = emptyList(),
    )
}
