package com.thelab.app.macrofactor

import android.app.Application
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.Nutrients
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeighIn
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.doneSets
import com.thelab.workouts.library.ExerciseLibrary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImportPlanTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val zone = ZoneId.of("America/Chicago")
    private val library = runBlocking { store.read { ExerciseLibrary.of(app).all(this, DAY) } }
    private val names = ExerciseNames(library)

    private fun past(vararg sheets: Pair<String, List<List<Any?>>>, unit: WeightUnit? = null) =
        readHistory(readTables(writeSheets(folder.newFile(), *sheets), "a.xlsx") { headerOf(it) != null }, LocalDate.of(2025, 12, 1), unit)

    private val everything get() = past("Food Log" to foodRows(), "Scale Weight" to weightRows(), "Workout Log" to workoutRows())

    private fun import(past: PastHistory, bringBack: Boolean = false): Int = runBlocking {
        val exercises = past.workouts.flatMap { it.exercises }.associate { it.name to names.match(it.name).exercise!! }
        store.edit { runImport(planImport(past, exercises, zone), bringBack) }
    }

    private fun foods() = runBlocking { store.read { all(FOOD_ENTRY) } }
    private fun weighIns() = runBlocking { store.read { all(WEIGH_IN) } }
    private fun workouts() = runBlocking { store.read { all(WORKOUT) } }

    private fun ownFood(day: LocalDate) = runBlocking {
        store.edit { add(FOOD_ENTRY, FoodEntry(day, OffsetDateTime.parse("${day}T08:00:00-05:00"), "Own", null, "quick_add", null, null, null, Nutrients(1, null, null, null, null))) }
    }

    @Test
    fun importsEverythingOnce() {
        assertEquals(4 + 3 + 2, import(everything))
        val before = Triple(foods(), weighIns(), workouts())
        assertEquals("the same files add nothing", 0, import(everything))
        assertEquals(before, Triple(foods(), weighIns(), workouts()))

        assertEquals("both coffees are there", 2, foods().count { it.data.name == "Coffee" })
        val oats = foods().first { it.data.name.startsWith("Oats") }.data
        assertEquals(OffsetDateTime.parse("2025-03-10T07:30:00-05:00"), oats.at)
        assertEquals(1.5, oats.amount!!, 0.0)
        assertEquals("1 bowl", oats.unit)
        assertEquals(420_500L, oats.energyCal)

        val upper = workouts().first().data
        assertEquals(OffsetDateTime.parse("2025-03-10T13:05:00-05:00"), upper.endedAt)
        assertEquals("std-barbell-bench-press", upper.exercises.first().exerciseId)
        assertEquals("every set counts as done", 5, upper.doneSets.size)
        assertEquals(upper.endedAt, upper.exercises.last().sets.last().doneAt)
        val lower = workouts().last().data
        assertEquals("without a length it ends when it starts", lower.at, lower.endedAt)
    }

    @Test
    fun ownEntriesStayAndTheirDaysGetNothing() {
        ownFood(DAY)
        runBlocking { store.edit { add(WEIGH_IN, WeighIn(DAY, OffsetDateTime.parse("2025-03-10T09:00:00-05:00"), 81_000)) } }
        import(everything)
        assertEquals(listOf("Own"), foods().filter { it.data.day == DAY }.map { it.data.name })
        assertEquals(81_000L, weighIns().single { it.data.day == DAY }.data.weightG)
        assertEquals("other days do come over", 1, foods().count { it.data.day == DAY.plusDays(1) })
        assertEquals("a workout is a different thing from food", 2, workouts().size)
        val again = runBlocking { store.read { planImport(everything, emptyMap(), zone) } }
        assertEquals(setOf(DAY), again.foods.ownDays)
    }

    @Test
    fun aLaterExportAddsOnlyWhatIsNew() {
        import(everything)
        val more = foodRows() + listOf(listOf(DAY.plusDays(1).serial(), "20:00", "Yogurt", "1 cup", 1, 170, 150, 4, 9, 17, 0, 60))
        assertEquals(1, import(past("Food Log" to more)))
    }

    @Test
    fun deletedEntriesComeBackOnlyWhenAsked() {
        import(everything)
        val rice = foods().single { it.data.name == "Rice" }
        runBlocking { store.edit { delete(FOOD_ENTRY, rice.id) } }
        assertEquals(0, import(everything))
        assertEquals(1, import(everything, bringBack = true))
        assertEquals(rice.data, foods().single { it.data.name == "Rice" }.data)
    }

    @Test
    fun aChangedEntryKeepsTheChange() {
        import(everything)
        val rice = foods().single { it.data.name == "Rice" }
        runBlocking { store.edit { change(FOOD_ENTRY, rice.id, rice.data.copy(energyCal = 300_000)) } }
        import(everything, bringBack = true)
        assertEquals(300_000L, foods().single { it.data.name == "Rice" }.data.energyCal)
    }

    @Test
    fun removingTakesOutOnlyWhatWasImported() {
        ownFood(DAY.plusDays(20))
        import(everything)
        assertEquals(listOf(4, 3, 2), runBlocking { store.read { importedCounts() } })
        runBlocking { store.edit { removeImported() } }
        assertEquals(listOf("Own"), foods().map { it.data.name })
        assertTrue(weighIns().isEmpty() && workouts().isEmpty())
        assertEquals(9, import(everything, bringBack = true))
    }

    @Test
    fun dailyTotalsNeverCountTwice() {
        val totals = "Calories & Macros" to listOf(listOf("Date", "Calories (kcal)", "Protein (g)")) + (0L..2L).map { listOf(DAY.plusDays(it).serial(), 2_000, 150) }
        assertEquals("only the day without foods gets its total", 1, past("Food Log" to foodRows(), totals).let { both -> runBlocking { store.read { planImport(both, emptyMap(), zone).foods.new } }.count { it.data.name.startsWith("Whole day") } })
        assertEquals(3, import(past(totals)))
        import(past("Food Log" to foodRows()))
        assertEquals(listOf(DAY.plusDays(2)), foods().filter { it.data.name.startsWith("Whole day") }.map { it.data.day })
        import(past(totals), bringBack = true)
        assertEquals("not even when deleted ones come back", 1, foods().count { it.data.name.startsWith("Whole day") })
    }

    @Test
    fun partlyLoggedDaysKeepTheirMark() {
        fun marks() = runBlocking { store.read { all(NUTRITION_DAY).map { it.data.day to it.data.status } } }
        val partial = "Partial Logging" to listOf(listOf("Date", "Partial Logging"), listOf("3/10/2025", "No"), listOf("3/11/2025", "Yes"), listOf("3/20/2025", "Yes"))
        val both = past("Food Log" to foodRows(), partial)
        import(both)
        val marked = listOf(DAY.plusDays(1) to NutritionDay.Status.PARTIAL)
        assertEquals("a day without food gets none", marked, marks())
        runBlocking { store.edit { clear(NUTRITION_DAY, DAY.plusDays(1)) } }
        import(both)
        assertEquals("taken away by the owner", emptyList<Any>(), marks())
        runBlocking { store.edit { removeImported() } }
        import(both, bringBack = true)
        assertEquals(marked, marks())
        runBlocking { store.edit { removeImported() } }
        assertEquals(emptyList<Any>(), marks())
    }

    @Test
    fun aMarkOnAnOwnDayStays() {
        ownFood(DAY.plusDays(1))
        runBlocking { store.edit { set(NUTRITION_DAY, NutritionDay(DAY.plusDays(1), NutritionDay.Status.COMPLETE)) } }
        import(past("Food Log" to foodRows(), "Partial Logging" to listOf(listOf("Date", "Partial Logging"), listOf("3/11/2025", "Yes"), listOf("3/20/2025", "No"))))
        runBlocking { store.edit { removeImported() } }
        assertEquals(NutritionDay.Status.COMPLETE, runBlocking { store.read { get(NUTRITION_DAY, DAY.plusDays(1)) } }?.data?.status)
    }

    @Test
    fun exercisesTheOwnerMadeComeAlong() {
        val own = mapOf("Bayesian Cable Curl" to ownExercise("Bayesian Cable Curl", "Biceps", "", "Pin-Loaded Cable Crossover", "Reps x Weight")!!)
        val match = ExerciseNames(library, own).match("Bayesian Cable Curl")
        assertTrue(match.isNew)
        val past = past("Workout Log" to workoutRows())
        val exercises = past.workouts.flatMap { it.exercises }.associate { it.name to (if (it.name in own) match else names.match(it.name)).exercise!! }
        fun run() = runBlocking { store.edit { runImport(planImport(past, exercises, zone), bringBackDeleted = true) } }
        run()
        fun saved() = runBlocking { store.read { all(EXERCISE) } }
        assertEquals(own.values.toList(), saved().map { it.data })
        val again = ExerciseNames(runBlocking { store.read { ExerciseLibrary.of(app).all(this, DAY) } }, own).match("Bayesian Cable Curl")
        assertEquals("the next import finds it", saved().single().id to true, again.exercise?.id to again.isSure)
        runBlocking { store.edit { val id = all(EXERCISE).single().id; set(EXERCISE, id, own.values.single().copy(name = "Changed")) } }
        run()
        assertEquals("Changed", saved().single().data.name)
    }

    @Test
    fun weightsForBothHandsAreCutInHalf() {
        val yes = listOf("Flat Dumbbell Bench Press", "Dumbbell Lateral Raise", "Seated Cable Fly", "Dual Cable Rear Delt Fly", "Dumbbell Shrug")
        val no = listOf("Single-Arm Dumbbell Row", "Barbell Bench Press", "Machine Chest Fly", "Cable Crunch", "Cable Lateral Raise")
        assertEquals(yes.map { true } + no.map { null } + false, (yes + no + "Dumbbell Goblet Squat").map(::isForBothHands))

        import(past("Workout Log" to listOf(WORKOUT_HEADER) + listOf(yes[0], no[0]).map { listOf(DAY.serial(), "1:00:00", "Push", it, "Standard Set", 55, 10) }))
        assertEquals("27.5 and 55 lb, as if logged by hand", listOf(12_474L, 24_948L), workouts().single().data.exercises.map { it.sets.single().weightG })
    }

    @Test
    fun aWorkoutIsNeverShorterThanItsTimedSets() {
        import(past("Workout Log" to listOf(WORKOUT_HEADER, listOf(DAY.serial(), 15, "Cardio", "Plank", "Standard Set", null, null, null, "1:30:00"))))
        assertEquals(OffsetDateTime.parse("2025-03-10T13:30:00-05:00"), workouts().single().data.endedAt)
    }

    @Test
    fun theOppositeIsNotAGuess() {
        fun guess(name: String) = names.match(name).exercise?.exercise?.name
        assertEquals("One-arm lat pulldown", guess("Single Arm Cable Lat Pulldown"))
        assertFalse(guess("Overhand Grip Pull-Up")!!.startsWith("Neutral"))
        assertFalse(guess("Overhand Grip Cable Lat Pulldown")!!.startsWith("Close"))
        assertEquals("a row is not a pulldown", "Seated cable row", guess("Neutral Grip Cable Row"))
        assertEquals("Seated leg curl" to true, names.match("Seated Hamstring Curl").let { it.exercise?.exercise?.name to it.isSure })
        assertEquals("Machine chest fly" to true, names.match("Pec Deck Fly").let { it.exercise?.exercise?.name to it.isSure })
    }

    @Test
    fun namesAreOnlySureWhenTheyMeanTheSame() {
        fun match(name: String) = names.match(name).let { it.exercise?.exercise?.name to it.isSure }
        assertEquals("Barbell bench press" to true, match("Bench Press (Barbell)"))
        assertEquals("Machine chest fly" to true, match("Machine Chest Flyes"))
        assertEquals("Pull-up" to true, match("Pullups"))
        assertFalse(match("Cable Fly (Seated, Mid)").second)
        assertEquals(null to false, match("Zercher Something Entirely Else"))
        for (item in library) assertEquals("${item.exercise.name} finds itself", item.id, names.match(item.exercise.name).takeIf { it.isSure }?.exercise?.id)
    }

    @Test
    fun yearsOfHistoryImportInOneGo() {
        val rows = listOf(FOOD_HEADER) + (0L until 900L).flatMap { day ->
            (0 until 12).map { n -> listOf(DAY.minusDays(900 - day).serial(), "%02d:15".format(7 + n), "Food $n", "1 cup", 1, 100, 200 + n, 5, 20, 15, 2, 9) }
        }
        val weights = listOf(listOf("Date", "Weight (kg)")) + (0L until 900L).map { listOf(DAY.minusDays(900 - it).serial(), 80 + it / 100.0) }
        val past = past("Food Log" to rows, "Scale Weight" to weights)
        val start = System.nanoTime()
        assertEquals(900 * 13, import(past))
        println("Imported 11,700 records in ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals("noon means that the time is unknown", LocalTime.NOON, weighIns().first().data.at.toLocalTime())
    }
}
