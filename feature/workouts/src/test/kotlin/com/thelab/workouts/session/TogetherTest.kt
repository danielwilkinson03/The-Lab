package com.thelab.workouts.session

import android.os.Looper
import com.thelab.core.data.EASE_BACK_IN
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Editor
import com.thelab.core.data.ExerciseSettings
import com.thelab.core.data.Feeling
import com.thelab.core.data.GYM
import com.thelab.core.data.LIFE_PAUSE
import com.thelab.core.data.LIGHTER_WEEK
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.LighterWeek
import com.thelab.core.data.Muscle
import com.thelab.core.data.PROGRAM
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.Reader
import com.thelab.core.data.Routine
import com.thelab.core.data.SetGoal
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.Workout
import com.thelab.core.data.activeProgram
import com.thelab.core.data.checkLifts
import com.thelab.core.data.doneSets
import com.thelab.core.data.gyms
import com.thelab.core.data.isReady
import com.thelab.core.data.liftTrends
import com.thelab.core.data.newRecords
import com.thelab.core.data.nextSet
import com.thelab.core.data.patterns
import com.thelab.core.data.plannedDays
import com.thelab.core.data.programs
import com.thelab.core.data.recordsIn
import com.thelab.core.data.recovery
import com.thelab.core.data.routinesFor
import com.thelab.core.data.saveSetGoals
import com.thelab.core.data.setFeeling
import com.thelab.core.data.setMode
import com.thelab.core.data.stalledLifts
import com.thelab.core.data.toBeat
import com.thelab.core.data.yearRecap
import com.thelab.workouts.adjust.ADJUST_SETS
import com.thelab.workouts.adjust.SETS_LEFT
import com.thelab.workouts.adjust.adjustSets
import com.thelab.workouts.cardio.cardioWeek
import com.thelab.workouts.clubs.standings
import com.thelab.workouts.easier.Before
import com.thelab.workouts.easier.before
import com.thelab.workouts.easier.madeEasier
import com.thelab.workouts.easier.madeFull
import com.thelab.workouts.feeling.feelingAdvice
import com.thelab.workouts.gym.GymSize
import com.thelab.workouts.gym.usualEquipment
import com.thelab.workouts.library.ExerciseLibrary
import com.thelab.workouts.missed.MISSED_WORKOUTS
import com.thelab.workouts.missed.rearranged
import com.thelab.workouts.share.toShare
import com.thelab.workouts.stuck.stuckNews
import com.thelab.workouts.stuck.take
import com.thelab.workouts.timebox.paceFor
import com.thelab.workouts.timebox.shortened
import com.thelab.workouts.timer.restSuggestions
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A made-up owner with months of history who does everything there is to do in one workout, in random order: other gyms,
 * taken machines, less time, an easier day, new weights and undo. After every step, sets that were done, the history and
 * the program have to be as they were. To try more than the usual few, set `SEEDS`, as in [com.thelab.workouts.PastDaysTest].
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class TogetherTest(private val seed: Int) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun seeds() = (1..(System.getenv("SEEDS")?.toInt() ?: 8)).map { arrayOf<Any>(it) }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val store = LabStore.of(app)
    private val library = ExerciseLibrary.of(app)
    private val log = WorkoutLog.of(app)
    private val random = Random(seed)
    private val today = LocalDate.now()
    private val steps = mutableListOf<String>()

    private fun <T> read(block: Reader.() -> T): T = runBlocking { store.read(block) }
    private fun edit(block: Editor.() -> Unit) = runBlocking { store.edit(block) }
    private fun chance(percent: Int) = random.nextInt(100) < percent

    private fun settle(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() > end) error("never finished: ${steps.takeLast(5)}")
            Thread.sleep(1)
        }
    }

    private fun wait(what: String, call: () -> Unit) {
        steps += what
        call()
        // Every save waits for the one before, so a last one that changes nothing comes after it.
        val last = log.change("nothing-00", "") { it }
        settle { last.isCompleted }
        assertNull(problem("failed"), log.failure)
    }

    private fun problem(text: String) = "$text (seed $seed) after ${steps.takeLast(8)}"

    private fun ex(name: String) = library.original("std-$name")!!
    private val names = listOf("barbell-bench-press", "seated-cable-row", "barbell-squat", "dumbbell-lateral-raise", "triceps-pushdown", "pull-up", "lat-pulldown", "leg-extension", "plank")
    private val cardio = listOf("treadmill-run", "incline-treadmill-walk")

    private fun planOf(name: String, i: Int): PlannedExercise {
        val sets = when {
            name == "plank" -> List(2) { PlannedSet(seconds = 60) }
            chance(15) -> List(3) { PlannedSet(repsMin = 5, percentTenths = 800) }
            chance(15) -> listOf(PlannedSet(repsMin = 3, repsMax = 5, rirTenths = 10)) + List(2) { PlannedSet(repsMin = 8, repsMax = 10) }
            chance(20) -> List(3) { EIGHT_TO_TWELVE } + PlannedSet(SetType.DROP)
            else -> List(2 + random.nextInt(3)) { EIGHT_TO_TWELVE }
        }
        return PlannedExercise("plan-$name-$i", "std-$name", ex(name), sets, superset = null, restS = if (chance(30)) 90L else null)
    }

    private fun sane(workout: Workout, most: Map<String, Long>) {
        val ids = workout.exercises.flatMap { it.sets }.map { it.id }
        assertEquals(problem("ids of sets"), ids.distinct().size, ids.size)
        assertEquals(problem("ids of exercises"), workout.exercises.map { it.id }.distinct().size, workout.exercises.size)
        for (exercise in workout.exercises) for (set in exercise.sets) if (set.doneAt == null) {
            set.reps?.let { assertTrue(problem("${exercise.exercise.name} $it reps"), it in 1..40) }
            val weight = set.weightG ?: continue
            if (exercise.exercise.tracking == Tracking.WEIGHT_REPS) assertTrue(problem("${exercise.exercise.name} $weight g"), weight >= 0)
            most[exercise.exerciseId]?.takeIf { it > 0 && set.plan?.percentTenths == null }?.let { assertTrue(problem("${exercise.exercise.name} $weight g is far over the $it g done before"), weight <= it * 14 / 10 + 5_000) }
        }
    }

    /** What the workout screen says about records and feelings, and what friends would get to see. */
    private fun saysTheTruth(id: String, workout: Workout) {
        val records = read { newRecords(id, workout) }
        val news = read { with(PastBests(id, on = true, estimates = true)) { news(workout) } }
        val last = workout.doneSets.asReversed().maxByOrNull { (_, set) -> set.doneAt!!.toInstant() }?.second
        assertEquals(problem("stamp"), last?.id?.takeIf { it in records }, news.set?.record?.now?.set?.id)
        val next = workout.nextSet?.takeIf { (exercise, set) -> exercise.isReady(set) }?.second
        val wouldBe = next != null && next.id in read { newRecords(id, workout.tick(next.id, now())) }
        assertEquals(problem("record ahead"), wouldBe, news.ahead != null)

        read { feelingAdvice(today, estimates = true, id) { workout } }.record?.let { tip ->
            assertTrue(problem("too many more reps"), tip.more in 0..2)
            val tried = workout.withNumbers(tip.set.id, tip.set.numbers).tick(tip.set.id, now())
            assertTrue(problem("not a record: ${tip.exercise.exercise.name}"), tip.set.id in read { newRecords(id, tried) })
        }

        val shared = read { workout.toShare(workout.exercises.map { it.exerciseId }.distinct().associateWith { workout.recordsIn(it, toBeat(id, workout, it)) }.filterValues { it.isNotEmpty() }, WeightUnit.KG, today) }
        assertEquals(problem("nothing to share"), workout.doneSets.isEmpty(), shared.isEmpty())
        for (subject in shared) (subject.withoutWeights ?: subject.card).let { card ->
            val words = listOfNotNull(card.title, card.big, card.unit) + card.extras.flatMap { extra -> extra.lines + extra.rows.map { it.second } }
            words.forEach { assertTrue(problem("a weight for friends: $it"), !Regex("""\d ?(kg|lb)\b""").containsMatchIn(it)) }
        }
    }

    @Test
    fun everythingTogether() {
        val weekdays = chance(50)
        val days = DayOfWeek.entries
        val chosen = names.shuffled(random)
        val routines = (0..2).map { r ->
            Routine("routine-$r-0000", "Day $r", chosen.drop(r * 3).take(3).plus(if (chance(40)) listOf(chosen[(r * 3 + 4) % 9]) else emptyList()).mapIndexed { i, name -> planOf(name, r * 10 + i) },
                weekdays = if (weekdays) listOf(days[(r * 2) % 7]) + (if (chance(30)) listOf(DayOfWeek.SUNDAY) else emptyList()) else emptyList())
        }
        val modes = mapOf(GYM_SWAPS to 0, SETS_LEFT to 0, EASE_BACK_IN to 0, ADJUST_SETS to 0, MISSED_WORKOUTS to 0).mapValues { (it, _) -> it.modes.random(random) }
        lateinit var gyms: List<String>
        edit {
            followProgram(today.minusDays(200), *routines.toTypedArray())
            if (weekdays) addVersion(PROGRAM, Program(today.minusDays(200), "program-1", "Example program", Program.Order.WEEKDAYS, routines))
            modes.forEach { (automation, mode) -> setMode(automation, mode) }
            gyms = if (chance(75)) listOf(add(GYM, usualEquipment("Home", WeightUnit.KG)), add(GYM, usualEquipment("Hotel", WeightUnit.KG, GymSize.DUMBBELLS))) else emptyList()
            names.forEach { if (chance(70)) set(EXERCISE_SETTINGS, "std-$it", ExerciseSettings(maxG = 100_000, suggest = !chance(5))) }
            saveSetGoals(listOf(SetGoal(listOf(Muscle.CHEST), 4), SetGoal(listOf(Muscle.QUADS), 3), SetGoal(listOf(Muscle.LATS), 5)), if (weekdays) null else 3, today.minusDays(150))
        }
        val strength = names.associateWith { 20_000L + random.nextInt(8) * 10_000 }
        val most = mutableMapOf<String, Long>()
        // Some months of training, with breaks, imported workouts, easier days, lighter weeks and pauses.
        var back = 60 + random.nextInt(60)
        while (back > 0) {
            val at = now().minusDays(back.toLong()).withHour(10)
            val day = at.toLocalDate()
            val made = read {
                val routine = routinesFor(day).firstOrNull() ?: routines.random(random)
                newWorkout("program-1", routine, at, library).let { if (chance(8)) madeEasier(it) else it }
            }
            val imported = chance(10)
            val finished = made.copy(endedAt = at.plusMinutes(55), gymId = if (imported) null else gyms.firstOrNull(), exercises = made.exercises.mapIndexed { e, exercise ->
                val name = exercise.exerciseId.removePrefix("std-")
                exercise.copy(planId = exercise.planId.takeIf { !imported }, sets = exercise.sets.mapIndexed { s, set ->
                    if (chance(4)) set else set.copy(
                        plan = set.plan.takeIf { !imported }, doneAt = at.plusMinutes((e * 12 + s * 3).toLong()),
                        weightG = if (exercise.exercise.tracking == Tracking.WEIGHT_REPS) set.weightG ?: strength.getValue(name) else set.weightG,
                        reps = if (exercise.exercise.tracking == Tracking.TIME) null else maxOf(1L, (set.reps ?: 10L) + random.nextInt(-3, 3)),
                        seconds = if (exercise.exercise.tracking == Tracking.TIME) 60 else null, rirTenths = if (chance(40)) random.nextInt(5) * 10L else null,
                    ).also { done -> done.weightG?.let { most.merge(exercise.exerciseId, it, ::maxOf) } }
                })
            })
            edit { add(WORKOUT, finished) }
            if (chance(4)) edit { add(LIGHTER_WEEK, LighterWeek(day, day.plusDays(6))) }
            if (chance(3)) edit { add(LIFE_PAUSE, LifePause(day.plusDays(1), day.plusDays(3), LifePause.Reason.entries.random(random), null)) }
            back -= if (chance(6)) 15 + random.nextInt(20) else 1 + random.nextInt(3)
        }
        // Everything that looks at it all must have an answer.
        read {
            checkLifts(today); stalledLifts(today); liftTrends(today); dayOf(today); plannedDays(today.minusDays(60), today)
            rearranged(today)
        }
        val news = read { stuckNews(today, now(), library) }
        news.lifts.firstOrNull()?.takeIf { chance(50) }?.let { lift -> edit { take(lift, lift.fixes.first(), today, now()) } }
        edit { adjustSets(library, now(), byItself = true) || adjustSets(library, now(), byItself = false) }
        read { rearranged(today) }?.let { week -> wait("rearrange") { log.rearrange(week, today, null, chance(50)) } }

        val history = read { all(WORKOUT).associate { it.id to it.data } }
        val programs = read { all(PROGRAM).map { it.id to it.data } }
        fun untouched() {
            assertEquals(problem("history changed"), history, read { all(WORKOUT).associate { it.id to it.data } }.filterKeys { it in history })
            assertEquals(problem("program changed"), programs, read { all(PROGRAM).map { it.id to it.data } })
        }

        val feels = random.nextInt(3, 6)
        edit { Feeling.Question.entries.forEach { setFeeling(today, it, feels) } }

        lateinit var id: String
        val planned = read { dayOf(today).oneTimeToday.firstOrNull() }
        val routine = read { dayOf(today).toDo.firstOrNull() } ?: routines.random(random)
        var easierBefore: Before? = null
        var pair: Pair<Workout, Workout>? = null
        when {
            planned != null -> wait("start planned") { log.startPlanned(planned.id) { id = it } }
            chance(25) -> wait("start easier") { log.start("program-1", routine, { full -> madeEasier(full).also { pair = full to it } }) { id = it } }
            chance(25) -> wait("start short") { log.start("program-1", routine, { it.shortened(1200, paceFor(it)).workout }) { id = it } }
            else -> wait("start") { log.start("program-1", routine) { id = it } }
        }
        pair?.let { (full, easier) -> easierBefore = before(id, full, easier) }
        fun current() = read { get(WORKOUT, id) }?.data
        sane(current()!!, most)
        var onlyApp = true
        repeat(35) {
            val before = current() ?: return@repeat
            fun numbers(workout: Workout) = workout.exercises.flatMap { e -> e.sets.filter { it.doneAt != null }.map { it.id to it.copy(plan = null) to e.exerciseId } }
            val doneBefore = numbers(before)
            val exercise = before.exercises.randomOrNull(random)
            var mayChangeDone = false
            when (random.nextInt(18)) {
                in 0..5 -> before.nextSet?.let { (e, set) ->
                    if (e.isReady(set)) {
                        wait("numbers and tick") {
                            val reps = if (set.reps == null) null else maxOf(1L, set.reps!! + random.nextInt(-5, 6))
                            log.change(id, "Set logged") { w -> w.withNumbers(set.id, set.numbers.copy(reps = reps)).tick(set.id, now()) }
                        }
                    } else wait("typed") { log.change(id, "Set logged") { w -> w.withNumbers(set.id, set.numbers.copy(weightG = set.weightG ?: 20_000, reps = set.reps ?: 10, seconds = set.seconds)).logged(set.id, now()) } }
                }
                6 -> gyms.randomOrNull(random)?.let { gym -> wait("move to $gym") { log.moveTo(id, gym) } }
                7 -> exercise?.let { e -> wait("taken ${e.exercise.name}") { log.goAround(id, e.id) {} } }
                8 -> wait("shorter") { log.change(id, "shorter") { it.shortened(600L + random.nextInt(1800), paceFor(it)).workout } }
                9 -> wait("easier") { log.change(id, "easier") { full -> madeEasier(full).also { if (it != full) easierBefore = before(id, full, it) } } }
                10 -> easierBefore?.takeIf { it.canGoBack(before) }?.let { b -> wait("back to full") { log.change(id, "full") { madeFull(it, b) } } }
                11 -> exercise?.let { e -> wait("keep weight ${e.exercise.name}") { log.keepWeight(id, e.id) } }
                12 -> exercise?.let { e -> wait("adjust ${e.exercise.name}") { log.adjust(id, e.id) } }
                13 -> wait("swap for gym") { log.swapForGym(id) }
                14 -> exercise?.let { e -> if (gyms.isNotEmpty()) wait("not here ${e.exercise.name}") { log.notAtThisGym(id, e.id) {} } }
                15 -> before.doneSets.lastOrNull()?.let { (_, set) -> onlyApp = false; mayChangeDone = true; wait("untick") { log.change(id, "untick") { it.untick(set.id) } } }
                16 -> wait(if (chance(50)) "ease back" else "usual") { if (steps.last() == "ease back") log.easeBackIn() else log.useUsualWeights() }
                17 -> wait("cardio") { log.startCardio("std-${cardio.random(random)}") {} }
            }
            val after = current()!!
            sane(after, most)
            saysTheTruth(id, after)
            if (!mayChangeDone) assertTrue(problem("a set that was done changed: $doneBefore -> ${numbers(after)}"), numbers(after).containsAll(doneBefore))
            if (after != before && chance(35)) {
                val change = log.lastChange
                if (change != null && change.workoutId == id && steps.last() !in listOf("ease back", "usual")) {
                    wait("undo") { log.undo() }
                    assertEquals(problem("undo"), before, current())
                }
            }
            untouched()
        }
        val end = current()!!
        val swaps = GymSwapMemory.of(app).now.value.swaps
        read { programChanges(end, today, swaps); restSuggestions(id, end, today) { false }; newRecords(id, end) }
        if (end.doneSets.isNotEmpty()) {
            val keep = read { programChanges(end, today, swaps) }
            wait("finish") { log.finish(id, end.name, null, keep) {} }
            assertEquals(problem("history changed"), history, read { all(WORKOUT).associate { it.id to it.data } }.filterKeys { it in history })
            val saved = current()!!
            assertEquals(end.exercises, saved.exercises)
            // The next one can be made from whatever was kept.
            read {
                val program = activeProgram(today)!!.data
                program.routines.forEach { sane(newWorkout("program-1", it, now().plusDays(2), library), most) }
                rearranged(today); dayOf(today.plusDays(1))
                // The pages that look back must agree with the workouts, whatever is in them.
                val year = yearRecap(today.year, today)
                val workouts = all(WORKOUT).filter { it.data.endedAt != null && it.data.doneSets.isNotEmpty() && it.data.day.year == today.year }
                assertEquals(workouts.size, year.lifting.workouts)
                assertEquals(workouts.sumOf { (id, _, workout) -> newRecords(id, workout).values.sumOf { it.size } }, year.lifting.records.sumOf { it.counts.values.sum() })
                recovery(now()).values.forEach { assertTrue(problem("recovery ${it.share}"), it.share in 0.0..1.0) }
                standings(withMax = true); patterns(today); cardioWeek(today)
            }
        } else wait("delete") { log.delete(id) {} }
    }
}
