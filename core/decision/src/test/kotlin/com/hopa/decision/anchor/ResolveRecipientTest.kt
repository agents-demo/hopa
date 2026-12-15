package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The one-suggestion fallback in `resolve_recipient` (ADR-0037): the
 * observation tree redacts addresses as `[email]`, so a single suggestion row
 * may stand in for the exact address - but only when the row's method text is
 * the redaction placeholder itself. An unredacted tree showing a DIFFERENT
 * address must be rejected, never tapped and recorded as the wanted one.
 */
class ResolveRecipientTest {
    private fun flatten(vararg nodes: ObservationNode) = ScreenMatcher.flatten(
        ObservationNode(ref = "root", type = "root", children = nodes.toList()),
    )

    private fun row(parent: Int, name: String, method: String) = listOf(
        ObservationNode(
            ref = "name-$parent",
            type = "TextView",
            id = "com.google.android.gm:id/peoplekit_listview_contact_name",
            text = name,
        ),
        ObservationNode(
            ref = "method-$parent",
            type = "TextView",
            id = "com.google.android.gm:id/peoplekit_listview_contact_method",
            text = method,
        ),
    )

    @Test
    fun `a single redacted suggestion row stands in for the typed address`() {
        val wanted = "alice@example.com"
        val nodes = flatten(*row(1, "Alice Example", "[email]").toTypedArray())

        val (hit, address, error) = ScreenMatcher.resolveRecipient(nodes, wanted)

        assertNull(error)
        assertEquals(wanted, address)
        assertEquals("method-1", hit?.node?.ref)
    }

    @Test
    fun `an unredacted mismatched address is rejected, not misdirected`() {
        val wanted = "alice@example.com"
        val nodes = flatten(*row(1, "Bob Wrong", "bob@wrong.com").toTypedArray())

        val (hit, address, error) = ScreenMatcher.resolveRecipient(nodes, wanted)

        assertNull(hit)
        assertNull(address)
        assertEquals("no suggestion is exactly 'alice@example.com'", error)
    }

    @Test
    fun `the add-recipient row never counts as a suggestion`() {
        val wanted = "alice@example.com"
        val nodes = flatten(*row(1, "Add recipient", "[email]").toTypedArray())

        val (hit, _, _) = ScreenMatcher.resolveRecipient(nodes, wanted)

        assertNull(hit)
    }
}
