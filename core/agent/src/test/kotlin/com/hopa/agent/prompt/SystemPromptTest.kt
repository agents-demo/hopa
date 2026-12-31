package com.hopa.agent.prompt

import com.hopa.catalog.testing.TestCatalog
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SystemPromptTest {
    @Test
    fun the_prompt_carries_every_shared_rule() {
        val prompt = SystemPromptBuilder().build()
        for (rule in TestCatalog.value.promptRules) {
            for (phrase in rule.phrases) {
                assertTrue(prompt.contains(phrase), "${rule.id} is missing: $phrase")
            }
        }
    }

    @Test
    fun toggles_and_modal_fields_are_described() {
        val prompt = SystemPromptBuilder().build()
        assertTrue(prompt.contains("Tap each requested toggle ONCE"))
        assertTrue(prompt.contains("do not close the dialog before submitting"))
        assertTrue(prompt.contains("ui.type replaces the whole value of a text field"))
    }

    @Test
    fun the_web_rule_follows_the_capability() {
        val withWeb = SystemPromptBuilder().build(webAvailable = true)
        val withoutWeb = SystemPromptBuilder().build(webAvailable = false)
        assertTrue(withWeb.contains("web.navigate, web.read, web.click and web.type exist"))
        assertTrue(withoutWeb.contains("There is no web capability"))
    }

    @Test
    fun a_visible_browser_keeps_the_web_tools_out_but_points_at_the_screen() {
        val prompt = SystemPromptBuilder().build(webAvailable = false, visibleWeb = true)

        assertTrue(prompt.contains("hidden browser"))
        assertTrue(prompt.contains("address bar"))
        assertTrue(!prompt.contains("There is no web capability"))
    }

    @Test
    fun ui_read_screen_is_offered_as_a_vlm_perception_tool() {
        val prompt = SystemPromptBuilder().build(vision = true)
        assertTrue(prompt.contains("ui.readScreen"))
        assertTrue(prompt.contains("frames"))
        assertTrue(prompt.contains("intervalMs"))
    }

    @Test
    fun a_missing_surface_forbids_screen_actions() {
        val prompt = SystemPromptBuilder().build(surfaceAvailable = false)
        assertTrue(prompt.contains("No screen is available"))
    }

    @Test
    fun a_successful_link_is_not_reopened() {
        val prompt = SystemPromptBuilder().build()
        assertTrue(prompt.contains("A successful system.openLink already brings its app"))
    }

    @Test
    fun a_failed_app_step_stops_the_task() {
        val prompt = SystemPromptBuilder().build()
        assertTrue(prompt.contains("if a step in one app fails, stop at that app"))
    }

    @Test
    fun an_approved_plan_is_carried() {
        val prompt = SystemPromptBuilder().build(
            plan = "APP PLAN (approved):\n1) Open Calculator  <- current",
        )
        assertTrue(prompt.contains("APP PLAN (approved):"))
        assertTrue(prompt.contains("Open Calculator"))
    }
}
