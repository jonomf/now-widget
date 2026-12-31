package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

/** Movies between Jono Dash and the two movie notes. Everything here is invented. */
class MovieNotesTest {
    private val list = mapOf<String, Any?>("movies" to mapOf(
        "heat-1995" to mapOf("t" to "Heat", "y" to 1995L, "st" to "want", "src" to "Heat (movie)"),
        "dune-1984" to mapOf("t" to "Dune", "y" to 1984L, "st" to "seen"),
        "dune-2021" to mapOf("t" to "Dune", "y" to 2021L, "st" to "want"),
        "amelie-2001" to mapOf("t" to "Amélie", "y" to 2001L, "st" to "want"),
        "the-thing-1982" to mapOf("t" to "The Thing", "y" to 1982L, "st" to "seen", "on" to "2020-10-31", "note" to "Old note"),
    ))

    private fun rec(key: String, vararg c: Pair<String, Any?>) = MovieNotes.recId(key) to mapOf("k" to "movie", "id" to MovieNotes.recId(key), "v" to 1L, "c" to mapOf(*c))
    private fun all(vararg r: Pair<String, Map<String, Any?>>) = MovieNotes.movies(list, mapOf(*r))
    private fun want(text: String) = MovieNotes.read(text.lines(), seenNote = false)
    private fun seen(text: String) = MovieNotes.read(text.lines(), seenNote = true)

    @Test fun readsTheWaysHeWritesLines() {
        fun w(s: String) = MovieNotes.line(s, false)
        assertEquals(MovieNotes.Line("Brick", null, "want", note = "Sam"), w("- [ ] Brick - Sam"))
        assertEquals(MovieNotes.Line("Nobody", null, "want", note = "Sam", src = "Nobody"), w("- [ ] [[Nobody]] (Sam)"))
        assertEquals(MovieNotes.Line("Heat", null, "seen", src = "Heat (movie)"), w("- [x] [[Heat (movie)]] "))
        assertEquals(MovieNotes.Line("Avatar", 2009, "seen", src = "Avatar (2009)"), w("- [x] [[Avatar (2009)]]"))
        assertEquals(MovieNotes.Line("Vice", null, "want", note = "good, they say"), w("- [ ] [Vice](https://example.com/x) (good, they say)"))
        assertEquals(MovieNotes.Line("Rocky", 1976, "want"), w("\t- [ ] Rocky (1976)"))
        assertEquals(MovieNotes.Line("It follows", null, "seen", on = "2024-06-20", note = "Sam) - plane"), w("- [x] It follows ([[Sam]]) - plane [[2024-6-20]]")!!.copy(note = "Sam) - plane"))
        assertEquals("Spider-Man Homecoming", w("- [ ] Spider-Man Homecoming")!!.title)
        assertEquals("E.T.: The Extra-Terrestrial", w("- [x] E.T.: The Extra-Terrestrial (1982)")!!.title)
        assertNull(w("- [ ] "))
        assertNull(w("- [ ] - "))
        assertNull(w("- [ ] https://example.com/"))
        assertNull(w("- a plain bullet"))
        assertNull(w("# Drama"))
        assertNull(w("![[Movies I've Seen]]"))
        assertEquals("seen", MovieNotes.line("- Dune 2", true)!!.status)
        assertEquals(listOf("Sam", "Alex"), MovieNotes.line("- Dune (2021) - [[2026-1-5]] w [[Sam]], [[Al|Alex]]", true)!!.with)
    }

    @Test fun aDirectorWithFilmsUnderIsNotAMovie() {
        val r = want("- [ ] Some Director\n\t- [ ] Brick\n\t- [ ] Looper\n- [ ] Vice")
        assertEquals(listOf("Brick", "Looper", "Vice"), r.values.map { it.title })
    }

    @Test fun nothingChangesWhenHeChangedNothing() {
        val n = want("- [x] Heat\n- [ ] Something New")
        assertTrue(MovieNotes.changes(n, MovieNotes.remember(n), all(), "now").isEmpty())
    }

    @Test fun rememberedLinesSurviveJson() {
        val n = want("- [x] Heat - [[2024-1-2]] w [[Sam]] - \"loud\"")
        @Suppress("UNCHECKED_CAST")
        val back = Json.parse(HubJson.write(MovieNotes.remember(n))) as Map<String, Any?>
        assertTrue(MovieNotes.changes(n, back, all(), "now").isEmpty())
    }

