package com.thelab.core.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Opens made-up data exactly as each version of the app saved it: `saved-data/version-N.sql`.
 * If a test here fails after a change to saved data, follow docs/SAVED_DATA.md. Never edit an old file to fit.
 */
@RunWith(RobolectricTestRunner::class)
class OlderVersionsTest {
    private fun dataFrom(version: Int): LabStore {
        app.deleteDatabase("the-lab.db")
        val file = app.getDatabasePath("the-lab.db").also { it.parentFile!!.mkdirs() }
        val sql = javaClass.getResource("/saved-data/version-$version.sql")
        assertNotNull("saved-data/version-$version.sql is missing", sql)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            sql!!.readText().split(";\n").filter { it.isNotBlank() }.forEach(db::execSQL)
            db.version = version
        }
        return LabStore(app)
    }

    @Test
    fun everythingEverSavedCanStillBeRead() = runBlocking {
        val saved = mapOf(1 to 11, 2 to 11, 3 to 14, 4 to 20, 5 to 23, 6 to 23, 7 to 23, 8 to 24, 9 to 25, 10 to 27, 11 to 29, 12 to 30, 13 to 31, 14 to 31, 15 to 32, 16 to 32, 17 to 32, 18 to 33, 19 to 34, 20 to 34, 21 to 35, 22 to 37, 23 to 38, 24 to 39, 25 to 41, 26 to 43, 27 to 47)
        for (version in 1..DATA_VERSION) {
            val records = dataFrom(version).read { everything() }
            assertEquals("version $version", saved[version], records.size)
            for (record in records.filter { it.json != null }) kindOf(record).savedAgain(record.json!!)
        }
    }

    @Test
    fun versionOneKeepsItsNumbers() = runBlocking {
        val food = dataFrom(1).read { all(FOOD_ENTRY) }.map { it.data }
        assertEquals(listOf(oats(), QUICK_ADD), food)
    }

    @Test
    fun versionTwoRemembersWhichFoodItWas() = runBlocking {
        val food = dataFrom(2).read { all(FOOD_ENTRY) }.map { it.data }
        assertEquals(listOf(oats().copy(foodId = "made-up-oats"), QUICK_ADD), food)
    }

    /** The version before habits could count. */
    @Test
    fun versionEightKeepsItsHabitsAndTicks() = runBlocking {
        val store = dataFrom(8)
        val today = day("2031-04-05")
        val (stretch, protein) = store.read { habits(today) }
        assertEquals(listOf(null, null), listOf(stretch, protein).map { it.habit.goal })
        assertEquals(setOf(day("2031-04-03")), stretch.done)
        store.edit { saveHabit(stretch.habit.copy(effectiveFrom = today, goal = HabitGoal(3, null))) }
        assertEquals("counting from today on leaves the old tick", setOf(day("2031-04-03")), store.read { habit("made-up-habit-1", today) }!!.done)
    }

    /** Fails when saved data changed shape without a new [DATA_VERSION], which could make real data unreadable. */
    @Test
    fun theNewestFileIsWhatTheAppSavesToday() = runBlocking {
        val old = dataFrom(DATA_VERSION)
        assertEquals(KINDS.map { it.name }.toSet(), old.read { everything() }.map { it.kind }.toSet())
        for (record in old.read { everything() }.filter { it.json != null }) {
            assertEquals(record.json, kindOf(record).savedAgain(record.json!!).toString())
        }
        val oldTables = old.tables()
        app.deleteDatabase("the-lab.db")
        assertEquals(LabStore(app).tables(), oldTables)
    }

    private suspend fun LabStore.tables(): Set<String> {
        read { rev }
        return SQLiteDatabase.openDatabase(app.getDatabasePath("the-lab.db"), SQLiteDatabase.OpenParams.Builder().build()).use { db ->
            db.rawQuery("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL AND name != 'android_metadata'", null).use {
                buildSet { while (it.moveToNext()) add(it.getString(0).replace(Regex("\\s+"), " ")) }
            }
        }
    }
}
