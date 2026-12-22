package com.hopa.agent.decision.credentials

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.privacy.SensitiveScreens
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CredentialLoginDecisionPolicyTest {
    private fun formObservation(): Observation = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        text = SensitiveScreens.blockedText(),
        tree = ObservationNode(
            type = "root",
            children = listOf(
                ObservationNode(
                    ref = "e1",
                    type = "EditText",
                    description = "login:field:0:email",
                    bounds = listOf(100, 600, 900, 700),
                    visible = true,
                ),
                ObservationNode(
                    ref = "e2",
                    type = "EditText",
                    description = "login:field:1:password",
                    bounds = listOf(100, 800, 900, 900),
                    visible = true,
                ),
                ObservationNode(
                    ref = "e3",
                    type = "Button",
                    description = "login:submit",
                    clickable = true,
                    bounds = listOf(100, 1000, 900, 1100),
                    visible = true,
                ),
            ),
        ),
    )

    @Test
    fun fills_email_then_password_then_submits_when_the_goal_gives_them() = runBlocking {
        val policy = CredentialLoginDecisionPolicy()
        val context = TurnContext(
            goal = "Log in to the app with the email lina@example.com and the password note2026",
        )
        val input = DecisionInput(context = context, observation = formObservation(), step = 0)
        val emailTap = policy.decide(input).decision as Decision.Act
        assertEquals("ui.tap", emailTap.action.kind)
        val email = policy.decide(input).decision as Decision.Act
        assertEquals("ui.type", email.action.kind)
        assertEquals("e1", email.action.ref)
        assertEquals("lina@example.com", email.action.text)
        val passwordTap = policy.decide(input).decision as Decision.Act
        assertEquals("ui.tap", passwordTap.action.kind)
        val password = policy.decide(input).decision as Decision.Act
        assertEquals("ui.type", password.action.kind)
        assertEquals("e2", password.action.ref)
        assertEquals("note2026", password.action.text)
        val submit = policy.decide(input).decision as Decision.Act
        assertEquals("ui.tap", submit.action.kind)
        assertEquals("e3", submit.action.ref)
    }

    @Test
    fun asks_for_credentials_and_stops_when_the_goal_has_none() = runBlocking {
        val policy = CredentialLoginDecisionPolicy()
        val input = DecisionInput(
            context = TurnContext(goal = "Update the profile"),
            observation = formObservation(),
            step = 0,
        )
        val decision = policy.decide(input).decision
        assertEquals(
            "I need the sign-in email and password to fill this form. " +
                "I did not read or change the screen.",
            (decision as Decision.Say).answer,
        )
        assertEquals("E_BLOCKED", decision.error?.code)
    }
}