    @Test fun tickingOneInHisNoteMarksItSeen() {
        val before = MovieNotes.remember(want("- [ ] [[Heat (movie)]]"))
        val c = MovieNotes.changes(want("- [x] [[Heat (movie)]] - [[2026-1-5]]"), before, all(rec("heat-1995", "t" to "Heat", "lib" to "hold")), "now")
        assertEquals(setOf("heat-1995"), c.keys)
        assertEquals("seen", c["heat-1995"]!!["st"])
        assertEquals("2026-01-05", c["heat-1995"]!!["on"])
        assertEquals("what was changed before stays", "hold", c["heat-1995"]!!["lib"])
        assertEquals("now", c["heat-1995"]!!["at"])
    }

    @Test fun aNewLineAddsAMovie() {
        val c = MovieNotes.changes(want("- [ ] Brick (2005) - Sam"), emptyMap(), all(), "now")
        assertEquals(mapOf("t" to "Brick", "y" to 2005L, "st" to "want", "note" to "Sam", "at" to "now"), c["brick-2005"])
        assertEquals("seen", MovieNotes.changes(seen("- Brick"), emptyMap(), all(), "now")["brick"]!!["st"])
    }

    @Test fun aNewLineForOneAlreadyThereNeverUndoesAnything() {
        assertTrue("already seen", MovieNotes.changes(want("- [ ] The Thing - Sam"), emptyMap(), all(), "now").isEmpty())
        assertTrue("already wanted", MovieNotes.changes(want("- [ ] amelie"), emptyMap(), all(), "now").isEmpty())
        assertTrue("taken out", MovieNotes.changes(want(""), MovieNotes.remember(want("- [ ] Heat")), all(), "now").isEmpty())
    }

    @Test fun untickingPutsItBack() {
        val c = MovieNotes.changes(want("- [ ] The Thing"), MovieNotes.remember(want("- [x] The Thing")), all(), "now")
        assertEquals("want", c["the-thing-1982"]!!["st"])
    }

    @Test fun picksTheRightOneOfTwo() {
        val f = MovieNotes.Finder(all())
        assertEquals("dune-1984", f.find(MovieNotes.Line("Dune", 1984, "seen"))!!.key)
        assertEquals("dune-2021", f.find(MovieNotes.Line("dune", 2022, "seen"))!!.key)
        assertEquals("dune-2021", f.find(MovieNotes.Line("Dune", null, "seen"))!!.key)
        assertNull(f.find(MovieNotes.Line("Dune", 2050, "seen")))
    }

    @Test fun writesWhatWasChangedAndNothingElse() {
        val m = all(
            rec("dune-2021", "t" to "Dune", "y" to 2021L, "st" to "seen", "on" to "2026-01-05", "with" to listOf("Sam", "Al"), "r" to 1L, "fav" to 1L, "note" to "Big.\nLoud."),
            rec("amelie-2001", "t" to "Amélie", "for" to listOf("m"), "st" to "want"),
            rec("heat-1995", "lib" to "hold"),
            rec("the-thing-1982", "st" to "gone"),
        )
        val s = MovieNotes.sections(m, emptyList(), mapOf("m" to "Movie night"), mapOf("sam" to "Sam"))
        assertEquals(listOf("- Dune (2021) - [[2026-1-5]] w [[Sam]], Al - liked, favorite - Big. Loud."), s.seen)
        assertEquals(listOf("- [ ] Amélie (2001) - for Movie night"), s.want)
    }

    @Test fun linksTheMoviesOwnNote() {
        val s = MovieNotes.sections(all(rec("heat-1995", "st" to "seen")), emptyList(), emptyMap(), mapOf("heat (movie)" to "Heat (movie)"))
        assertEquals(listOf("- [[Heat (movie)|Heat]] (1995)"), s.seen)
    }

