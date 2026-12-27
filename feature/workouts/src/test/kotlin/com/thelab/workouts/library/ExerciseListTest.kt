package com.thelab.workouts.library

import com.thelab.core.data.EXERCISE
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.LabStore
import com.thelab.core.data.Muscle
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.WorkoutSet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZoneOffset

/** Uses the list that ships with the app. */
@RunWith(RobolectricTestRunner::class)
class ExerciseListTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val today = LocalDate.parse("2031-04-05")

    private fun all() = runBlocking { store.read { library.all(this, today) } }

    private fun search(query: String, group: MuscleGroup? = null, equipment: Equipment? = null) =
        all().matching(query, group?.let(Area::Lifts), equipment).exercises.map { it.exercise.name }

    @Test
    fun everyExerciseIsCompleteAndCanBeSaved() = runBlocking {
        // Reading the file already fails on a missing or misspelled muscle or equipment.
        val lines = app.assets.open("exercises.txt").bufferedReader().readLines().filter { !it.startsWith("#") }
        val exercises = all()
        assertEquals("every id is used once", lines.size, exercises.size)
        assertTrue(exercises.size > 450)
        assertEquals("every name is used once", exercises.size, exercises.map { it.exercise.name.lowercase() }.distinct().size)
        for (exercise in exercises) assertTrue(exercise.id, Regex("std-[a-z0-9-]{4,60}").matches(exercise.id))
        // Saving runs every check that a workout or program would.
        store.edit { exercises.forEach { set(EXERCISE, it.id, it.exercise) } }
        assertEquals("every muscle has an exercise", Muscle.entries.toSet(), exercises.map { it.exercise.mainMuscle }.toSet())
        assertEquals("every muscle is in one group", Muscle.entries.sorted(), MuscleGroup.entries.flatMap { it.muscles.toList() }.sorted())
    }

    @Test
    fun whatPeopleTypeFindsTheUsualExerciseFirst() {
        val expected = mapOf(
            "bench" to "Barbell bench press",
            "bench press" to "Barbell bench press",
            "incline db press" to "Incline dumbbell bench press",
            "squat" to "Barbell squat",
            "deadlift" to "Deadlift",
            "rdl" to "Romanian deadlift",
            "db rdl" to "Dumbbell Romanian deadlift",
            "ohp" to "Barbell overhead press",
            "pullup" to "Pull-up",
            "pull ups" to "Pull-up",
            "chinups" to "Chin-up",
            "pushup" to "Push-up",
            "lat raise" to "Dumbbell lateral raise",
            "side raise cable" to "Cable lateral raise",
            "lat pulldown" to "Lat pulldown",
            "pull down" to "Lat pulldown",
            "row" to "Barbell row",
            "hammer curls" to "Hammer curl",
            "bayesian" to "Behind-the-back cable curl",
            "skullcrusher" to "Skull crusher",
            "tricep pushdown" to "Triceps pushdown",
            "reverse pec deck" to "Machine rear delt fly",
            "pec deck" to "Machine chest fly",
            "bulgarian" to "Dumbbell Bulgarian split squat",
            "cable flies" to "Cable fly",
            "flies" to "Cable fly",
            "leg press" to "Leg press",
            "hamstring curl" to "Lying leg curl",
            "calf raise" to "Standing calf raise",
            "hip thrust" to "Barbell hip thrust",
            "farmers walk" to "Farmer's carry",
            "Farmer's walk" to "Farmer's carry",
        )
        val wrong = expected.mapValues { (typed, _) -> search(typed).take(4) }.filter { (typed, found) -> found.firstOrNull() != expected[typed] }
        assertEquals(emptyMap<String, List<String>>(), wrong)
    }

    @Test
    fun filtersNarrowTheList() {
        val back = search("", MuscleGroup.BACK, Equipment.CABLE)
        assertTrue("Lat pulldown" in back && "Seated cable row" in back)
        assertFalse("Cable curl" in back || "Pull-up" in back)
        assertEquals("Machine row", search("row", MuscleGroup.BACK, Equipment.MACHINE).first())
        assertEquals(emptyList<String>(), search("squat", MuscleGroup.CHEST_GROUP))
    }

    @Test
    fun oneWordTooManyGivesTheClosest() {
        val matches = all().matching("lat pulldown zzz", null, null)
        assertFalse(matches.exact)
        assertEquals("Lat pulldown", matches.exercises.first().exercise.name)
        assertEquals(emptyList<LibraryExercise>(), all().matching("zzz", null, null).exercises)
    }

    @Test
    fun theOwnersVersionReplacesTheAppsUntilItIsRemoved() = runBlocking {
        val id = "std-deadlift"
        val original = store.read { library.find(this, id) }!!
        store.edit { set(EXERCISE, id, original.exercise.copy(mainMuscle = Muscle.LOWER_BACK, otherMuscles = emptyList())) }
        val changed = store.read { library.find(this, id) }!!
        assertEquals(Muscle.LOWER_BACK to LibraryExercise.Origin.CHANGED, changed.exercise.mainMuscle to changed.origin)
        assertEquals(changed, all().single { it.id == id })
        assertEquals("still found by its other names", "Deadlift", search("conventional deadlift").first())
        store.edit { clear(EXERCISE, id) }
        assertEquals(original, store.read { library.find(this, id) })
    }

    @Test
    fun anOwnExerciseIsFoundByItsExactName() = runBlocking {
        val names = listOf("1 arm garage row", "KB complex", "The BB thing", "Press with a very long name ".repeat(5).trim())
        store.edit { names.forEachIndexed { i, name -> set(EXERCISE, "made-up-own-$i", Exercise(name, Muscle.LATS, emptyList(), Equipment.OTHER, Tracking.TIME)) } }
        for (name in names) assertEquals(name, search(name).first())
        assertTrue("KB complex" in search("kb"))
    }

    @Test
    fun whatTheOwnerDoesComesFirst() = runBlocking {
        val own = Exercise("Garage press", Muscle.CHEST, emptyList(), Equipment.OTHER, Tracking.WEIGHT_REPS)
        store.edit {
            set(EXERCISE, "made-up-own-1", own)
            for (n in 1L..3L) {
                val at = today.minusDays(n).atTime(18, 0).atOffset(ZoneOffset.UTC)
                val set = WorkoutSet("set-0001", SetType.WORKING, null, at, 50_000, 8, null, null, null)
                val exercise = WorkoutExercise("exercise-1", null, "made-up-own-1", own, null, null, null, listOf(set, set.copy(id = "set-0002")))
                add(WORKOUT, Workout(at.toLocalDate(), at, at.plusHours(1), "Example", null, null, null, null, listOf(exercise)))
            }
        }
        assertEquals("Garage press", search("").first())
        assertEquals("Garage press", search("", MuscleGroup.CHEST_GROUP).first())
        assertEquals("counted once a workout", 3, all().single { it.id == "made-up-own-1" }.uses)
        assertNull(store.read { library.find(this, "made-up-gone") })
    }

    @Test
    fun cardioHasItsOwnFilter() {
        val cardio = all().matching("", Area.Cardio, null).exercises
        assertEquals("every one, and nothing else", all().filter { it.exercise.cardio }.map { it.id }.toSet(), cardio.map { it.id }.toSet())
        assertTrue(cardio.size > 40)
        assertTrue("common ones come first", cardio.first().exercise.name in listOf("Treadmill run", "Incline treadmill walk", "Exercise bike"))
        assertTrue("it is timed", cardio.all { it.exercise.tracking == Tracking.TIME || it.exercise.tracking == Tracking.DISTANCE_TIME })
        assertTrue("legs are for lifts", MuscleGroup.entries.none { group -> all().matching("", Area.Lifts(group), null).exercises.any { it.exercise.cardio } })
        for ((query, name) in listOf("treadmill" to "Treadmill run", "12 3 30" to "Incline treadmill walk", "peloton" to "Spin bike", "hiking" to "Hike", "stairmaster" to "Stair climber"))
            assertEquals(query, name, search(query).firstOrNull())
    }

    @Test
    fun aChangedCardioExerciseStaysCardio() {
        // Saved by a version of the app that didn't know about cardio.
        runBlocking { store.edit { set(EXERCISE, "std-treadmill-run", library.original("std-treadmill-run")!!.copy(name = "Example run", cardio = false)) } }
        assertTrue(all().single { it.id == "std-treadmill-run" }.exercise.cardio)
    }
}
