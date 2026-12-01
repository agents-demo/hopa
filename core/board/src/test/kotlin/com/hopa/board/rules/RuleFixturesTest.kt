@file:Suppress("ktlint:standard:max-line-length")

package com.hopa.board.rules

import com.hopa.board.board.BoardJson
import com.hopa.board.board.FixtureLogs
import com.hopa.board.model.BoardState
import com.hopa.board.model.LogEntry
import com.hopa.board.namespace.EntryReducer
import com.hopa.board.namespace.EntryStep
import com.hopa.board.namespace.Namespaces
import com.hopa.board.time.BoardClock
import com.hopa.board.time.TimeFixtures
import com.hopa.contracts.json.CanonicalJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `ns-rules.json`: Homemind's applyRuleRequest and nextOccurrence against this port. */
class RuleFixturesTest {
    private val file = TimeFixtures.file("ns-rules.json")
    private val namespaces = Namespaces(listOf(RulesNamespace()))

    private fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.content

    @Test
    fun `every step matches Homemind`() {
        for (case in file.getValue("cases").jsonArray.map { it.jsonObject }) {
            val log = BoardJson.json.decodeFromJsonElement(ListSerializer(LogEntry.serializer()), case.getValue("log"))
            val results = case.getValue("results").jsonArray.map { it.jsonObject }
            val after = case.getValue("after").jsonArray
            var state: BoardState = FixtureLogs.seed
            log.forEachIndexed { i, entry ->
                val got = when (val s = EntryReducer.apply(state, entry, namespaces)) {
                    is EntryStep.Applied -> "applied".also { state = s.state }
                    is EntryStep.Rejected -> "rejected ${s.code.name.lowercase()}"
                    else -> "other $s"
                }
                val want = results[i].text("outcome") + (results[i]["code"]?.let { " ${it.jsonPrimitive.content}" } ?: "")
                assertEquals(want, got, "seq ${entry.seq}")
                val rules = RulesNamespace.of(state.scopes.shared.ns?.get(RulesNamespace.NAME))
                assertEquals(
                    CanonicalJson.encode(after[i]),
                    CanonicalJson.encode(
                        RulesNamespace.json.encodeToJsonElement(ListSerializer(Rule.serializer()), rules),
                    ),
                    "rules after seq ${entry.seq}",
                )
            }
        }
    }

    @Test
    fun `the next occurrence is Homemind's`() {
        for (case in file.getValue("nextOccurrence").jsonArray.map { it.jsonObject }) {
            val trigger = RuleTrigger("weekly", case.getValue("weekday").jsonPrimitive.int, case.text("time"), 30)
            val (date, at) = RuleSchedule.nextOccurrence(
                trigger,
                BoardClock.millis(case.text("now")),
                case.text("timezone"),
            )
            assertEquals(case.text("date") to case.text("at"), date to BoardClock.iso(at), case.toString())
        }
    }
}
