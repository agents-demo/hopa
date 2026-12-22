package com.hopa.embed

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.hopa.agent.plan.AnchorPlanSource
import com.hopa.agent.turn.TurnRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidEngineRuntimeTest {
    private fun field(runner: TurnRunner, name: String): Any? {
        val field = TurnRunner::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(runner)
    }

    @Test
    fun `the embedded runtime wires anchors scenarios and the anchor planner`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val runtime = AndroidEngineRuntime(app, EngineConfig())

        val runner = runtime.container.runner()

        val anchors = field(runner, "anchors") as List<*>
        val scenarios = field(runner, "scenarios") as List<*>
        val planner = field(runner, "planner")

        assertFalse("anchors should load from :decision resources", anchors.isEmpty())
        assertFalse("scenario templates should load from :decision resources", scenarios.isEmpty())
        assertNotNull("the anchor planner should be wired", planner)
        assertTrue("planner should be AnchorPlanSource", planner is AnchorPlanSource)
    }
}
