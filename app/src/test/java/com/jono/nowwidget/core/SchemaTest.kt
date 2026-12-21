package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real proof is tools/test_migration.py (it runs this SQL in SQLite); these are shape checks. */
class SchemaTest {
    @Test
    fun oneStatementPerString() {
        (Schema.create() + Schema.upgradeFrom1() + Schema.upgradeFrom2() + Schema.upgradeFrom3() + Schema.upgradeFrom4() + Schema.upgradeFrom5() + Schema.upgradeFrom6() + Schema.upgradeFrom7() + Schema.upgradeFrom8() + Schema.upgradeFrom9()).forEach { s ->
            assertFalse(s, s.contains(";"))
            assertTrue(s, s.startsWith("CREATE") || s.startsWith("INSERT") || s.startsWith("ALTER"))
        }
    }

    @Test
    fun bothPathsMakeTheSameNewTables() {
        assertEquals(Schema.NEW_IN_V2, Schema.create().filter { it in Schema.NEW_IN_V2 })
        assertEquals(Schema.NEW_IN_V2, Schema.upgradeFrom1().take(Schema.NEW_IN_V2.size))
        assertEquals(Schema.NEW_IN_V3, Schema.create().filter { it in Schema.NEW_IN_V3 })
        assertEquals(Schema.NEW_IN_V3, Schema.upgradeFrom2())
        assertEquals(Schema.NEW_IN_V4, Schema.create().filter { it in Schema.NEW_IN_V4 })
        assertEquals(Schema.NEW_IN_V4, Schema.upgradeFrom3())
        assertEquals(listOf("ALTER TABLE entry ADD COLUMN title TEXT"), Schema.NEW_IN_V4)
        assertEquals(Schema.NEW_IN_V5, Schema.create().filter { it in Schema.NEW_IN_V5 })
        assertEquals(Schema.NEW_IN_V5, Schema.upgradeFrom4())
        assertEquals(Schema.NEW_IN_V6, Schema.create().filter { it in Schema.NEW_IN_V6 })
        assertEquals(Schema.NEW_IN_V6, Schema.upgradeFrom5())
        assertEquals(Schema.NEW_IN_V7, Schema.create().filter { it in Schema.NEW_IN_V7 })
        assertEquals(Schema.NEW_IN_V7 + Schema.SEED_TRACKERS, Schema.upgradeFrom6())
        assertEquals(Schema.SEED_TRACKERS, Schema.create().filter { it in Schema.SEED_TRACKERS })
        assertEquals(Schema.SEED_TRACKERS_V8, Schema.upgradeFrom7())
        assertEquals(Schema.SEED_TRACKERS_V8, Schema.create().takeLast(Schema.SEED_TRACKERS_V8.size))
        assertEquals(Schema.NEW_IN_V9, Schema.create().filter { it in Schema.NEW_IN_V9 })
        assertEquals(Schema.NEW_IN_V9, Schema.upgradeFrom8())
        assertEquals(Schema.NEW_IN_V10, Schema.create().filter { it in Schema.NEW_IN_V10 })
        assertEquals(Schema.NEW_IN_V10, Schema.upgradeFrom9())
        assertEquals("ALTER TABLE entry ADD COLUMN plan TEXT", Schema.NEW_IN_V10[0])
        assertEquals(10, Schema.VERSION)
    }

    @Test
    fun upgradeNeverDropsOrRewritesOldData() {
        (Schema.upgradeFrom1() + Schema.upgradeFrom2() + Schema.upgradeFrom3() + Schema.upgradeFrom4() + Schema.upgradeFrom5() + Schema.upgradeFrom6() + Schema.upgradeFrom7() + Schema.upgradeFrom8() + Schema.upgradeFrom9()).forEach { s ->
            val u = s.uppercase()
            assertFalse(s, u.startsWith("DROP") || u.startsWith("DELETE") || u.startsWith("UPDATE"))
            assertFalse(s, u.startsWith("INSERT INTO PERSON") || u.startsWith("INSERT INTO ENTRY "))
        }
    }

    @Test
    fun v9IsOneNewTableAndSeedsNoParents() {
        assertEquals(1, Schema.NEW_IN_V9.size)
        assertTrue(Schema.NEW_IN_V9[0].startsWith("CREATE TABLE activity_parent "))
        assertTrue(Schema.NEW_IN_V9[0].contains("PRIMARY KEY (child_id, parent_id)"))
        assertFalse((Schema.create() + Schema.upgradeFrom8()).any { it.contains("INSERT INTO activity_parent") })
    }

    @Test
    fun v8PresetsAreAddedOnceAndAfterTheOthers() {
        assertEquals(4, Schema.SEED_TRACKERS_V8.size)
        listOf("water", "caffeine", "meds", "weight").zip(Schema.SEED_TRACKERS_V8).forEach { (preset, s) ->
            assertTrue(s, s.contains("'$preset' WHERE NOT EXISTS (SELECT 1 FROM tracker WHERE preset = '$preset'"))
            assertTrue(s, s.contains("(SELECT COALESCE(MAX(pos), -1) + 1 FROM tracker), 0, '$preset'"))
        }
    }
}
