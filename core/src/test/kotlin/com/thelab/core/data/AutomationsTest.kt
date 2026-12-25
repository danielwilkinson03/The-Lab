package com.thelab.core.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.OffsetDateTime

@RunWith(RobolectricTestRunner::class)
class AutomationsTest {
    private val store = LabStore(app)
    private val today = AT.toLocalDate()
    private val tidying = Automation("made-up-tidying", "Tidy up", "Made up for this test.")

    private fun <T> edit(block: Editor.() -> T): T = runBlocking { store.edit(block) }

    private fun changes(day: java.time.LocalDate = today) = runBlocking { store.read { automaticChanges(day, 50) } }

    private fun doIt(now: OffsetDateTime = AT, title: String = "Something", change: Editor.() -> Unit): Boolean = edit {
        setMode(tidying, AutoMode.DO_IT)
        doItself(tidying, title, "Because", now, change)
    }

    private fun targets(day: String, kcal: Long) = Targets(day(day), Nutrients.UNKNOWN.copy(energyCal = kcal * 1000), null, null)

    private fun kcalOn(day: String) = runBlocking { store.read { inForce(TARGETS, day(day)) } }!!.data.everyDay.energyCal!! / 1000

    @Test
    fun onlyDoesItselfWhatTheOwnerAllowed() {
        for (mode in listOf(null, AutoMode.ASK, AutoMode.OFF)) {
            assertFalse(edit { mode?.let { setMode(tidying, it) }; doItself(tidying, "Oats", "Because", AT) { add(FOOD_ENTRY, oats()) } })
        }
        assertEquals(0, runBlocking { store.read { all(FOOD_ENTRY).size } })
        assertTrue(edit { doWhenAsked(tidying, "Oats", "Because", AT) { add(FOOD_ENTRY, oats()) } })
        assertTrue(doIt { add(FOOD_ENTRY, QUICK_ADD) })
        assertEquals(listOf(false, true), changes().map { it.data.byItself }.sorted())
    }

    @Test
    fun aChoiceThatIsNoLongerOfferedDoesNotCount() {
        edit { setMode(tidying, AutoMode.DO_IT) }
        val careful = Automation(tidying.id, "Tidy up", "Never without a tap.", listOf(AutoMode.ASK, AutoMode.OFF))
        assertEquals(AutoMode.ASK, edit { modeOf(careful) })
        assertThrows(IllegalArgumentException::class.java) { edit { setMode(careful, AutoMode.DO_IT) } }
    }

    @Test
    fun doingNothingIsNotAChange() {
        val id = edit { add(FOOD_ENTRY, oats()) }
        assertFalse(doIt { change(FOOD_ENTRY, id, oats()) })
        assertFalse(doIt { delete(FOOD_ENTRY, add(FOOD_ENTRY, QUICK_ADD)) })
        assertEquals(emptyList<PastChange>(), changes())
    }

    @Test
    fun aFailedChangeIsNotListed() {
        runCatching { doIt { add(FOOD_ENTRY, oats()); error("the app stopped here") } }
        assertEquals(emptyList<PastChange>(), changes())
        assertEquals(0, runBlocking { store.read { all(FOOD_ENTRY).size } })
    }

    @Test
    fun undoPutsBackEverythingItTouched() {
        val (changed, deleted) = edit { add(FOOD_ENTRY, oats()) to add(FOOD_ENTRY, QUICK_ADD) }
        doIt {
            change(FOOD_ENTRY, changed, oats(name = "Halfway"))
            change(FOOD_ENTRY, changed, oats(name = "Other oats"))
            delete(FOOD_ENTRY, deleted)
            add(WEIGH_IN, WeighIn(today, AT, 80_000))
        }
        val change = changes().single()
        assertTrue(change.canUndo)
        assertTrue(edit { undoAutomatic(change.id, AT.plusHours(1)) })
        runBlocking {
            store.read {
                assertEquals(oats(), get(FOOD_ENTRY, changed)!!.data)
                assertEquals(QUICK_ADD, get(FOOD_ENTRY, deleted)!!.data)
                assertEquals(0, all(WEIGH_IN).size)
                assertEquals("the trend follows", 0, all(WEIGHT_TREND_DAY).size)
            }
        }
        assertEquals(AT.plusHours(1), changes().single().data.undoneAt)
        assertFalse("only once", edit { undoAutomatic(change.id, AT) })
    }

    @Test
    fun undoNeverOverwritesWhatTheOwnerDidSince() {
        val (first, second) = edit { add(FOOD_ENTRY, oats()) to add(FOOD_ENTRY, oats()) }
        doIt { for (id in listOf(first, second)) change(FOOD_ENTRY, id, oats(name = "By the app")) }
        edit { change(FOOD_ENTRY, second, oats(name = "By hand")) }
        val change = changes().single()
        assertFalse(change.canUndo)
        assertFalse(edit { undoAutomatic(change.id, AT) })
        assertEquals("not even half of it", listOf("By the app", "By hand"), edit { listOf(first, second).map { get(FOOD_ENTRY, it)!!.data.name } })
    }

