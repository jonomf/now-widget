package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRulesTest {
    private val m = 60_000L

    @Test
    fun spansRunUntilTheNextEntryAndSkipIdle() {
        val rows = listOf(
            Entry(1, 5, 0),          // started before the range
            Entry(2, IDLE, 30 * m),  // turned off
            Entry(3, 7, 45 * m),
            Entry(4, 8, 90 * m),     // still running
        )
        val s = LogRules.spans(rows, 10 * m, 200 * m, 120 * m)
        assertEquals(listOf(1L, 3L, 4L), s.map { it.entry.id })
        assertEquals(10 * m, s[0].from) // clipped to the range
        assertEquals(30 * m, s[0].to)
        assertEquals(45 * m to 90 * m, s[1].from to s[1].to)
        assertEquals(120 * m, s[2].to) // the last one runs until now
    }

    @Test
    fun spansEndAtTheRangeAndDropEmptyOnes() {
        val rows = listOf(Entry(1, 5, 0), Entry(2, 6, 10 * m), Entry(3, 7, 10 * m))
        val s = LogRules.spans(rows, 0, 50 * m, 100 * m)
        assertEquals(listOf(1L, 3L), s.map { it.entry.id }) // entry 2 lasted no time
        assertEquals(50 * m, s.last().to)
        assertTrue(LogRules.spans(emptyList(), 0, 10, 10).isEmpty())
    }

    private fun act(id: Long, pos: Int) = Act(id, "a$id", "", 0, pos, true, "", false)

    @Test
    fun picksKeepTheCurrentOneAndYourOrder() {
        val all = (1L..6L).map { act(it, it.toInt()) }
        val scores = mapOf(5L to 3.0, 6L to 2.0)
        val p = LogRules.picks(all, all[0], 3, scores, smart = true)
        assertEquals(listOf(1L, 5L, 6L), p.map { it.id })
        assertEquals(listOf(1L, 2L, 3L), LogRules.picks(all, null, 3, scores, smart = false).map { it.id })
        assertEquals(all, LogRules.picks(all, null, 10, scores, smart = true))
    }

    private val now = 1_000_000_000L

    @Test
    fun tapRules() {
        val old = Entry(1, 5, now - 10 * m)
        val fresh = Entry(2, 6, now - 20_000L)
        val prev = Entry(1, 5, now - 10 * m)

        // Nothing yet, or a different activity: start it.
        assertEquals(LogRules.Tap.Start(7, now), LogRules.tap(null, false, null, 7, now, 0))
        assertEquals(LogRules.Tap.Start(7, now), LogRules.tap(old, false, null, 7, now, 0))
        // The current one again: turn off, or step back if that's the setting.
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(old, false, null, 5, now, 0))
        assertEquals(LogRules.Tap.MoveBack(5 * m), LogRules.tap(old, false, null, 5, now, 5))
        // Within a minute: a mistake.
        assertEquals(LogRules.Tap.Undo, LogRules.tap(fresh, false, prev, 6, now, 0))
        assertEquals(LogRules.Tap.Replace(fresh.start), LogRules.tap(fresh, false, prev, 7, now, 0))
        assertEquals(LogRules.Tap.Replace(null), LogRules.tap(fresh, false, prev, 5, now, 0))
        // ...unless it already has a note or feeling: then it's real.
        assertEquals(LogRules.Tap.Start(7, now), LogRules.tap(fresh, true, prev, 7, now, 0))
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(fresh, true, prev, 6, now, 0))
    }

    @Test
    fun aNoteMadeWhileIdleKeepsTheIdleStretch() {
        // Turned off a moment ago, a note written while off (loose: Store counts it as held), then
        // back to the activity before: without the note that's a "never mind" that drops the idle
        // entry; with it, the off time stays and the activity starts now, so the note keeps its place.
        val prev = Entry(1, 5, now - 10 * m)
        val idle = Entry(2, IDLE, now - 20_000L)
        assertEquals(LogRules.Tap.Replace(null), LogRules.tap(idle, false, prev, 5, now, 0))
        assertEquals(LogRules.Tap.Start(5, now), LogRules.tap(idle, true, prev, 5, now, 0))
        assertEquals(LogRules.Tap.Start(7, now), LogRules.tap(idle, true, prev, 7, now, 0))
    }

    @Test
    fun undoKeepsAnEntryYouMarked() {
        val withPerson = Entry(2, 6, now - 20_000L, links = setOf(9L))
        val withNewContext = Entry(2, 6, now - 20_000L, contextId = 4L)
        val withInherited = Entry(2, 6, now - 20_000L, contextId = 3L)
        // A person, place or a context you chose: tapping it again turns it off, not undo.
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(withPerson, false, null, 6, now, 0))
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(withNewContext, false, null, 6, now, 0, inheritedContextId = 3L))
        // A context it only inherited doesn't count.
        assertEquals(LogRules.Tap.Undo, LogRules.tap(withInherited, false, null, 6, now, 0, inheritedContextId = 3L))
    }

    @Test
    fun replaceKeepsTheMistakesStartWhenItWasMarked() {
        val prev = Entry(1, 5, now - 10 * m)
        val marked = Entry(2, 6, now - 20_000L, links = setOf(9L))
        // Switching back to what ran before would normally just drop the mistake; with a person
        // on it, a new entry takes its start (and Store copies its links and context onto it).
        assertEquals(LogRules.Tap.Replace(marked.start), LogRules.tap(marked, false, prev, 5, now, 0))
        assertEquals(LogRules.Tap.Replace(marked.start), LogRules.tap(marked, false, prev, 7, now, 0))
        assertTrue(LogRules.marked(marked, null))
        assertTrue(!LogRules.marked(Entry(3, 6, 0, contextId = 2L), 2L))
    }

    @Test
    fun linksTheFlowCarriedOverDontCountAsMarked() {
        val prev = Entry(1, 5, now - 10 * m)
        // The flow put the last place (9) and the people before (8) on it by itself.
        val auto = Entry(2, 6, now - 20_000L, links = setOf(9L, 8L))
        assertTrue(!LogRules.marked(auto, null, setOf(8L, 9L)))
        // So a mistaken switch still drops back, and tapping it again still undoes it.
        assertEquals(LogRules.Tap.Replace(null), LogRules.tap(auto, false, prev, 5, now, 0, null, setOf(8L, 9L)))
        assertEquals(LogRules.Tap.Undo, LogRules.tap(auto, false, prev, 6, now, 0, null, setOf(8L, 9L)))
        // One you added yourself still counts.
        val added = auto.copy(links = setOf(9L, 7L))
        assertTrue(LogRules.marked(added, null, setOf(8L, 9L)))
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(added, false, prev, 6, now, 0, null, setOf(8L, 9L)))
    }

    @Test
    fun aFreeWrittenEntryIsNotItsCategorysButton() {
        val titled = Entry(2, 6, now - 10 * m, title = "fixing the bike")
        // Tapping its category's button switches to the plain activity; it doesn't turn it off.
        assertEquals(LogRules.Tap.Start(6, now), LogRules.tap(titled, false, null, 6, now, 0))
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(titled.copy(title = null), false, null, 6, now, 0))
        // A mistaken switch away from a titled entry doesn't drop back to it as if it were the button.
        val prev = Entry(1, 5, now - 10 * m, title = "tax forms")
        val mistake = Entry(3, 7, now - 20_000L)
        assertEquals(LogRules.Tap.Replace(mistake.start), LogRules.tap(mistake, false, prev, 5, now, 0))
    }

    @Test
    fun contextIsStickyButNotForIdle() {
        assertEquals(4L, LogRules.contextForNew(7, 4L))
        assertEquals(null, LogRules.contextForNew(IDLE, 4L))
        assertEquals(null, LogRules.contextForNew(7, null))
    }

    @Test fun whichGameItIsKeepsItTheGameButton() {
        val m = 60_000L
        val now = 1_000 * m
        val game = Entry(2, 6, now - 10 * m, title = "chess")
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(game, false, null, 6, now, 0, titleIsDetail = true))
        // Just started, but named: never undone or replaced as a mistake.
        val fresh = game.copy(start = now - 1_000)
        assertEquals(LogRules.Tap.Start(IDLE, now), LogRules.tap(fresh, false, null, 6, now, 0, titleIsDetail = true))
        assertEquals(LogRules.Tap.Start(7, now), LogRules.tap(fresh, false, null, 7, now, 0, titleIsDetail = true))
    }
}
