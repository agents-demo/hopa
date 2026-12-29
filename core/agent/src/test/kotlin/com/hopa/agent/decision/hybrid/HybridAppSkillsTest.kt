package com.hopa.agent.decision.hybrid

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HybridAppSkillsTest {

    @Test
    fun all_twenty_skills_are_present_and_within_card_limit() {
        assertEquals(20, HybridAppSkills.ALL.size)
        for (skill in HybridAppSkills.ALL) {
            assertTrue(skill.packages.isNotEmpty(), "skill ${skill.name} missing packages")
            assertTrue(skill.cardText.isNotBlank(), "skill ${skill.name} missing cardText")
            assertTrue(
                skill.cardText.length <= HybridAppSkills.MAX_CARD_CHARS,
                "skill ${skill.name} exceeds MAX_CARD_CHARS (${skill.cardText.length})",
            )
            assertTrue(HybridAppSkills.formatCard(skill).startsWith("App guide (${skill.name}): "))
        }
    }

    @Test
    fun resolve_prefers_foreground_pkg_and_ignores_launcher_and_clipboard_chrome() {
        assertEquals(
            "pro_expense",
            HybridAppSkills.resolve(goal = "Do something", foregroundPkg = "com.arduia.expense/.MainActivity")?.name,
        )
        assertEquals(
            "markor",
            HybridAppSkills.resolve(goal = "Create a note in Markor", foregroundPkg = "com.google.android.apps.nexuslauncher")?.name,
        )
        assertEquals(
            "settings_system",
            HybridAppSkills.resolve(goal = "Copy the clipboard value", foregroundPkg = "com.android.chrome")?.name,
        )
        assertEquals("vlc", HybridAppSkills.resolve(goal = "Create a playlist in VLC")?.name)
        assertEquals("clock", HybridAppSkills.resolve(goal = "Pause the stopwatch")?.name)
        assertNull(HybridAppSkills.resolve(goal = "Unspecified task with no app", foregroundPkg = ""))
        assertNotNull(HybridAppSkills.resolve(goal = "How many to-dos in Joplin?"))
    }
}
