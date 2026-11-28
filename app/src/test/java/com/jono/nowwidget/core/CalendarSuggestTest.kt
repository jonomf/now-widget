package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarSuggestTest {
    private val me = "jono@gmail.com"
    private val g = "com.google"

    private fun row(id: Long, name: String, access: Int = 700, synced: Boolean = true, account: String = me, type: String = g) =
        CalRow(id, CalIdentity(account, type, "$name@cal", name), 0, access, true, synced)

    /** Jono's calendars, as he listed them. */
    private val his = listOf(
        row(1, "jono@gmail.com"), row(2, "Log"), row(3, "Work"), row(4, "Exercise"), row(5, "Family"),
        row(6, "Friends & Fam"), row(7, "Entertainment"), row(8, "Projects"), row(9, "Errands"), row(10, "House"), row(11, "Sleep"),
        row(12, "Holidays in United States", access = 200),
    )
    private val groups = listOf("Body", "Work", "People", "Play", "Life", "")

    @Test
    fun hisSetupGetsTheLogCalendarAndEveryGroup() {
        val s = CalendarSuggest.suggest(his, logSet = false, currentLog = null, groups = groups, chosen = emptySet())
        assertEquals(2L, s.log?.id)
        assertEquals(mapOf("Body" to 4L, "Work" to 3L, "People" to 6L, "Play" to 7L, "Life" to 9L), s.areas.mapValues { it.value.id })
    }

    @Test
    fun secondChoicesWhenTheFirstIsMissing() {
        val fewer = his.filter { it.name !in setOf("Friends & Fam", "Entertainment", "Errands") }
        val s = CalendarSuggest.suggest(fewer, false, null, groups, emptySet())
        assertEquals(mapOf("Body" to 4L, "Work" to 3L, "People" to 5L, "Play" to 8L, "Life" to 10L), s.areas.mapValues { it.value.id })
    }

    @Test
    fun neverOverwritesAChoiceHeMade() {
        // A log calendar is set, People already has an area and Life is set to "No area": all left alone.
        val s = CalendarSuggest.suggest(his, logSet = true, currentLog = his[1], groups = groups, chosen = setOf("People", "Life"))
        assertNull(s.log)
        assertEquals(setOf("Body", "Work", "Play"), s.areas.keys)
        val none = CalendarSuggest.suggest(his, true, his[1], groups, groups.toSet())
        assertTrue(none.empty)
    }

    @Test
    fun theLogCalendarMustBeWritableAndSyncedNamedExactlyLog() {
        val readOnly = listOf(row(2, "Log", access = 200), row(3, "log"), row(4, "Logbook"), row(5, "Log", type = "LOCAL", account = "Phone"))
        assertNull(CalendarSuggest.suggest(readOnly, false, null, emptyList(), emptySet()).log)
        val two = listOf(row(7, "Log", synced = false), row(8, "Log"))
        assertEquals("the synced one", 8L, CalendarSuggest.suggest(two, false, null, emptyList(), emptySet()).log?.id)
    }

    @Test
    fun otherGroupsMatchTheirOwnNameAndAnAreaIsNeverTheLog() {
        val rows = his + row(20, "Reading")
        val s = CalendarSuggest.suggest(rows, false, null, listOf("Reading", "Log", "Gaming", "work"), emptySet())
        assertEquals(20L, s.areas["Reading"]?.id)
        assertNull("the log calendar is never an area", s.areas["Log"])
        assertNull("no calendar of that name", s.areas["Gaming"])
        assertEquals("group names match in any case", 3L, s.areas["work"]?.id)
    }

    @Test
    fun aNameInTwoAccountsPrefersTheLogCalendarsAccount() {
        val rows = listOf(row(2, "Log"), row(30, "Work", account = "other@x.com"), row(31, "Work"))
        assertEquals(31L, CalendarSuggest.suggest(rows, false, null, listOf("Work"), emptySet()).areas["Work"]?.id)
    }
}
