package com.thelab.app.macrofactor

import android.app.Application
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Muscle
import com.thelab.core.data.Nutrients
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ReadHistoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun history(vararg sheets: Pair<String, List<List<Any?>>>, unit: WeightUnit? = null) = history(writeSheets(folder.newFile(), *sheets), unit = unit)

    private fun history(file: File, name: String = "export.xlsx", unit: WeightUnit? = null) =
        readHistory(readTables(file, name) { headerOf(it) != null }, LocalDate.of(2025, 6, 1), unit)

    private fun csv(text: String, name: String = "export.csv", unit: WeightUnit? = null) = history(folder.newFile().apply { writeText(text) }, name, unit)

    @Test
    fun readsFood() {
        val past = history("Food Log" to foodRows())
        assertEquals(emptyList<Problem>(), past.problems)
        assertEquals(4, past.foods.size)
        val oats = past.foods.first()
        assertEquals("Oats & milk", oats.name)
        assertEquals(DAY, oats.day)
        assertEquals(LocalTime.of(7, 30), oats.time)
        assertEquals("1 bowl", oats.serving)
        assertEquals(Nutrients(420_500, 21_000, 60_200, 9_000, 8_000), oats.nutrients)
        assertEquals("an empty cell is unknown, not zero", null, past.foods[1].nutrients.fatMg)
    }

    @Test
    fun readsWeight() {
        val past = history("Scale Weight" to weightRows())
        assertEquals(listOf(81_828L, 82_100L, 81_737L), past.weights.map { it.weightG })
        assertEquals(DAY.plusDays(3), past.weights.last().day)
    }

    @Test
    fun readsWorkouts() {
        val past = history("Workout Log" to workoutRows())
        assertEquals(emptyList<Problem>(), past.problems)
        val (upper, lower) = past.workouts
        assertEquals(3_900L, upper.lengthS)
        assertEquals(null, lower.lengthS)
        assertEquals(listOf("Barbell Bench Press", "Bayesian Cable Curl", "Plank"), upper.exercises.map { it.name })
        assertEquals(PastSet(SetType.WARM_UP, 43_091, 8, null, null, null, 21_546), upper.exercises[0].sets[0])
        assertEquals(PastSet(SetType.WORKING, 83_915, 7, 15, null, null, 41_957), upper.exercises[0].sets[2])
        assertEquals(PastSet(SetType.WORKING, null, null, null, 90, null), upper.exercises[2].sets[0])
    }

    /** The columns and the way of writing of a real workout log, exported as CSV. The rows are made up. */
    private val realLayout = "\uFEFFDate,Workout Duration,Workout,Exercise,Exercise Base Weight (lb),Set Type,Weight (lb),Reps,RIR,Duration,Distance short (Yd),Distance long (Mi)\r\n"

    @Test
    fun readsTheLayoutOfARealWorkoutLog() {
        val past = csv(realLayout + "2025-03-10,3600,Push,Hack Squat,75.0,Standard Set,200.0,12.0,2,,,\r\n2025-03-10,3600,Push,Wall Sit,,Standard Set,,,,45,,\r\n2025-03-10,3600,Push,Sprint,,Standard Set,,,,,100,\r\n")
        assertEquals(emptyList<Problem>(), past.problems)
        val workout = past.workouts.single()
        assertEquals("lengths are seconds", 3_600L, workout.lengthS)
        assertEquals("without the machine's own weight", PastSet(SetType.WORKING, 90_718, 12, 20, null, null, 45_359), workout.exercises[0].sets.single())
        assertEquals(45L, workout.exercises[1].sets.single().seconds)
        assertEquals(9_144L, workout.exercises[2].sets.single().distanceCm)
    }

    @Test
    fun twoSidesThatDidTheSameAreOneSet() {
        val sides = listOf("L" to 10, "R" to 10, "L" to 9, "R" to 8, "L" to 8, "R" to 8).joinToString("") { (side, reps) -> "2025-03-10,3600,Pull,Curl,,Standard Set ($side),20.0,$reps.0,,,,\r\n" }
        assertEquals(listOf(10L, 9L, 8L, 8L), csv(realLayout + sides).workouts.single().exercises.single().sets.map { it.reps })
    }

    @Test
    fun turnsOfASupersetComeTogether() {
        val rows = listOf("Row", "Curl", "Row", "Curl").mapIndexed { i, name -> listOf(DAY.serial(), null, "Pull", name, if (i == 1) "Drop Set" else "Standard Set", 50, 10 - i) }
        val workout = history("Workouts" to listOf(WORKOUT_HEADER) + rows).workouts.single()
        assertEquals(listOf(listOf(10L, 8L), listOf(9L, 7L)), workout.exercises.map { exercise -> exercise.sets.map { it.reps } })
        assertEquals("a drop set can't come first", SetType.WORKING, workout.exercises[1].sets[0].type)
    }

    @Test
    fun mergedCellsGoOnFromTheRowAbove() {
        val past = history("Workouts" to listOf(WORKOUT_HEADER, listOf(DAY.serial(), "0:50:00", "Push", "Dip", "Standard Set", null, 10), listOf(null, null, null, null, "Standard Set", null, 9)))
        assertEquals(listOf(10L, 9L), past.workouts.single().exercises.single().sets.map { it.reps })
        val broken = history("Workouts" to listOf(WORKOUT_HEADER, listOf(DAY.serial(), null, "Push", "Dip", null, null, 10), listOf("someday", null, "Pull", "Row", null, 50, 9), listOf(null, null, null, null, null, 50, 8)))
        assertEquals("rows below a bad date don't join the workout before it", listOf(10L), broken.workouts.single().exercises.single().sets.map { it.reps })
        assertEquals(listOf(3, 4), broken.problems.map { it.row })
    }

    @Test
    fun plansAndEstimatesAreNotHistory() {
        val past = history(
            "Weight Trend" to listOf(listOf("Date", "Trend Weight (lbs)"), listOf(DAY.serial(), 180)),
            "Expenditure" to listOf(listOf("Date", "Expenditure"), listOf(DAY.serial(), 2900)),
            "Nutrition Targets" to listOf(listOf("Date", "Calories (kcal)", "Protein (g)"), listOf(DAY.serial(), 3000, 180)),
            "Custom Foods" to listOf(listOf("Food Name", "Calories (kcal)"), listOf("Shake", 300)),
        )
        assertTrue(past.run { foods.isEmpty() && days.isEmpty() && weights.isEmpty() && workouts.isEmpty() && problems.isEmpty() })
        assertEquals(4, past.unused.size)
    }

    @Test
    fun oneSheetCanHaveWeightAndDailyTotals() {
        val past = history("Quick Export" to listOf(
            listOf("Date", "Expenditure", "Trend Weight (kg)", "Weight (kg)", "Calories (kcal)", "Protein (g)", "Target Calories (kcal)"),
            listOf(DAY.serial(), 2900, 80.1, 80.4, 3050, 170, 3100),
            listOf(DAY.plusDays(1).serial(), 2900, 80.1, null, 0, 0, 3100),
        ))
        assertEquals(listOf(80_400L), past.weights.map { it.weightG })
        assertEquals("a day with 0 kcal is a day nobody logged", listOf(PastDay(DAY, Nutrients(3_050_000, 170_000, null, null, null))), past.days)
    }

    @Test
    fun readsCsvWithQuotesAndOtherWaysToWriteThings() {
        val past = csv("\uFEFFDate,Time,Food,Energy (kJ),Protein (mg)\r\n2025-03-10,6:05 PM,\"Stew, \"\"thick\"\"\",\"1,000\",500\r\n\"Mar 11, 2025\",,Soup,418.4,\r\n")
        assertEquals(listOf("Stew, \"thick\"", "Soup"), past.foods.map { it.name })
        assertEquals(LocalTime.of(18, 5), past.foods[0].time)
        assertEquals(listOf(239_006L, 100_000L), past.foods.map { it.nutrients.energyCal })
        assertEquals(500L, past.foods[0].nutrients.proteinMg)
        assertEquals(DAY.plusDays(1), past.foods[1].day)
    }

    @Test
    fun datesWithSlashesAreOnlyReadWhenTheyAreClear() {
        fun days(vararg dates: String) = csv("Date,Weight (kg)\n" + dates.joinToString("\n") { "$it,80" })
        assertEquals(listOf(LocalDate.of(2025, 3, 4), LocalDate.of(2025, 3, 14)), days("3/4/2025", "3/14/2025").weights.map { it.day })
        assertEquals(listOf(LocalDate.of(2025, 4, 3), LocalDate.of(2025, 4, 14)), days("3/4/2025", "14/4/2025").weights.map { it.day })
        val unclear = days("3/4/2025", "5/4/2025")
        assertEquals(0, unclear.weights.size)
        assertEquals(2, unclear.problems.size)
    }

    @Test
    fun badRowsAreReportedAndTheRestIsRead() {
        val past = csv("Date,Food,Calories,Protein\n2025-03-10,Rice,abc,1\n2025-03-10,Beans,100,-1\n2099-01-01,Later,100,1\n,Nowhen,100,1\n2025-02-30,Never,100,1\n2025-03-10,Water,,\n2025-03-10,Fine,100,1")
        assertEquals(listOf("Fine"), past.foods.map { it.name })
        assertEquals(listOf(2, 3, 4, 5, 6, 7), past.problems.map { it.row })
    }

    @Test
    fun asksForTheUnitWhenThereIsNone() {
        val text = "Date,Weight\n2025-03-10,180"
        assertTrue(csv(text).needsUnit)
        assertEquals(0, csv(text).weights.size)
        assertEquals(81_647L, csv(text, unit = WeightUnit.LB).weights.single().weightG)
        assertEquals("180 kg is possible, 18 is not", 1, csv("Date,Weight (kg)\n2025-03-10,18").problems.size)
    }

    @Test
    fun otherFilesAreRefused() {
        assertThrows(UnreadableFile::class.java) { readTables(folder.newFile().apply { writeBytes(byteArrayOf(80, 75, 3, 4, 0, 0)) }, "a.xlsx") { true } }
        assertThrows(UnreadableFile::class.java) { readTables(folder.newFile().apply { writeBytes(ByteArray(100)) }, "a.png") { true } }
        assertEquals(listOf("notes"), csv("just some text\nand more", "notes.txt").unused)
    }

    @Test
    fun readsExercisesTheOwnerMade() {
        val header = listOf("Name", "Trackable Metric", "Primary Muscle Groups", "Secondary Muscle Groups", "Resistance Equipment")
        val own = history("Custom Exercises" to listOf(
            header,
            listOf("Made-up row", "Reps x Weight", "Biceps, Lats, Upper Back", null, "Made-up row machine, Weight Plates"),
            listOf("Made-up hold", "Duration", "Abs", "Obliques", "Bodyweight Only"),
            listOf("Made-up cardio", "Duration", null, null, "Bodyweight Only"),
        )).ownExercises
        assertEquals(Exercise("Made-up row", Muscle.LATS, listOf(Muscle.BICEPS, Muscle.UPPER_BACK), Equipment.PLATE_LOADED, Tracking.WEIGHT_REPS), own["Made-up row"])
        assertEquals(Exercise("Made-up hold", Muscle.ABS, listOf(Muscle.OBLIQUES), Equipment.BODYWEIGHT, Tracking.TIME), own["Made-up hold"])
        assertEquals("without a muscle the owner chooses", null, own["Made-up cardio"])
    }

    @Test
    fun readsLengths() {
        assertEquals(listOf(90L, 5_400L, 3_665L, null), listOf("1:30" to "m:ss", "1:30" to "h:mm", "1:01:05" to "", "1:30" to "").map { (text, unit) -> seconds(text, unit) })
        assertEquals(listOf(3_900L, 1_800L, 45L, 45L, null), listOf("1h 5m" to "", "30" to "min", "45 sec" to "", "45" to "", "0.5" to "").map { (text, unit) -> seconds(text, unit) })
    }
}
