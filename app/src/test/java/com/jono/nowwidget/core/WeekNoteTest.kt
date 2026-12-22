package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class WeekNoteTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val h = 3_600_000L

    @Test
    fun isoWeeks() {
        assertEquals("2026-W51", WeekNote.key(2026, 12, 20))
        assertEquals("2026-W52", WeekNote.key(2026, 12, 21))
        assertEquals("2026-W53", WeekNote.key(2027, 1, 3))
        assertEquals("2027-W01", WeekNote.key(2027, 1, 4))
        assertEquals("2020-W01", WeekNote.key(2019, 12, 30))
        assertEquals(Triple(2026, 12, 14), WeekNote.monday("2026-W51"))
        assertEquals(Triple(2026, 12, 28), WeekNote.monday("2026-W53"))
        assertEquals(Triple(2019, 12, 30), WeekNote.monday("2020-W01"))
        assertNull(WeekNote.monday("2027-W53")) // 2027 has 52 weeks
        assertNull(WeekNote.monday("2027-W00"))
        assertNull(WeekNote.monday("next week"))
        assertTrue(WeekNote.isSunday(2026, 12, 20))
        assertFalse(WeekNote.isSunday(2026, 12, 21))
    }

    @Test
    fun itsOwnNotesAreNeverLinkable() {
        assertTrue(WeekNote.isOurTitle("2026-W51 (now week)"))
        assertTrue(WeekNote.isOurTitle("2026-W51 (now week list)"))
        assertFalse(WeekNote.isOurTitle("2026-W51"))
        assertFalse(VaultNotes.candidate("2026-W51 (now week).md"))
        assertTrue(VaultNotes.candidate("2026-W51.md"))
    }

    private fun span(day: Long, from: Int, to: Int, act: String, group: String, people: List<String> = emptyList(), places: List<String> = emptyList()) =
        DaySpan(1, 1, act, "", group, day + from * h, day + to * h, people, places)

    private fun data(d: Int, spans: List<DaySpan>, moments: List<DayMoment> = emptyList()) = DayData(2026, 1, d, spans, moments, utc)

    @Test
    fun listsOnly() {
        val d5 = 1_767_571_200_000L // 2026-01-05, a Monday
        val feel = { ts: Long, mood: String, level: Int, tags: List<String> -> DayMoment(ts, "feeling", mood = mood, moodLevel = level, tags = tags) }
        val days = listOf(
            WeekDay(data(5, listOf(span(d5, 9, 11, "Eat", "Body", listOf("Sam"), listOf("Cafe")), span(d5, 11, 12, "Read", ""))
                , listOf(feel(d5 + h, "good", 2, listOf("calm")), feel(d5 + 2 * h, "good", 2, listOf("Calm", "tired")), feel(d5 + 3 * h, "meh", 3, emptyList()))), "2026-1-5"),
            WeekDay(data(6, listOf(span(d5 + 24 * h, 9, 10, "Move", "Body", listOf("Sam", "Robin")))), "2026-01-06"),
            WeekDay(data(7, emptyList()), "2026-1-7"),
        )
        val text = WeekNote.render(WeekData(days, listOf("Exercise" to h), mapOf("Robin" to "Robin Doe")))
        assertEquals("""
            #log-now-week #ai-gen

            - Mon [[2026-1-5]]
            - Tue [[2026-01-06]]
            - Wed [[2026-1-7]]

            ## time
            - Body 3h
            - Read 1h

            ## categories
            - Exercise 1h

            ## people
            - [[Sam]] 3h
            - [[Robin Doe|Robin]] 1h

            ## places
            - [[Cafe]] 2h

            ## feelings
            - [[2026-1-5]]: 🙂 good · 😐 meh · calm, tired
        """.trimIndent() + "\n", text)
        assertEquals("#log-now-week #ai-gen\n\n- Mon [[2026-1-5]]\n", WeekNote.render(WeekData(listOf(WeekDay(data(5, emptyList()), "2026-1-5")))))
    }

    // --- Writing safely ---

    private class Folder(val files: LinkedHashMap<String, String> = LinkedHashMap()) : NoteFolder {
        var failWrite = false
        override fun files() = files.keys.map { NoteFile("doc:$it", it) }
        override fun head(docId: String) = files.getValue(docId.removePrefix("doc:"))
        override fun create(name: String): String {
            check(name !in files)
            files[name] = ""
            return "doc:$name"
        }
        override fun write(docId: String, text: String) {
            files[docId.removePrefix("doc:")] = if (failWrite) text.take(5) else text
            if (failWrite) throw IllegalStateException("disk")
        }
    }

    private class Mem : WeekNote.Ledger {
        val rows = HashMap<String, Pair<String, String>>()
        override fun hash(title: String) = rows[title]?.second
        override fun docId(title: String) = rows[title]?.first
        override fun save(title: String, docId: String, hash: String) { rows[title] = docId to hash }
    }

    private val a = "2026-W51 (now week).md"
    private val b = "2026-W51 (now week list).md"

    @Test
    fun writesWhereThereIsNothingAndUpdatesItsOwn() {
        val f = Folder()
        val l = Mem()
        assertEquals(WeekNote.Result.Written("2026-W51 (now week)"), WeekNote.write("2026-W51", "one\n", l, f))
        assertEquals("one\n", f.files[a])
        assertEquals(WeekNote.Result.Unchanged("2026-W51 (now week)"), WeekNote.write("2026-W51", "one\n", l, f))
        assertEquals(WeekNote.Result.Written("2026-W51 (now week)"), WeekNote.write("2026-W51", "two\n", l, f))
        assertEquals(mapOf(a to "two\n"), f.files)
        // A blank file (a sync tool's placeholder) is fine to fill.
        val blank = Folder(linkedMapOf(a to "\uFEFF \n"))
        assertEquals(WeekNote.Result.Written("2026-W51 (now week)"), WeekNote.write("2026-W51", "one\n", Mem(), blank))
        assertTrue(WeekNote.write("not a week", "x", l, f) is WeekNote.Result.Failed)
    }

    @Test
    fun aNoteMadeElsewhereIsLeftAloneAndTheOtherNameUsed() {
        val f = Folder(linkedMapOf(a to "#log-now-week #ai-gen\nsomebody's words\n"))
        val l = Mem()
        assertEquals(WeekNote.Result.Written("2026-W51 (now week list)"), WeekNote.write("2026-W51", "one\n", l, f))
        assertEquals("#log-now-week #ai-gen\nsomebody's words\n", f.files[a])
        assertEquals("one\n", f.files[b])
        // It stays with the second name, even once the first is free.
        f.files.remove(a)
        assertEquals(WeekNote.Result.Written("2026-W51 (now week list)"), WeekNote.write("2026-W51", "two\n", l, f))
        assertEquals(setOf(b), f.files.keys)
    }

    @Test
    fun aNoteChangedSinceIsNeverWrittenOver() {
        val f = Folder()
        val l = Mem()
        WeekNote.write("2026-W51", "one\n", l, f)
        f.files[a] = "one\nand his words\n"
        assertEquals(WeekNote.Result.Written("2026-W51 (now week list)"), WeekNote.write("2026-W51", "two\n", l, f))
        f.files[b] = "changed too\n"
        assertTrue(WeekNote.write("2026-W51", "three\n", l, f) is WeekNote.Result.Refused)
        assertEquals("one\nand his words\n", f.files[a])
        assertEquals("changed too\n", f.files[b])
    }

    @Test
    fun aWriteCutShortIsRedoneUnlessTheFileChanged() {
        val f = Folder()
        val l = Mem()
        f.failWrite = true
        assertTrue(WeekNote.write("2026-W51", "#log-now-week #ai-gen\n", l, f) is WeekNote.Result.Failed)
        assertEquals("#log-", f.files[a])
        f.failWrite = false
        assertEquals(WeekNote.Result.Written("2026-W51 (now week)"), WeekNote.write("2026-W51", "#log-now-week #ai-gen\n", l, f))
        f.failWrite = true
        WeekNote.write("2026-W51", "#log-now-week #ai-gen\nx\n", l, f)
        f.failWrite = false
        f.files[a] = "something of his"
        assertEquals(WeekNote.Result.Written("2026-W51 (now week list)"), WeekNote.write("2026-W51", "#log-now-week #ai-gen\nx\n", l, f))
        assertEquals("something of his", f.files[a])
    }
}
