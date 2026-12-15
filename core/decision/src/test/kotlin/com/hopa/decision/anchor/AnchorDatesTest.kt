package com.hopa.decision.anchor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The calendar's date templates must equal the ones the Python prototype
 * computes (`date_context` in `anchor/anchor_replay.py`), from the device
 * date and fixed English names, so the selectors never drift with the host
 * locale. Capture date reference: 2026-11-29 (a Sunday).
 */
class AnchorDatesTest {
    @Test
    fun `the context matches the capture date 2026-11-29`() {
        val context = AnchorDates.context(LocalDate.of(2026, 11, 29))
        assertEquals("November", context["current_month"])
        assertEquals("December", context["next_month"])
        assertEquals("October", context["prev_month"])
        assertEquals("2026", context["year"])
        assertEquals("December 2026", context["next_month_header"])
        assertEquals("Sunday 01 November", context["first_cell_day"])
        assertEquals("Tuesday 01 December", context["next_first_cell_day"])
        assertEquals("Sunday 29 November", context["today"])
        assertEquals("Sunday 29 November 2026,", context["today_prefix"])
        assertEquals("Monday 30 November 2026,", context["tomorrow_prefix"])
        assertEquals("Tuesday 01 December 2026,", context["day_after_prefix"])
        assertEquals("Sunday 29 November 2026,", context["week_start_prefix"])
        assertEquals("Saturday 05 December 2026,", context["week_end_prefix"])
        assertEquals("Sunday 06 December 2026,", context["next_week_start_prefix"])
        assertEquals("Saturday 12 December 2026,", context["next_week_end_prefix"])
    }

    @Test
    fun `the week starts on Sunday and crosses a year boundary`() {
        val context = AnchorDates.context(LocalDate.of(2027, 1, 1)) // a Friday
        assertEquals("Sunday 27 December 2026,", context["week_start_prefix"])
        assertEquals("Saturday 02 January 2027,", context["week_end_prefix"])
        assertEquals("Sunday 03 January 2027,", context["day_after_prefix"])
        assertEquals("January", context["current_month"])
        assertEquals("February 2027", context["next_month_header"])
    }

    @Test
    fun `a date becomes the zero-padded MM slash DD slash YYYY the field wants`() {
        assertEquals("02/07/2027", AnchorDates.dateInput("2/7/2027"))
        assertEquals("02/07/2027", AnchorDates.dateInput("2-7-2027"))
        assertEquals("12/25/2027", AnchorDates.dateInput("12/25/2027"))
        assertEquals("02/07/2027", AnchorDates.dateInput("2/7/27"))
        // The order is the one the prompt says: m/d/y, so 2/7 is February 7.
        assertEquals("02/07/2027", AnchorDates.dateInput("02/07/2027"))
    }

    @Test
    fun `a date that does not exist is null, never a guess`() {
        assertNull(AnchorDates.dateInput("2/30/2027"))
        assertNull(AnchorDates.dateInput("13/1/2027"))
        assertNull(AnchorDates.dateInput("0/1/2027"))
        assertNull(AnchorDates.dateInput("tomorrow"))
        assertNull(AnchorDates.dateInput(""))
    }

    @Test
    fun `a mission date parses in every format the Agoda missions accept`() {
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("12/10/2026"))
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("12-10-2026"))
        assertEquals(LocalDate.of(2026, 2, 7), AnchorDates.parseMissionDate("2/7/26"))
        // The first number is not a month: D/M/Y.
        assertEquals(LocalDate.of(2026, 12, 13), AnchorDates.parseMissionDate("13/12/2026"))
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("December 10, 2026"))
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("Dec 10 2026"))
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("10 December 2026"))
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("10th Dec, 2026"))
        assertEquals(LocalDate.of(2026, 12, 10), AnchorDates.parseMissionDate("2026-12-10"))
        assertNull(AnchorDates.parseMissionDate("December 40, 2026"))
        assertNull(AnchorDates.parseMissionDate("not a date"))
    }

    @Test
    fun `the Agoda date tokens derive from the parsed range`() {
        val variables = LinkedHashMap<String, String>()
        variables["start"] = "12/10/2026"
        variables["end"] = "12/12/2026"
        val problems = AnchorDates.missionDates(
            DatesSpec(fields = listOf("start", "end")),
            variables,
            LocalDate.of(2026, 12, 3),
        )
        assertEquals(emptyList<String>(), problems)
        assertEquals("10", variables["startday"])
        assertEquals("December", variables["startmonth"])
        assertEquals("December 2026", variables["startmonthyear"])
        assertEquals("Thu, Dec 10", variables["startshort"])
        assertEquals("12", variables["endday"])
        assertEquals("2", variables["nights"])
        assertEquals("2 nights", variables["nightslabel"])
    }

    @Test
    fun `an impossible Agoda range reports problems, and fills nothing`() {
        val variables = LinkedHashMap<String, String>()
        variables["start"] = "12/12/2026"
        variables["end"] = "12/10/2026"
        val problems = AnchorDates.missionDates(
            DatesSpec(fields = listOf("start", "end")),
            variables,
            LocalDate.of(2026, 12, 3),
        )
        assertEquals(
            "check-out (12/10/2026) must be after check-in (12/12/2026)",
            problems.single(),
        )
        assertNull(variables["nights"])
    }

    @Test
    fun `a check-in in the past is refused`() {
        val variables = LinkedHashMap<String, String>()
        variables["start"] = "12/1/2026"
        variables["end"] = "12/3/2026"
        val problems = AnchorDates.missionDates(
            DatesSpec(fields = listOf("start", "end")),
            variables,
            LocalDate.of(2026, 12, 3),
        )
        assertEquals(1, problems.size)
        assertTrue(problems.single().contains("in the past"), problems.single())
    }
}