    @Test
    fun undoingTargetsKeepsWhatPastDaysHad() {
        edit { addVersion(TARGETS, targets("2031-03-01", 2700)) }
        doIt { addVersion(TARGETS, targets("2031-04-05", 2800)) }
        val change = changes(day("2031-04-08")).single()
        assertTrue(edit { undoAutomatic(change.id, AT.plusDays(3)) })
        assertEquals(listOf(2700L, 2800L, 2800L, 2700L), listOf("2031-04-04", "2031-04-05", "2031-04-07", "2031-04-08").map(::kcalOn))
    }

    @Test
    fun severalChangesCanBeUndoneOneByOne() {
        edit { addVersion(TARGETS, targets("2031-03-01", 2700)) }
        doIt(title = "One") { addVersion(TARGETS, targets("2031-04-05", 2800)) }
        doIt(AT.plusHours(1), "Two") { addVersion(TARGETS, targets("2031-04-05", 2900)) }
        assertEquals(listOf("Two" to true, "One" to false), changes().map { it.data.title to it.canUndo })
        assertTrue(edit { undoAutomatic(changes(this).first().id, AT.plusHours(2)) })
        assertEquals(2800, kcalOn("2031-04-05"))
        assertTrue(edit { undoAutomatic(changes(this).last().id, AT.plusHours(3)) })
        assertEquals(2700, kcalOn("2031-04-05"))
    }

    private fun changes(reader: Reader) = reader.automaticChanges(today, 50)

    @Test
    fun aPlanIsTakenAwayOrBroughtBackUntilItStarts() {
        val dropped = edit {
            addVersion(TARGETS, targets("2031-03-01", 2700))
            addVersion(TARGETS, targets("2031-04-20", 2500))
        }
        doIt {
            cancelPlanned(TARGETS, dropped, today)
            addVersion(TARGETS, targets("2031-04-10", 3000))
        }
        assertEquals(3000, kcalOn("2031-04-30"))
        assertTrue(edit { undoAutomatic(changes(this).single().id, AT) })
        assertEquals(listOf(2700L, 2500L), listOf(kcalOn("2031-04-19"), kcalOn("2031-04-20")))
    }

    @Test
    fun aPlanThatWouldHaveStartedStaysGone() {
        val dropped = edit { addVersion(TARGETS, targets("2031-03-01", 2700)); addVersion(TARGETS, targets("2031-04-06", 2500)) }
        doIt { cancelPlanned(TARGETS, dropped, today) }
        assertTrue(changes().single().canUndo)
        assertFalse(changes(day("2031-04-06")).single().canUndo)
    }

    @Test
    fun undoingOneHabitLeavesTheOthersAlone() {
        fun habit(id: String, times: Int) = Habit(today.minusDays(9), id, "Habit $id", null, times)
        edit { saveHabit(habit("made-up-1", 3)); saveHabit(habit("made-up-2", 5)) }
        doIt { saveHabit(habit("made-up-1", 2).copy(effectiveFrom = today)) }
        edit { saveHabit(habit("made-up-2", 6).copy(effectiveFrom = today)) }
        assertTrue(edit { undoAutomatic(changes(this).single().id, AT) })
        val now = edit { all(HABIT).associate { it.data.habitId to it.data.timesAWeek } }
        assertEquals(mapOf("made-up-1" to 3, "made-up-2" to 6), now)
    }

    @Test
    fun theFirstVersionOfSomethingCannotBeUndoneOnceItStarted() {
        doIt { addVersion(TARGETS, targets("2031-04-05", 2800)) }
        assertNull(changes().single().data.touched.single().before)
        assertFalse(changes().single().canUndo)
    }

    @Test
    fun oneAutomationCanLookBackAtItsOwn() {
        val other = Automation("made-up-tidying-2", "Other", "Made up.")
        doIt { add(FOOD_ENTRY, oats()) }
        edit { doWhenAsked(other, "Other", "Because", AT) { add(FOOD_ENTRY, oats()) } }
        assertEquals(listOf("Something"), edit { automaticChanges(today, 50, tidying) }.map { it.data.title })
    }

    @Test
    fun aRestoredChangeCanStillBeUndone() = runBlocking {
        val id = store.edit { add(FOOD_ENTRY, oats()) }
        doIt { change(FOOD_ENTRY, id, oats(name = "By the app")) }
        val backup = store.read { Backup(AT, rev, everything()) }
        app.deleteDatabase("the-lab.db")
        val restored = LabStore(app)
        restored.restoreBackup(backup)
        assertTrue(restored.edit { undoAutomatic(automaticChanges(today, 1).single().id, AT) })
        assertEquals("Rolled oats", restored.read { get(FOOD_ENTRY, id) }!!.data.name)
    }
}
