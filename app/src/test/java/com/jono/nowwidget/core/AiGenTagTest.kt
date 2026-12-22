package com.jono.nowwidget.core

import org.junit.Assert.assertTrue
import org.junit.Test

class AiGenTagTest {
    @Test
    fun olderUntaggedNotesAreStillOurs() {
        assertTrue("#log-now" in ObsidianDay.OWN_FIRST_LINES)
        assertTrue(ObsidianDay.FIRST_LINE in ObsidianDay.OWN_FIRST_LINES)
        assertTrue(ObsidianDay.FIRST_LINE.contains("#ai-gen") && WeekNote.FIRST_LINE.contains("#ai-gen"))
    }
}
