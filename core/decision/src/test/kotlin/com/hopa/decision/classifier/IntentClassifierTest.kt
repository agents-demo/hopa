package com.hopa.decision.classifier

import com.hopa.contracts.ports.InstalledApp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IntentClassifierTest {
    private val phrases = CommandPhrases.default
    private val verb = phrases.launchVerbs.first()
    private val apps = listOf(
        InstalledApp("com.android.settings", "Settings"),
        InstalledApp("com.google.android.youtube", "YouTube"),
        InstalledApp("com.example.bank", "Bank"),
    )
    private val classifier = IntentClassifier()

    @Test
    fun `every launch verb in the book opens the named app`() {
        for (word in phrases.launchVerbs) {
            val text = "$word settings"
            val match = classifier.classify(text, apps)
            assertNotNull(match, text)
            assertEquals("ui.launch", match!!.intent.action.kind, text)
            assertEquals("com.android.settings", match.intent.action.app, text)
        }
    }

    @Test
    fun `politeness and punctuation do not stop a command`() {
        val polite = phrases.polite.first()
        val texts = listOf(
            "$verb settings, $polite",
            "$polite, $verb settings",
            "$verb settings!",
        )
        for (text in texts) {
            val match = classifier.classify(text, apps)
            assertNotNull(match, text)
            assertEquals("com.android.settings", match!!.intent.action.app, text)
        }
    }

    @Test
    fun `every navigation phrase in the book maps to its kind`() {
        for (phrase in phrases.back) {
            assertEquals("ui.back", classifier.classify(phrase, apps)?.intent?.action?.kind, phrase)
        }
        for (phrase in phrases.home) {
            assertEquals("ui.home", classifier.classify(phrase, apps)?.intent?.action?.kind, phrase)
        }
        for (phrase in phrases.scrollDown) {
            val action = classifier.classify(phrase, apps)?.intent?.action
            assertEquals("ui.scroll", action?.kind, phrase)
            assertEquals("down", action?.direction, phrase)
        }
        for (phrase in phrases.scrollUp) {
            val action = classifier.classify(phrase, apps)?.intent?.action
            assertEquals("ui.scroll", action?.kind, phrase)
            assertEquals("up", action?.direction, phrase)
        }
        for (phrase in phrases.wait) {
            assertEquals("ui.wait", classifier.classify(phrase, apps)?.intent?.action?.kind, phrase)
        }
    }

    @Test
    fun `the answer names the app label`() {
        assertEquals(
            "Opened Settings.",
            classifier.classify("$verb settings", apps)!!.intent.answer,
        )
    }

    @Test
    fun `a package name is accepted`() {
        val match = classifier.classify("$verb com.android.settings", apps)
        assertNotNull(match)
        assertEquals("com.android.settings", match!!.intent.action.app)
    }

    @Test
    fun `an unknown app falls back to the model`() {
        assertNull(classifier.classify("$verb pod bay doors", apps))
        assertNull(classifier.classify("$verb settings wifi", apps))
        assertNull(classifier.classify(verb, apps))
    }

    @Test
    fun `a goal that is not a command falls back to the model`() {
        assertNull(classifier.classify("buy bread", apps))
        assertNull(classifier.classify("what is on the screen", apps))
        assertNull(classifier.classify("", apps))
    }

    @Test
    fun `an ambiguous app name falls back to the model`() {
        val twoBanks = listOf(
            InstalledApp("com.a.bank", "Bank A"),
            InstalledApp("com.b.bank", "Bank B"),
        )
        assertNull(classifier.classify("$verb bank", twoBanks))
    }

    @Test
    fun `a polite prefix without spaces still matches`() {
        val text = phrases.politePrefixes.first() + verb + "settings"
        val match = classifier.classify(text, apps)
        assertNotNull(match, text)
        assertEquals("com.android.settings", match!!.intent.action.app, text)
    }

    @Test
    fun `an app word after the name is ignored`() {
        val text = verb + "settings" + phrases.appSuffixes.first()
        val match = classifier.classify(text, apps)
        assertNotNull(match, text)
        assertEquals("com.android.settings", match!!.intent.action.app, text)
    }

    @Test
    fun `the shipped book carries the non-English phrases`() {
        val words = phrases.launchVerbs + phrases.back + phrases.home +
            phrases.scrollDown + phrases.scrollUp + phrases.wait + phrases.polite
        assertTrue(words.any { word -> word.any { it.code > 127 } })
    }
}
