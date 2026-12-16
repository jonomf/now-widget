package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryNoteTest {
    private fun note(id: Long, ts: Long, entry: Long?, text: String = "n$id") =
        Moment(id, ts, MomentKind.NOTE, "", text, null, entry)

    @Test
    fun theMainNoteIsTheLatestPlainNoteOnTheEntry() {
        val ms = listOf(
            note(1, 100, 7),
            note(3, 300, 7),
            note(2, 300, 7),
            // Feelings, readings and titled ones aren't descriptions.
            Moment(4, 400, MomentKind.FEELING, "", "felt", 1L, 7),
            Moment(5, 500, MomentKind.FEELING, "", "tagged", null, 7, tags = listOf(9L)),
            Moment(6, 600, MomentKind.TRACKER, "", "", null, 7, trackerId = 2L),
            Moment(7, 700, MomentKind.NOTE, "Daylio title", "x", null, 7),
            note(8, 800, 9),
        )
        assertEquals(3L, EntryNote.main(ms, 7, null)!!.id) // same time: the higher id
        assertEquals(8L, EntryNote.main(ms, 9, null)!!.id)
        assertNull(EntryNote.main(ms, 10, null))
        assertEquals(1L, EntryNote.main(ms, 7, null, imported = setOf(2L, 3L))!!.id)
    }

    @Test
    fun whenIdleTheIdleStretchsLatestLooseNote() {
        val ms = listOf(note(1, 100, null), note(2, 200, 7), note(3, 300, null))
        assertEquals(3L, EntryNote.main(ms, null, 250)!!.id)
        assertNull(EntryNote.main(ms, null, 350))
        assertEquals(3L, EntryNote.main(ms, null, null)!!.id)
        assertEquals(1L, EntryNote.main(listOf(note(1, 100, null), note(2, 200, 7)), null, 100)!!.id)
    }

    @Test
    fun savingCreatesUpdatesReplacesAndClears() {
        val m = note(1, 100, 7, "painting the fence")
        assertEquals(EntryNote.Save.NONE, EntryNote.save(null, "  "))
        assertEquals(EntryNote.Save.CREATE, EntryNote.save(null, "painting"))
        assertEquals(EntryNote.Save.NONE, EntryNote.save(m, " painting the fence\n"))
        assertEquals(EntryNote.Save.UPDATE, EntryNote.save(m, "painting the fence, second coat"))
        // Replace: the field cleared and new words typed is an update in place too.
        assertEquals(EntryNote.Save.UPDATE, EntryNote.save(m, "fixing the gate"))
        assertEquals(EntryNote.Save.DELETE, EntryNote.save(m, ""))
        assertEquals(EntryNote.Save.DELETE, EntryNote.save(m, " \n "))
        assertEquals("a\nb", EntryNote.clean(" a\r\nb \r"))
    }

    @Test
    fun theNoteButtonOnlyEverAddsANewNote() {
        assertEquals(EntryNote.Save.CREATE, EntryNote.add("second coat"))
        // Empty (or cleared) does nothing: never a delete.
        assertEquals(EntryNote.Save.NONE, EntryNote.add(""))
        assertEquals(EntryNote.Save.NONE, EntryNote.add("  \n "))
    }

    @Test
    fun editingOneNoteUpdatesItAndAsksBeforeDeleting() {
        val m = note(1, 100, 7, "painting the fence")
        assertEquals(EntryNote.Save.UPDATE, EntryNote.edit(m, "painting the fence, second coat"))
        assertEquals(EntryNote.Save.NONE, EntryNote.edit(m, " painting the fence\n"))
        assertEquals(EntryNote.Save.ASK_DELETE, EntryNote.edit(m, ""))
        assertEquals(EntryNote.Save.ASK_DELETE, EntryNote.edit(m, " \n "))
        // Removed meanwhile: words become a new note, nothing else is touched.
        assertEquals(EntryNote.Save.CREATE, EntryNote.edit(null, "fixing the gate"))
        assertEquals(EntryNote.Save.NONE, EntryNote.edit(null, ""))
    }

    @Test
    fun leavingWithoutSaveNeverLosesWords() {
        val m = note(1, 100, 7, "painting the fence")
        // Add mode: words become a new note; nothing typed, nothing happens.
        assertEquals(EntryNote.Save.CREATE, EntryNote.leave(null, "second coat", editing = false))
        assertEquals(EntryNote.Save.NONE, EntryNote.leave(null, "  ", editing = false))
        // Edit mode: changes are kept; emptied keeps the note as it was (never a delete).
        assertEquals(EntryNote.Save.UPDATE, EntryNote.leave(m, "painting the gate", editing = true))
        assertEquals(EntryNote.Save.NONE, EntryNote.leave(m, "", editing = true))
        assertEquals(EntryNote.Save.NONE, EntryNote.leave(m, "painting the fence ", editing = true))
        // The note went away meanwhile: the words are a new note.
        assertEquals(EntryNote.Save.CREATE, EntryNote.leave(null, "painting the gate", editing = true))
    }

    @Test
    fun onlyAConfirmedDeleteRemovesANoteWithWords() {
        assertTrue(EntryNote.guarded(MomentKind.NOTE, "painting", reading = false))
        assertTrue(EntryNote.guarded(MomentKind.NOTE, "  imported, titled  ", reading = false))
        assertFalse(EntryNote.guarded(MomentKind.NOTE, "  ", reading = false))
        assertFalse(EntryNote.guarded(MomentKind.NOTE, null, reading = false))
        // A feeling with words gets the same confirm; one without (a face, tags) doesn't.
        assertTrue(EntryNote.guarded(MomentKind.FEELING, "tired", reading = false))
        assertFalse(EntryNote.guarded(MomentKind.FEELING, "", reading = false))
        assertFalse(EntryNote.guarded(MomentKind.TRACKER, "note", reading = true))
    }

    @Test
    fun earlierNotesNewestFirstNotesOnly() {
        val ms = listOf(
            note(1, 100, 7, "first"),
            note(2, 300, 7, "third"),
            note(3, 200, 7, "second"),
            note(4, 300, 7, "third too"), // same time: the later id first
            note(5, 150, 7, "  "),
            Moment(6, 160, MomentKind.FEELING, "", "felt", 1L, 7),
            Moment(7, 170, MomentKind.TRACKER, "", "reading note", null, 7, trackerId = 2L),
            note(8, 180, 9, "other entry"),
            note(9, 400, null, "loose"),
            note(10, 50, null, "loose before idle"),
        )
        assertEquals(listOf(4L, 2L, 3L, 1L), EntryNote.earlier(ms, 7, null).map { it.id })
        assertEquals(listOf(9L), EntryNote.earlier(ms, null, 100).map { it.id })
        assertEquals(listOf(9L, 10L), EntryNote.earlier(ms, null, null).map { it.id })
    }

    @Test
    fun theNotesMainNotesByEntry() {
        val ms = listOf(
            DayMoment(100, MomentKind.NOTE, 1, text = "a"),
            DayMoment(200, MomentKind.NOTE, 1, text = "b"),
            DayMoment(300, MomentKind.FEELING, 1, mood = "good", moodLevel = 2),
            DayMoment(300, MomentKind.NOTE, 2, text = "imported", imported = true),
            DayMoment(400, MomentKind.NOTE, null, text = "loose"),
            DayMoment(500, MomentKind.NOTE, 3, text = "  "),
            DayMoment(600, MomentKind.NOTE, 4, text = "x", tracker = "💧 Water"),
        )
        assertEquals(mapOf(1L to 1), EntryNote.mainIndexes(ms))
        assertTrue(EntryNote.isPlain(ms[0]))
        assertFalse(EntryNote.isPlain(ms[3]))
    }

    @Test
    fun linkAutocomplete() {
        assertEquals(NoteLinks.Open(4, "Sa"), NoteLinks.open("met [[Sa", 8))
        assertEquals(NoteLinks.Open(4, ""), NoteLinks.open("met [[", 6))
        assertNull(NoteLinks.open("met [[Sam]] ", 12))
        assertNull(NoteLinks.open("[[a\nb", 5))
        assertNull(NoteLinks.open("no link", 7))
        assertNull(NoteLinks.open("[", 1))
        // The cursor in the middle of the text: only what's before it counts.
        assertEquals(NoteLinks.Open(0, "Ta"), NoteLinks.open("[[Ta and more", 4))
        assertEquals("met [[Sam]] today" to 11, NoteLinks.complete("met [[Sa today", 8, "[[Sam]]"))
        // An editor that closed the brackets already.
        assertEquals("met [[Sam]]" to 11, NoteLinks.complete("met [[Sa]]", 8, "[[Sam]]"))
        assertEquals("with [[Taehyun Kim|Tae]]" to 24, NoteLinks.complete("with [[ta", 9, "[[Taehyun Kim|Tae]]"))
        assertNull(NoteLinks.complete("plain", 5, "[[x]]"))
    }

    @Test
    fun aBlankNoteIsNeverTheMainNote() {
        val ms = listOf(note(1, 100, 7, "real words"), note(2, 200, 7, "  \n "), note(3, 300, 7, ""))
        assertEquals(1L, EntryNote.main(ms, 7, null)!!.id)
        assertFalse(EntryNote.isPlain(ms[1]))
        // A former feeling with its mood and words taken off and words left is a note again.
        val former = Moment(4, 400, MomentKind.NOTE, "", "sunny", null, 7)
        assertEquals(4L, EntryNote.main(ms + former, 7, null)!!.id)
    }

    @Test
    fun whenTheEntryWentAwaySaveOnlyEverMakesANewNote() {
        val other = note(1, 100, 8, "someone else's note")
        assertEquals(EntryNote.Save.CREATE, EntryNote.save(other, "new words", entryGone = true))
        assertEquals(EntryNote.Save.CREATE, EntryNote.save(null, "new words", entryGone = true))
        // Never an update or a delete of a note that isn't the box's.
        assertEquals(EntryNote.Save.NONE, EntryNote.save(other, "", entryGone = true))
        // Same words as that other note: still a new note of the box's own, never "unchanged".
        assertEquals(EntryNote.Save.CREATE, EntryNote.save(other, "someone else's note", entryGone = true))
    }

    @Test
    fun markedMainNotesWinOverTheDaysOwn() {
        // An entry past 4am: its real note is on the next day, so today's isn't the main one.
        val ms = listOf(
            DayMoment(100, MomentKind.NOTE, 1, text = "earlier", main = false),
            DayMoment(200, MomentKind.NOTE, 2, text = "this one", main = true),
            DayMoment(300, MomentKind.NOTE, 2, text = "extra", main = false),
        )
        assertEquals(mapOf(2L to 1), EntryNote.mainIndexes(ms))
    }
}
