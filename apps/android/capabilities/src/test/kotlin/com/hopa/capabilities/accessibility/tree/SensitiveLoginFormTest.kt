package com.hopa.capabilities.accessibility.tree

import com.hopa.contracts.privacy.SensitiveScreens
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SensitiveLoginFormTest {
    private fun observation(): Observation = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = "com.example.notes",
        text = "Email\nPassword\nForgot password?\nSign in",
        tree = ObservationNode(
            type = "root",
            children = listOf(
                ObservationNode(ref = "e1", type = "EditText", description = "Email or username"),
                ObservationNode(ref = "e2", type = "EditText", description = "Password"),
                ObservationNode(ref = "e3", type = "Button", text = "Sign in", clickable = true),
            ),
        ),
    )

    @Test
    fun keeps_only_roles_and_refs_for_a_blocked_login_form() {
        val result = SensitiveLoginForm.of(observation())
        assertNotNull(result)
        val safe = result!!.observation
        assertEquals(SensitiveScreens.blockedText(), safe.text)
        assertTrue(safe.text.contains(SensitiveScreens.blockedText()))
        assertFalse(safe.text.contains("Password"))
        val descriptions = safe.tree.children.map { it.description }
        assertEquals(listOf("login:field:0:email", "login:field:1:password", "login:submit"), descriptions)
        assertEquals(setOf("e1", "e2", "e3"), result.refs)
    }

    @Test
    fun a_plain_blocked_screen_without_fields_has_no_form() {
        val blocked = observation().copy(
            text = "Enter your password",
            tree = ObservationNode(type = "root", children = listOf(ObservationNode(text = "Password"))),
        )
        assertEquals(null, SensitiveLoginForm.of(blocked))
    }

    @Test
    fun an_otp_or_card_screen_stays_blocked() {
        val otp = observation().copy(
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "e1", type = "EditText", description = "Verification code"),
                    ObservationNode(ref = "e2", type = "Button", text = "Continue", clickable = true),
                ),
            ),
        )
        assertEquals(null, SensitiveLoginForm.of(otp))
    }

    @Test
    fun a_password_change_screen_stays_blocked() {
        val change = observation().copy(
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "e1", type = "EditText", description = "Current password"),
                    ObservationNode(ref = "e2", type = "EditText", description = "New password"),
                    ObservationNode(ref = "e3", type = "Button", text = "Continue", clickable = true),
                ),
            ),
        )
        assertEquals(null, SensitiveLoginForm.of(change))
    }

    @Test
    fun a_login_form_without_a_submit_control_stays_blocked() {
        val noSubmit = observation().copy(
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "e1", type = "EditText", description = "Email"),
                    ObservationNode(ref = "e2", type = "EditText", description = "Password"),
                ),
            ),
        )
        assertEquals(null, SensitiveLoginForm.of(noSubmit))
    }
}