    @Test fun whatHisLinesAlreadySayIsNotWrittenAgain() {
        val his = want("- [x] Heat - [[2026-1-5]]").values.toList()
        assertTrue(MovieNotes.sections(all(rec("heat-1995", "st" to "seen", "on" to "2026-01-05")), his, emptyMap(), emptyMap()).seen.isEmpty())
        assertEquals(1, MovieNotes.sections(all(rec("heat-1995", "st" to "seen", "on" to "2026-01-05", "r" to 1L)), his, emptyMap(), emptyMap()).seen.size)
        val open = want("- [ ] Heat").values.toList()
        assertEquals(1, MovieNotes.sections(all(rec("heat-1995", "st" to "seen")), open, emptyMap(), emptyMap()).seen.size)
    }

    @Test fun hisTextIsNeverTouched() {
        for (text in listOf("", "#hub\n- a\n- ", "#hub\n- a\n", "a\n\n", "\uFEFFa\r\n- b\r\n", "x\n![[Movies I've Seen]]")) {
            val s = MovieNotes.split(text, emptySet())
            assertEquals("nothing to write", text, MovieNotes.withSection(s, emptyList()))
            val made = MovieNotes.withSection(s, listOf("- One", "- Two"))
            assertTrue(made.startsWith(text))
            val again = MovieNotes.split(made, setOf("- One", "- Two"))
            assertTrue(again.hasSection)
            assertTrue(again.kept.isEmpty())
            assertEquals("the same twice", made, MovieNotes.withSection(again, listOf("- One", "- Two")))
            assertTrue("gone again", MovieNotes.withSection(again, emptyList()).startsWith(text))
        }
    }

    @Test fun textAfterTheSectionStays() {
        val t = "mine\n${MovieNotes.HEADING}\n- One\n\n# Later\n- [ ] Vice\n"
        val s = MovieNotes.split(t, setOf("- One"))
        assertEquals("mine\n${MovieNotes.HEADING}\n- Two\n\n# Later\n- [ ] Vice\n", MovieNotes.withSection(s, listOf("- Two")))
        assertTrue("- [ ] Vice" in s.his)
        assertFalse("- One" in s.his)
    }

    @Test fun aLineHeChangedInTheSectionIsHis() {
        val t = "${MovieNotes.HEADING}\n- [x] Dune (2021)\n- [ ] Vice\n"
        val s = MovieNotes.split(t, setOf("- [ ] Dune (2021)", "- [ ] Vice"))
        assertEquals(listOf("- [x] Dune (2021)"), s.kept)
        val c = MovieNotes.changes(MovieNotes.read(s.his, false), emptyMap(), all(), "now")
        assertEquals("seen", c["dune-2021"]!!["st"])
        assertEquals("${MovieNotes.HEADING}\n- [x] Dune (2021)\n", MovieNotes.withSection(s, emptyList()))
    }

    /** What the app writes, read back as if it were his, says the same: ticking a line of the app's keeps its words. */
    @Test fun itsOwnLinesReadBack() {
        val m = all(rec("dune-2021", "t" to "Dune", "y" to 2021L, "st" to "seen", "on" to "2026-01-05", "with" to listOf("Sam"), "r" to -1L, "again" to 1L, "note" to "Loud - and long"))
        val l = MovieNotes.line(MovieNotes.sections(m, emptyList(), emptyMap(), mapOf("sam" to "Sam")).seen[0], true)!!
        assertEquals(MovieNotes.Line("Dune", 2021, "seen", "2026-01-05", listOf("Sam"), "Loud - and long"), l)
    }

    @Test fun keysMatchJonoDash() {
        assertEquals("dr-strangelove-or-how-1964", MovieNotes.keyFor("Dr. Strangelove or: How", 1964))
        assertEquals("amelie", MovieNotes.keyFor("Amélie", null))
        assertEquals("schindlers-list-1993", MovieNotes.keyFor("Schindler's List", 1993))
    }

    @Test fun unpacksTheList() {
        val z = Base64.getEncoder().encodeToString(ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(HubJson.write(list).toByteArray()) } }.toByteArray())
        fun p(i: Long, at: Long, s: String) = mapOf<String, Any?>("k" to "movies", "set" to "list", "i" to i, "n" to 2L, "at" to at, "z" to s)
        assertEquals(list["movies"], MovieNotes.unpack(listOf(p(1, 5, z.drop(40)), p(0, 5, z.take(40))))!!["movies"])
        assertNull(MovieNotes.unpack(listOf(p(0, 5, z.take(40)))))
        assertNull(MovieNotes.unpack(listOf(p(1, 6, z.drop(40)), p(0, 5, z.take(40)))))
    }
}
