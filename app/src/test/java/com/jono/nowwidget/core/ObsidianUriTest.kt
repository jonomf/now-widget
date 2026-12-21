package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObsidianUriTest {
    private val root = "primary:Documents/My Vault"

    @Test
    fun linksAreEncodedAsObsidianAsks() {
        assertEquals("obsidian://daily?vault=My%20Vault", ObsidianUri.daily("My Vault"))
        assertEquals("obsidian://open?vault=My%20Vault&file=Daily%2F2026-12-20", ObsidianUri.open("My Vault", "Daily/2026-12-20"))
        assertEquals("obsidian://new?vault=V&file=2026-W51&content=%21%5B%5B2026-W51%20%28now%20week%29%5D%5D",
            ObsidianUri.new("V", "2026-W51", WeekNote.embed("2026-W51 (now week)")))
        assertEquals("caf%C3%A9%26%2B%25", ObsidianUri.enc("café&+%"))
    }

    @Test
    fun aNotesPathComesFromItsDocumentId() {
        assertEquals("Daily/2026-1-5", ObsidianUri.path(ObsidianUri.Note("$root/Daily/2026-1-5.md", "2026-1-5.md"), root))
        assertEquals("2026-1-5", ObsidianUri.path(ObsidianUri.Note("$root/2026-1-5.md", "2026-1-5.md"), root))
        // Ids that say nothing: the name alone, which Obsidian finds in any folder.
        assertEquals("2026-1-5", ObsidianUri.path(ObsidianUri.Note("doc-81", "2026-1-5.md"), "doc-1"))
        assertEquals("2026-1-5", ObsidianUri.path(ObsidianUri.Note("$root/81", "2026-1-5.md"), root))
        assertEquals("Daily", ObsidianUri.folder("Daily/2026-1-5"))
        assertEquals("", ObsidianUri.folder("2026-1-5"))
    }

    @Test
    fun hisDailyNoteIsFoundPaddedOrNot() {
        val day = Triple(2026, 1, 5)
        fun n(path: String) = ObsidianUri.Note("$root/$path", path.substringAfterLast('/'))
        assertEquals(n("2026-01-05.md"), ObsidianUri.dayNote(listOf(n("2026-01-05.md"), n("2026-1-5 (now).md"), n("2026-1-5 -- Trip.md")), day))
        assertEquals(n("Daily/2026-1-5.md"), ObsidianUri.dayNote(listOf(n("2026-01-05.md"), n("Daily/2026-1-5.md")), day))
        assertEquals(n("2026-1-5.md"), ObsidianUri.dayNote(listOf(n("Old/2026-1-5.md"), n("2026-1-5.md")), day))
        assertNull(ObsidianUri.dayNote(listOf(n("2026-1-6.md"), n("2026-1-5 (now).md")), day))
        assertNull(ObsidianUri.dayOf("2026-13-5"))
    }
}
