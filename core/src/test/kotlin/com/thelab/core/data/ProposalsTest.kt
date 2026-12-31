package com.thelab.core.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime

/** Nothing may change without Approve, and approving may only ever add. */
@RunWith(RobolectricTestRunner::class)
class ProposalsTest {
    private val store = LabStore(app)
    private val today = AT.toLocalDate()

    @Before
    fun fill() {
        runBlocking { store.restoreBackup(madeUpData()) }
    }

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }

    /** Everything saved except the proposals themselves. */
    private fun history() = read { everything() }.filter { it.kind != "proposal" }

    private fun targetsRev() = read { inForce(TARGETS, today) }!!.rev

    /** The relay's tests check that it sends exactly this file. */
    private val fromRelay = fixture("proposals.json").jsonObject
    private val burrito = fromRelay.getValue("proposals").jsonArray[0].jsonObject.getValue("change").toString()
    private val lighter = fromRelay.getValue("proposals").jsonArray[1].jsonObject.getValue("change").toString()

    private val chili = fromRelay.getValue("proposals").jsonArray[4].jsonObject.getValue("change").toString()

    private val breakfast = fromRelay.getValue("proposals").jsonArray.last().jsonObject.getValue("change").toString()

    private val twoDays = fromRelay.getValue("proposals").jsonArray[3].jsonObject.getValue("change").toString()

    private fun change(id: String) =
        fromRelay.getValue("proposals").jsonArray.map { it.jsonObject }.single { it.text("id") == "made-up-proposal-$id" }.getValue("change").toString()

    private fun sent(id: String, type: String, change: String, baseRev: Long? = null, at: String = "2031-04-05T09:00:00-05:00") =
        """{"id":"$id","type":"$type","change":$change,"reason":"Made-up reason","base_rev":$baseRev,"at":"$at"}"""

    private fun answerWith(vararg proposals: String) =
        Json.parseToJsonElement("""{"proposals":[${proposals.joinToString()}]}""").jsonObject

    private fun receive(vararg proposals: String) = runBlocking { store.receiveProposals(answerWith(*proposals), AT) }

    private fun JsonObject.answers() = getValue("answers").jsonArray.map { it.jsonObject }.associate { it.text("id") to it.text("status") }

    private fun sql(text: String) = SQLiteDatabase
        .openDatabase(app.getDatabasePath("the-lab.db"), SQLiteDatabase.OpenParams.Builder().build()).use { it.execSQL(text) }

    private fun status(id: String) = read { get(PROPOSAL, id) }!!.data.status

    @Test
    fun aProposalChangesNothingUntilApproved() = runBlocking {
        val before = history()
        assertNull(receive(sent("food-0001", "food_entry", burrito), sent("goal-0001", "targets", lighter, targetsRev())))
        assertEquals(listOf("food-0001", "goal-0001"), read { waitingProposals(AT) }.map { it.id })
        assertEquals(before, history())
        store.reject("food-0001", AT)
        store.reject("goal-0001", AT.plusMinutes(1))
        assertEquals(before, history())
        assertEquals(Proposal.Status.REJECTED, status("food-0001"))
        assertEquals(listOf(null, "Made-up burrito"), read { earlierProposals(AT, 20) }.map { it.name })
        assertFalse("a rejected one can't be approved later", store.approve("food-0001", AT))
        assertEquals(before, history())
    }

    @Test
    fun approvingFoodAddsOneEntryAndTouchesNoOther() = runBlocking {
        // Calories burned are the app's own estimate, which follows the food log.
        val logged = { history().filter { it.kind !in ESTIMATES } }
        val before = logged()
        receive(sent("food-0001", "food_entry", burrito))
        val change = read { waitingProposals(AT) }.single().change as ProposedChange.AddFood
        assertEquals(read { foodDays(day("2031-04-04"), day("2031-04-04")) }.single(), change.dayNow)

        val taps = List(5) { async { store.approve("food-0001", AT) } }.awaitAll()
        assertEquals(1, taps.count { it })
        assertEquals(before, logged().filter { it.id != "proposal-food-0001" })
        val added = read { get(FOOD_ENTRY, "proposal-food-0001") }!!
        assertEquals(change.entry, added.data)
        assertEquals("on the day it was eaten, not the day it was approved", day("2031-04-04"), added.data.day)
        assertEquals("saved together", added.rev, read { get(PROPOSAL, "food-0001") }!!.rev)
    }

    @Test
    fun approvingAMealAddsEachFoodOnceInOneSave() = runBlocking {
        val logged = { history().filter { it.kind !in ESTIMATES } }
        val before = logged()
        receive(sent("meal-0001", "meal", breakfast), sent("meal-0002", "meal", breakfast))
        assertEquals("nothing changes before yes", before, logged())
        val change = read { waitingProposals(AT) }.first().change as ProposedChange.AddMeal
        assertEquals(listOf("Eggs, scrambled", "Toast", "Butter", "Protein shake"), change.entries.map { it.name })
        assertEquals(read { foodDays(day("2031-04-05"), day("2031-04-05")) }.single(), change.dayNow)

        assertEquals(1, List(5) { async { store.approve("meal-0001", AT) } }.awaitAll().count { it })
        val ids = List(4) { "proposal-meal-0001-$it" }
        assertEquals(before, logged().filter { it.id !in ids })
        val added = read { ids.map { get(FOOD_ENTRY, it)!! } }
        assertEquals(change.entries, added.map { it.data })
        assertEquals("saved together", setOf(read { get(PROPOSAL, "meal-0001") }!!.rev), added.map { it.rev }.toSet())

        store.reject("meal-0002", AT)
        assertEquals(before.size + 4, logged().size)
        val earlier = read { earlierProposals(AT, 20) }
        assertEquals(setOf("Eggs, scrambled, Toast, Butter, Protein shake" to ProposalSubject.MEAL), earlier.map { it.name to it.subject }.toSet())
    }

    @Test
    fun anInterruptedMealLeavesNoneOfItsFoods() = runBlocking {
        receive(sent("meal-0001", "meal", breakfast))
        val before = read { everything() }
        sql("CREATE TRIGGER stop BEFORE INSERT ON records WHEN NEW.id = 'proposal-meal-0001-2' BEGIN SELECT RAISE(ABORT, 'stopped'); END")
        assertTrue(runCatching { store.approve("meal-0001", AT) }.isFailure)
        assertEquals(before, read { everything() })
        sql("DROP TRIGGER stop")
        assertTrue(store.approve("meal-0001", AT))
    }

    @Test
    fun approvingARecipeAddsItOnceAndLogsNothing() = runBlocking {
        val before = history()
        receive(sent("dish-0001", "recipe", chili), sent("dish-0002", "recipe", chili.replace("turkey chili", "TURKEY chili")))
        assertEquals("nothing changes before yes", before, history())
        val change = read { waitingProposals(AT) }.first().change as ProposedChange.AddRecipe
        assertFalse(change.nameTaken)
        // The relay's test has the same dish: 326 kcal and 31.1 g protein in each of four servings.
        assertEquals(Nutrients(1_302_900, 124_440, 110_500, 40_050, null), change.recipe.total)
        assertEquals("a third of the weight each, without rounding", 14_900L, change.recipe.ingredients[1].used.energyCal)

        assertEquals(1, List(5) { async { store.approve("dish-0001", AT) } }.awaitAll().count { it })
        assertEquals("only the recipe is new", before, history().filter { it.id != "proposal-dish-0001" })
        assertEquals(change.recipe, read { get(RECIPE, "proposal-dish-0001") }!!.data)
        assertTrue("the owner is told of a second one", (read { waitingProposals(AT) }.single().change as ProposedChange.AddRecipe).nameTaken)
        store.reject("dish-0002", AT)
        assertEquals(before.size + 1, history().size)
        val earlier = read { earlierProposals(AT, 20) }
        assertEquals(setOf("Made-up turkey chili", "Made-up TURKEY chili"), earlier.map { it.name }.toSet())
        assertTrue(earlier.all { it.subject == ProposalSubject.RECIPE })
    }

    /** In local time it is the evening before, so the day of the dinner is tomorrow. */
    @Test
    fun aPlannedDinnerIsPlannedOnceAndNotEaten() = runBlocking {
        store.edit { add(PLANNED_FOOD, oats(name = "Planned before").copy(day = day("2031-04-06"), at = OffsetDateTime.parse("2031-04-06T08:00:00+02:00"))) }
        val before = history()
        receive(sent("plan-0001", "planned_meal", change("dinner")), sent("plan-0002", "planned_meal", change("dinner")))
        assertEquals("nothing changes before yes", before, history())
        val change = read { waitingProposals(AT) }.first().change as ProposedChange.PlanMeal
        assertEquals(listOf("Salmon, baked", "Rice, cooked"), change.entries.map { it.name })
        assertEquals(listOf("Planned before"), change.plannedAlready.map { it.name })

        assertEquals(1, List(5) { async { store.approve("plan-0001", AT) } }.awaitAll().count { it })
        val ids = List(2) { "proposal-plan-0001-$it" }
        assertEquals(change.entries, read { ids.map { get(PLANNED_FOOD, it)!!.data } })
        assertEquals(ids.toSet(), foodAddedBy("plan-0001", change).keys)
        assertEquals("only the plan is new, and nothing was eaten", before, history().filter { it.id !in ids })

        val dayAfter = AT.plusDays(2)
        assertEquals(ProposedChange.OutOfDate(ProposalSubject.PLAN), read { waitingProposals(dayAfter) }.single().change)
        assertFalse(store.approve("plan-0002", dayAfter))
        assertEquals("Salmon, baked, Rice, cooked", read { earlierProposals(AT, 20) }.single().name)
    }

    @Test
    fun waterIsAddedOnceAndNeverCountsAsFood() = runBlocking {
        val before = history()
        receive(sent("sips-0001", "water_entry", change("water")))
        val change = read { waitingProposals(AT) }.single().change as ProposedChange.AddWater
        assertEquals("nothing changes before yes", before, history())
        assertEquals(499_793L, change.entry.volumeUl)
        assertEquals(1, List(5) { async { store.approve("sips-0001", AT) } }.awaitAll().count { it })
        assertEquals(change.entry, read { get(WATER_ENTRY, waterAddedBy("sips-0001")) }!!.data)
        assertEquals(before, history().filter { it.id != waterAddedBy("sips-0001") })
        assertEquals(499_793L, read { waterDays(change.entry.day, change.entry.day) }.single().totalUl)
    }

    @Test
    fun aWaterGoalStartsTodayAndOnlyFitsTheOneItWasBasedOn() = runBlocking {
        val before = history()
        receive(sent("goal-0001", "water_goal", change("water-goal")), sent("goal-0002", "water_goal", """{"volume_ul":null}"""))
        val change = read { waitingProposals(AT) }.first().change as ProposedChange.SetWaterGoal
        assertNull(change.nowUl)
        assertEquals(before, history())
        assertTrue(store.approve("goal-0001", AT))
        val now = read { inForce(WATER_GOAL, today) }!!
        assertEquals(WaterGoal(today, 2_365_882), now.data)
        assertNull("days before keep having none", read { inForce(WATER_GOAL, today.minusDays(1)) })
        assertEquals("there is a goal now", ProposedChange.OutOfDate(ProposalSubject.WATER_GOAL), read { waitingProposals(AT) }.single().change)
        assertFalse(store.approve("goal-0002", AT))

        receive(sent("goal-0003", "water_goal", """{"volume_ul":null}""", now.rev))
        assertTrue(store.approve("goal-0003", AT))
        assertNull(read { inForce(WATER_GOAL, today) }?.data?.volumeUl)
    }

    @Test
    fun anInterruptedApprovalLeavesNothingBehind() = runBlocking {
        receive(sent("food-0001", "food_entry", burrito))
        val before = read { everything() }
        // Ends the save after the entry was added, just before the proposal is marked.
        sql("CREATE TRIGGER stop BEFORE INSERT ON records WHEN NEW.kind = 'proposal' BEGIN SELECT RAISE(ABORT, 'stopped'); END")
        assertTrue(runCatching { store.approve("food-0001", AT) }.isFailure)
        assertEquals(before, read { everything() })
        sql("DROP TRIGGER stop")
        assertTrue(store.approve("food-0001", AT))
        assertEquals(1, history().count { it.id == "proposal-food-0001" })
    }

    @Test
    fun theSameProposalArrivingAgainAddsNothingAndRepeatsTheAnswer() = runBlocking {
        val food = sent("food-0001", "food_entry", burrito)
        receive(food)
        val before = read { rev }
        assertNull("nothing to say while it waits", receive(food))
        assertEquals(before, read { rev })
        store.approve("food-0001", AT)
        val after = read { everything() }
        repeat(2) {
            val reply = receive(food)!!
            assertEquals("""{"answers":[{"id":"food-0001","status":"approved","decided_at":"2031-04-05T12:30:00-05:00"}]}""", reply.toString())
        }
        assertEquals(after, read { everything() })
    }

    @Test
    fun approvedTargetsStartTodayAndPastDaysKeepTheirs() = runBlocking {
        val planned = Targets(day("2031-05-01"), Nutrients.UNKNOWN.copy(energyCal = 2_000_000), null, null)
        store.edit { addVersion(TARGETS, planned) }
        val past = { read { today.minusDays(40).daysThrough(today.minusDays(1)).map { inForce(TARGETS, it) } } }
        val (before, pastBefore) = history() to past()
        val old = read { inForce(TARGETS, today) }!!
        receive(sent("goal-0001", "targets", lighter, old.rev))

        val change = read { waitingProposals(AT) }.single().change as ProposedChange.SetTargets
        assertEquals(old.data, change.now)
        assertEquals(planned, change.planned)
        assertTrue(store.approve("goal-0001", AT))
        assertEquals(change.targets, read { inForce(TARGETS, today) }!!.data)
        assertEquals(today, change.targets.effectiveFrom)
        assertEquals(pastBefore, past())
        assertEquals(planned, read { inForce(TARGETS, day("2031-05-01")) }!!.data)
        assertTrue("every older version is untouched", history().containsAll(before))
    }

    @Test
    fun targetsThatChangedSinceAreNotReplaced() = runBlocking {
        receive(sent("goal-0001", "targets", lighter, targetsRev()), sent("goal-0002", "targets", lighter, targetsRev()))
        assertTrue(store.approve("goal-0001", AT))
        val before = history()
        assertEquals(ProposedChange.OutOfDate(ProposalSubject.TARGETS), read { waitingProposals(AT) }.single().change)
        assertFalse(store.approve("goal-0002", AT))
        assertEquals(before, history())
        assertEquals(Proposal.Status.WAITING, status("goal-0002"))
        store.reject("goal-0002", AT)
        assertEquals("removed, but not turned down", Proposal.Status.EXPIRED, status("goal-0002"))
    }

    private fun habit(habitId: String?, name: String, times: Int = 3) =
        """{"habit_id":${habitId?.let { "\"$it\"" }},"name":"$name","weekdays":null,"times_a_week":$times,"auto":null,"paused":false}"""

    @Test
    fun aNewHabitIsMadeOnceAndStartsToday() = runBlocking {
        val before = history()
        receive(sent("habit-0001", "habit", habit(null, "Evening walk")), sent("habit-0002", "habit", habit(null, "evening WALK")))
        assertEquals(before, history())
        val change = read { waitingProposals(AT) }.first().change as ProposedChange.SetHabit
        assertNull(change.now)
        assertEquals(1, List(3) { async { store.approve("habit-0001", AT) } }.awaitAll().count { it })
        val made = read { habits(today) }.single()
        assertEquals(change.habit, made.habit)
        assertEquals(today, made.habit.effectiveFrom)
        assertTrue(history().containsAll(before))
        assertEquals("the name is taken now", ProposedChange.OutOfDate(ProposalSubject.HABIT), read { waitingProposals(AT) }.single().change)
        assertFalse(store.approve("habit-0002", AT))
        assertEquals("Evening walk", read { earlierProposals(AT, 20) }.single().name)
    }

    @Test
    fun changingAHabitKeepsItsHistoryAndOnlyFitsOnce() = runBlocking {
        val old = Habit(today.minusDays(10), "made-up-walk", "Walk", null, 5)
        store.edit { saveHabit(old); setHabitDone(old.habitId, today.minusDays(3), true) }
        val rev = read { all(HABIT) }.single().rev
        receive(sent("habit-0001", "habit", habit(old.habitId, "Walk", 2), rev), sent("habit-0002", "habit", habit(old.habitId, "Walk", 1), rev))
        val change = read { waitingProposals(AT) }.first().change as ProposedChange.SetHabit
        assertEquals(old, change.now)
        assertTrue(store.approve("habit-0001", AT))
        val now = read { habit(old.habitId, today) }!!
        assertEquals(listOf(old, old.copy(effectiveFrom = today, timesAWeek = 2)), now.versions)
        assertEquals(setOf(today.minusDays(3)), now.done)
        assertFalse("it changed since", store.approve("habit-0002", AT))
        assertEquals(2, read { all(HABIT) }.size)
    }

    private fun fillWithWorkouts() = runBlocking { store.restoreBackup(madeUpData(withWorkouts = true)) }

    private val later = OffsetDateTime.parse("2031-04-06T18:00:00+02:00")

    private val upperLower get() = read { programs(later.toLocalDate()).single { it.data.programId == "made-up-program" } }

    /** The program as Claude would send it back: the same, without the notes it never sees. */
    private fun asSent(program: Program, name: String = program.name, follow: Boolean = false, programId: String? = program.programId): String {
        val saved = PROGRAM.toJson(program)
        val routines = saved.getValue("routines").jsonArray.map { routine ->
            JsonObject(
                (routine.jsonObject - "note") + ("exercises" to JsonArray(routine.jsonObject.getValue("exercises").jsonArray.map { JsonObject(it.jsonObject - "note" - "plan_id") })),
            )
        }
        val id = programId?.let { "\"$it\"" }
        return """{"program_id":$id,"name":"$name","order":${saved["order"]},"cycle_weeks":${program.cycleWeeks},"week_now":null,"follow":$follow,"routines":${JsonArray(routines)}}"""
    }

    private fun receiveLater(vararg proposals: String) = runBlocking { store.receiveProposals(answerWith(*proposals), later) }

    private fun programChange(id: String) = read { waitingProposals(later) }.single { it.id == id }.change

    @Test
    fun aChangedProgramKeepsItsNotesAndEveryWorkout() = runBlocking {
        fillWithWorkouts()
        val (before, old) = history() to upperLower
        assertTrue("the made-up program has notes", old.data.routines.any { r -> r.note != null || r.exercises.any { it.note != null } })
        val shorter = old.data.copy(routines = old.data.routines.map { it.copy(exercises = it.exercises.take(2)) })
        receiveLater(sent("prog-0001", "program", asSent(shorter, "Short upper lower"), old.rev), sent("prog-0002", "program", asSent(shorter, "Second"), old.rev))
        assertEquals("nothing changes before yes", before, history())

        val change = programChange("prog-0001") as ProposedChange.SetProgram
        assertEquals(old.data, change.now)
        assertFalse(change.follow)
        assertEquals(1, List(5) { async { store.approve("prog-0001", later) } }.awaitAll().count { it })
        assertEquals(shorter.copy(name = "Short upper lower", effectiveFrom = later.toLocalDate()).tidy(), upperLower.data)
        assertTrue("workouts and older versions are untouched", history().containsAll(before))
        assertEquals("one new version and nothing else", before.size + 1, history().size)
        assertEquals("the program it was based on is gone", ProposedChange.OutOfDate(ProposalSubject.PROGRAM), programChange("prog-0002"))
        assertFalse(store.approve("prog-0002", later))
        assertEquals("Short upper lower", read { earlierProposals(later, 20) }.single().name)
    }

    @Test
    fun aNewProgramIsMadeOnceAndFollowedOnlyWhenAsked() = runBlocking {
        fillWithWorkouts()
        val before = history()
        val text = asSent(upperLower.data, "Copy", programId = null)
        receiveLater(sent("prog-0001", "program", text), sent("prog-0002", "program", text.replace("\"follow\":false", "\"follow\":true")))
        assertNull((programChange("prog-0001") as ProposedChange.SetProgram).now)
        assertTrue(store.approve("prog-0001", later))
        assertEquals("made-up-program", read { activeProgram(later.toLocalDate()) }!!.data.programId)

        val change = programChange("prog-0002") as ProposedChange.SetProgram
        assertTrue(change.follow)
        assertEquals("made-up-program", change.following?.programId)
        assertTrue(store.approve("prog-0002", later))
        assertFalse(store.approve("prog-0002", later))
        assertEquals("proposal-prog-0002", read { activeProgram(later.toLocalDate()) }!!.data.programId)
        assertTrue(history().containsAll(before))
        assertEquals("two programs and one switch", before.size + 3, history().size)
    }

    @Test
    fun rejectingAProgramChangesNothing() = runBlocking {
        fillWithWorkouts()
        val before = history()
        receiveLater(sent("prog-0001", "program", asSent(upperLower.data, "Other name"), upperLower.rev))
        store.reject("prog-0001", later)
        assertEquals(before, history())
        assertFalse(store.approve("prog-0001", later))
        assertEquals(before, history())
    }

    @Test
    fun aCycleGoesOnCountingUnlessClaudeSetsTheWeek() = runBlocking {
        fillWithWorkouts()
        val today = later.toLocalDate()
        val fixed = read { programs(today).single { it.data.programId == "made-up-program-fixed" } }
        val same = asSent(fixed.data, "Renamed")
        receiveLater(
            sent("prog-0001", "program", same, fixed.rev),
            sent("prog-0002", "program", same.replace("\"week_now\":null", "\"week_now\":2"), fixed.rev),
            sent("prog-0003", "program", same.replace("\"week_now\":null", "\"week_now\":3"), fixed.rev),
        )
        val start = read { preferences() }.weekStartsOn
        fun week(id: String) = (programChange(id) as ProposedChange.SetProgram).program.weekOn(today, start, Standstill.NONE)
        assertEquals(fixed.data.weekOn(today, start, Standstill.NONE), week("prog-0001"))
        assertEquals(2, week("prog-0002"))
        assertNull("there is no week 3", read { get(PROPOSAL, "prog-0003") })
    }

    @Test
    fun proposalsExpireAfterFourteenDays() = runBlocking {
        val before = history()
        receive(sent("food-0001", "food_entry", burrito, at = "2031-04-05T12:30:00-05:00"))
        assertEquals(1, read { waitingProposals(AT.plusDays(14).minusSeconds(1)) }.size)
        val late = AT.plusDays(14)
        assertEquals(0, read { waitingProposals(late) }.size)
        assertEquals(Proposal.Status.EXPIRED, read { earlierProposals(late, 20) }.single().status)
        assertFalse(store.approve("food-0001", late))
        val reply = store.receiveProposals(answerWith(sent("food-0001", "food_entry", burrito), sent("food-0002", "food_entry", burrito)), late)!!
        assertEquals(mapOf("food-0001" to "expired", "food-0002" to "expired"), reply.answers())
        assertEquals(before, history())
    }

    @Test
    fun anApprovalNobodyHeardAboutIsStillReportedAfterTheDeadline() = runBlocking {
        val food = sent("food-0001", "food_entry", burrito)
        receive(food)
        store.approve("food-0001", AT.plusDays(13))
        assertEquals("approved", store.receiveProposals(answerWith(food), AT.plusDays(30))!!.answers()["food-0001"])
    }

    @Test
    fun whatTheAppCannotUseIsSkippedWithoutBlockingTheRest() {
        val reply = receive(
            sent("later-0001", "routine", "{}"),
            sent("food-bad-1", "food_entry", burrito.replace("520500", "-1")),
            sent("food-bad-2", "food_entry", "{\"name\":\"No numbers\"}"),
            sent("goal-bad-1", "targets", lighter.replace("\"training_day\":null", "\"training_day\":null,\"extra\":1"), targetsRev()),
            "{\"id\":\"no-fields\"}",
            sent("habit-bad-1", "habit", habit(null, "Walk", 9)),
            sent("habit-bad-2", "habit", habit("made-up-walk", "Walk")),
            sent("food-bad-3", "food_entry", burrito.replace("2031-04-04", "2031-02-30")),
            sent("food-bad-4", "food_entry", burrito, at = "2031-02-30T09:00:00-05:00"),
            sent("food-bad-5", "food_entry", burrito, at = "1931-02-20T09:00:00-05:00"),
            sent("bad id", "food_entry", burrito),
            sent("prog-bad-1", "program", twoDays, 5),
            sent("prog-bad-2", "program", twoDays.replace("\"reps_min\":10", "\"reps_min\":-1")),
            sent("prog-bad-3", "program", twoDays.replace("\"follow\":true", "\"follow\":true,\"note\":\"x\"")),
            sent("dish-bad-1", "recipe", chili.replace("\"servings\":4", "\"servings\":0")),
            sent("dish-bad-2", "recipe", chili.replace("\"per\":250", "\"per\":0")),
            sent("dish-bad-3", "recipe", chili.replace("\"name\":\"Garlic\"", "\"name\":\"Garlic\",\"note\":\"x\"")),
            sent("meal-bad-1", "meal", "{\"foods\":[]}"),
            sent("meal-bad-2", "meal", breakfast.replace("\"day\":\"2031-04-05\",\"at\":\"2031-04-05T08:10:00+02:00\",\"name\":\"Butter\"", "\"day\":\"2031-04-04\",\"at\":\"2031-04-05T08:10:00+02:00\",\"name\":\"Butter\"")),
            sent("meal-bad-3", "meal", breakfast.replace("160000", "-160000")),
            sent("plan-bad-1", "planned_meal", "{\"foods\":[]}"),
            sent("plan-bad-2", "planned_meal", change("dinner").replace("350000", "-350000")),
            sent("sips-bad-1", "water_entry", change("water").replace("499793", "0")),
            sent("sips-bad-2", "water_goal", """{"volume_ul":-1}"""),
            sent("food-good-1", "food_entry", burrito),
        )
        assertNull(reply)
        assertEquals(listOf("food-good-1"), read { all(PROPOSAL) }.map { it.id })
    }

    @Test
    fun aRestoreThatRenumbersTargetsKeepsTheirProposalUsable() = runBlocking {
        // Something deleted before the targets were saved, and brought back by the restore, numbers everything after it again.
        val gone = store.edit { add(FOOD_ENTRY, oats(name = "Deleted later")) }
        val backup = ByteArrayOutputStream()
        store.saveBackup(AT, { backup }, { backup.toByteArray().inputStream() })
        store.edit { addVersion(TARGETS, Targets(today, Nutrients.UNKNOWN.copy(energyCal = 2_700_000), null, null)) }
        store.edit { delete(FOOD_ENTRY, gone) }
        val before = targetsRev()
        receive(sent("goal-0001", "targets", lighter, before))
        store.restoreBackup(openBackup { backup.toByteArray().inputStream() }, bringBackDeleted = true)
        assertTrue("numbered again", targetsRev() != before)
        assertTrue(store.approve("goal-0001", AT))
        assertEquals(2_600_000L, read { inForce(TARGETS, today) }!!.data.everyDay.energyCal)
    }

    @Test
    fun answersSurviveABackupAndRestore() = runBlocking {
        val food = sent("food-0001", "food_entry", burrito)
        receive(food)
        val waiting = ByteArrayOutputStream()
        store.saveBackup(AT, { waiting }, { waiting.toByteArray().inputStream() })
        store.approve("food-0001", AT)
        val after = read { everything() }
        store.restoreBackup(openBackup { waiting.toByteArray().inputStream() })
        assertEquals("an older backup can't make it wait again", after, read { everything() })
    }
}
