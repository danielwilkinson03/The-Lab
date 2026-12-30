package com.thelab.claude

import com.thelab.claude.Connection.Phase
import com.thelab.core.data.EXERCISE
import com.thelab.core.data.EXERCISE_SETTINGS
import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.GOAL
import com.thelab.core.data.Goal
import com.thelab.core.data.LabStore
import com.thelab.core.data.LifePause
import com.thelab.core.data.Muscle
import com.thelab.core.data.PlannedExercise
import com.thelab.core.data.PlannedSet
import com.thelab.core.data.Program
import com.thelab.core.data.RECIPE
import com.thelab.core.data.Routine
import com.thelab.core.data.SetType
import com.thelab.core.data.Tracking
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.WATER_ENTRY
import com.thelab.core.data.WATER_GOAL
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.data.Workout
import com.thelab.core.data.WorkoutExercise
import com.thelab.core.data.activeProgram
import com.thelab.core.data.approve
import com.thelab.core.data.follow
import com.thelab.core.data.habit
import com.thelab.core.data.oneTimeWorkouts
import com.thelab.core.data.openBackup
import com.thelab.core.data.replaceUnreadable
import com.thelab.core.data.saveBackup
import com.thelab.core.data.saveProgram
import com.thelab.core.data.setHabitDone
import com.thelab.core.data.startLifePause
import com.thelab.core.data.total
import com.thelab.core.data.waitingProposals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.HttpURLConnection
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.serialization.json.Json

private val LIFTING = setOf("exercise", "exercise_settings", "gym", "program", "active_program", "planned_workout", "workout", "lighter_week", "life_pause", "set_goals", "ease_back")
private val EATING = setOf("planned_food", "custom_food", "recipe", "water_entry", "water_goal", "water_settings")

/** The app's sync against the real relay code. Run it with scripts/test_sync.sh; otherwise it is skipped. */
@RunWith(RobolectricTestRunner::class)
class RealRelayTest {
    private val address = System.getProperty("lab.relay")
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val saved = ConnectionStore(RuntimeEnvironment.getApplication())
    private val keys = FakeKeyLock()
    private val schedule = FakeSchedule()

    /** Runs before a request goes out. Throw here to lose the request. */
    private var before: suspend (method: String, path: String, body: JsonObject?) -> Unit = { _, _, _ -> }

    /** Runs after the relay did what was asked. Throw here to lose its answer. */
    private var after: suspend (method: String, path: String) -> Unit = { _, _ -> }

    private val sent = mutableListOf<String>()
    private var clock = AT
    private var sync = newSync()

    /** The same as closing the app and opening it again: only what was saved is still known. */
    private fun newSync(sentKinds: Int = SENT_KINDS) = ClaudeSync(
        store, ConnectionStore(RuntimeEnvironment.getApplication()), keys, schedule, now = { clock },
        relayAt = { address ->
            val real = HttpRelay(address)
            Relay { method, path, body, key ->
                before(method, path, body)
                real.call(method, path, body, key).also { sent += "$method $path"; after(method, path) }
            }
        },
        sentKinds = sentKinds,
    )

    private fun test(path: String, body: String? = null): JsonObject {
        val request = URI("$address/test/$path").toURL().openConnection() as HttpURLConnection
        if (body != null) {
            request.doOutput = true
            request.outputStream.use { it.write(body.toByteArray()) }
        }
        return Json.parseToJsonElement(request.inputStream.use { it.readBytes().decodeToString() }).jsonObject
    }

    private fun onTheRelay() = test("records").getValue("records").jsonArray.map { it.jsonObject }

    /** Uses one of Claude's tools. */
    private fun claude(tool: String, input: String): JsonObject {
        val request = URI("$address/test/claude").toURL().openConnection() as HttpURLConnection
        request.doOutput = true
        request.setRequestProperty("Content-Type", "application/json")
        request.setRequestProperty("Accept", "application/json, text/event-stream")
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$input}}"""
        request.outputStream.use { it.write(body.toByteArray()) }
        val answer = request.inputStream.use { it.readBytes().decodeToString() }.lines()
            .first { it.removePrefix("data:").trim().startsWith("{") }.removePrefix("data:")
        val text = Json.parseToJsonElement(answer).jsonObject.getValue("result").jsonObject
            .getValue("content").jsonArray.single().jsonObject.text("text")
        return runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse { error("$tool said: $text") }
    }

    private fun lastProposal() = claude("list_proposals", "{}").getValue("proposals").jsonArray.first().jsonObject

    private fun proposeFood(name: String) {
        val input = """{"change":{"type":"food_entry","name":"$name","brand":null,"is_estimate":true,"amount":1,"unit":"bowl","weight_g":null,
            "energy_kcal":521,"protein_g":31.3,"carbs_g":60,"fat_g":14,"fiber_g":null,"eaten_at":"${clock.toLocalDateTime().minusMinutes(5).toString().take(16)}"},
            "reason":"Made-up reason"}""".replace("\n", "")
        assertEquals("waiting", claude("propose_change", input).getValue("proposal").jsonObject.text("status"))
    }

    /** Like changing the setup code in the Cloudflare account. */
    private fun newSetupCode() = "made-up-setup-code-${UUID.randomUUID()}".also { test("setup-code", it) }

    private suspend fun connect(sections: Sections = ALL_ON) = sync.connect(address!!, newSetupCode()) { sections }

    private fun now() = sync.connection.value!!

    /** 60 and 60.0 are the same number. */
    private fun JsonElement.same(): Any? = when (this) {
        is JsonObject -> mapValues { it.value.same() }
        is JsonArray -> map { it.same() }
        is JsonNull -> null
        else -> jsonPrimitive.doubleOrNull ?: jsonPrimitive.content
    }

    /** What the relay should hold: exactly what is on the phone now, for the kinds that are on. */
    private suspend fun assertSameAsPhone(sections: Sections = ALL_ON) {
        val phone = store.read { changes(0, rev) }.filter { it.json != null }.mapNotNull { it.outgoing(sections) }
        val (habits, records) = onTheRelay().partition { it.text("kind") == "habit" }
        assertEquals(phone.map { (it - "deleted").let(::JsonObject).same() }, records.map { it.same() })
        val expected = if (sections.habits) store.read { outgoingHabits("any", clock.toLocalDate()) }.getValue("habits").jsonArray else emptyList()
        assertEquals(expected.map { it.same() }.toSet(), habits.map { it.getValue("data").same() }.toSet())
    }

    @Before
    fun setUp() {
        assumeTrue("needs scripts/test_sync.sh", address != null)
        runBlocking { store.fillWithMadeUpData() }
    }

    @Test
    fun everythingArrivesAndSyncingAgainAddsNothing() = runBlocking {
        connect()
        assertTrue(schedule.regular)
        assertTrue(sync.run())
        assertEquals(madeUpRecords.size, onTheRelay().size)
        assertSameAsPhone()
        assertEquals(store.read { rev }, now().syncedRev)
        assertNotNull(now().copiedAt)
        sent.clear()
        assertTrue(sync.run())
        assertFalse("nothing changed, so no records are sent", "POST records" in sent)
        assertSameAsPhone()
    }

    /** The relay's copy then has records that the phone doesn't, under change numbers that the phone uses again. */
    @Test
    fun afterDamagedDataWasReplacedTheCopyIsMadeAgain() = runBlocking {
        val file = ByteArrayOutputStream()
        store.saveBackup(clock, { file }, { file.toByteArray().inputStream() })
        repeat(3) { store.logWeight(80_000L + it) }
        connect()
        assertTrue(sync.run())
        RuntimeEnvironment.getApplication().getDatabasePath("the-lab.db").writeBytes(ByteArray(8192) { 7 })
        store.replaceUnreadable(openBackup { file.toByteArray().inputStream() })
        repeat(5) { store.logWeight(70_000L + it) }
        sync.startOver()
        assertTrue(sync.run())
        assertSameAsPhone()
        assertFalse(now().startOver)
        store.logWeight(75_000)
        assertTrue(sync.run())
        assertSameAsPhone()
    }

    @Test
    fun habitsFollowTheCalendarAndWhatWasTicked() = runBlocking {
        store.fillWithMadeUpData(withHabits = true)
        connect()
        assertTrue(sync.run())
        assertSameAsPhone()
        fun stretch() = claude("get_habits", "{}").getValue("habits").jsonArray.map { it.jsonObject }.single { it.text("name") == "Stretch" }
        assertEquals("73", stretch().text("strength"))

        // Nothing was saved, but a day went by without it.
        clock = clock.plusDays(2)
        assertTrue(sync.run())
        assertSameAsPhone()
        assertTrue(stretch().text("strength").toInt() < 73)
        val id = stretch().text("id")
        store.edit { setHabitDone(id, clock.toLocalDate(), true) }
        assertTrue(sync.run())
        assertSameAsPhone()

        val noHabits = ALL_ON.copy(habits = false)
        sync.setSections(noHabits)
        assertTrue(sync.run())
        assertSameAsPhone(noHabits)
        sync.setSections(ALL_ON)
        assertTrue(sync.run())
        assertSameAsPhone()
    }

    @Test
    fun aHabitClaudeSuggestsIsChangedOnceItIsApproved() = runBlocking {
        store.fillWithMadeUpData(withHabits = true)
        clock = OffsetDateTime.now()
        connect()
        sync.run()
        val stretch = claude("get_habits", "{}").getValue("habits").jsonArray.map { it.jsonObject }.single { it.text("name") == "Stretch" }
        val input = """{"change":{"type":"habit","habit_id":"${stretch.text("id")}","based_on_version":${stretch.text("version")},"name":"Stretch",
            "weekdays":null,"times_a_week":5,"ticks_itself_by":null},"reason":"Made-up reason"}""".replace("\n", "")
        claude("propose_change", input)
        assertTrue(sync.run())
        assertTrue(store.approve(store.read { waitingProposals(clock) }.single().id, clock))
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals("approved", lastProposal().text("status"))
        assertEquals(5, store.read { habit(stretch.text("id"), clock.toLocalDate()) }!!.habit.timesAWeek)
    }

    @Test
    fun workoutsArriveWithTheirOwnSwitch() = runBlocking {
        store.fillWithMadeUpData(withWorkouts = true, withMore = true)
        store.edit { startLifePause(LifePause.Reason.SICK, clock.toLocalDate()) }
        val noWorkouts = ALL_ON.copy(workouts = false)
        connect(noWorkouts)
        assertTrue(sync.run())
        assertSameAsPhone(noWorkouts)
        assertTrue(onTheRelay().none { it.text("kind") in LIFTING })

        sync.setSections(ALL_ON)
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals(LIFTING, onTheRelay().map { it.text("kind") }.toSet() intersect LIFTING)
        assertFalse("the owner's notes stay on the phone", "\"note\"" in onTheRelay().toString())
        assertFalse("only the days of a pause are sent, never the reason", "sick" in onTheRelay().toString())

        sync.setSections(noWorkouts)
        assertTrue(sync.run())
        assertTrue(onTheRelay().none { it.text("kind") in LIFTING })
    }

    @Test
    fun waterPlansAndOwnFoodsFollowTheFoodSwitch() = runBlocking {
        store.fillWithMadeUpData(withWorkouts = true, withMore = true)
        connect()
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals(EATING, onTheRelay().map { it.text("kind") }.toSet() intersect EATING)
        val foods = claude("get_my_foods", "{}").toString()
        assertTrue("Made-up oat bar" in foods && "Made-up lentil soup" in foods)

        val noFood = ALL_ON.copy(nutrition = false)
        sync.setSections(noFood)
        assertTrue(sync.run())
        assertSameAsPhone(noFood)
        assertTrue(onTheRelay().none { it.text("kind") in EATING })
    }

    /** What an update of the app newly sends was saved long before, so it must go out without a new change to it. */
    @Test
    fun anUpdateThatSendsMoreSendsEverythingOnceMore() = runBlocking {
        connect()
        assertTrue(sync.run())
        sync = newSync(SENT_KINDS + 1)
        sent.clear()
        before = { _, path, _ -> if (path == "finish") throw IOException("offline") }
        assertFalse(sync.run())
        before = { _, _, _ -> }
        sync = newSync(SENT_KINDS + 1)
        assertTrue(sync.run())
        assertTrue("POST records" in sent)
        assertEquals(SENT_KINDS + 1, now().kinds)
        assertSameAsPhone()
        sent.clear()
        assertTrue(sync.run())
        assertFalse("only once", "POST records" in sent)
    }

    @Test
    fun aProgramClaudeSuggestsIsChangedOnceItIsApproved() = runBlocking {
        clock = OffsetDateTime.now()
        // The relay uses the real date for suggestions, and the made-up program only starts in 2031.
        fun planned(id: String, name: String, sets: PlannedSet) = PlannedExercise(
            "made-up-$id", "std-$id", Exercise(name, Muscle.CHEST, emptyList(), Equipment.BARBELL, Tracking.WEIGHT_REPS), listOf(sets), superset = 1, note = "Made-up note",
        )
        val exercises = listOf(
            planned("barbell-bench-press", "Barbell bench press", PlannedSet(SetType.WORKING, repsMin = 8, repsMax = 12, rirTenths = 20)),
            planned("pull-up", "Pull-up", PlannedSet(SetType.WORKING, repsMin = 5, rirTenths = 15)),
        )
        val saved = Program(clock.toLocalDate(), "made-up-mine", "Mine", Program.Order.NEXT_IN_LINE, listOf(Routine("made-up-day", "Upper", exercises)))
        store.edit { saveProgram(saved, clock.toLocalDate()); follow(saved.programId, clock.toLocalDate()) }
        connect()
        sync.run()
        val old = store.read { activeProgram(clock.toLocalDate()) }!!
        val program = claude("get_programs", "{}").getValue("program").jsonObject
        val upper = program.getValue("routines").jsonArray.first().jsonObject
        val (bench, pullUp) = upper.getValue("exercises").jsonArray.map { it.jsonObject.text("id") }
        val input = """{"change":{"type":"program","program_id":"${program.text("program_id")}","based_on_version":${program.text("version")},
            "name":"Upper only","weight_unit":"lb","order":"next_in_line","follow":true,"routines":[{"id":"${upper.text("id")}","name":"Upper","exercises":[{"keep":"$pullUp"},{"keep":"$bench"}]}]},
            "reason":"Made-up reason"}""".replace("\n", "")
        claude("propose_change", input)
        assertTrue(sync.run())
        assertEquals("nothing changes before yes", old, store.read { activeProgram(clock.toLocalDate()) })
        assertTrue(store.approve(store.read { waitingProposals(clock) }.single().id, clock))
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals("approved", lastProposal().text("status"))
        val new = store.read { activeProgram(clock.toLocalDate()) }!!.data
        assertEquals("Upper only", new.name)
        // What was kept is exactly as it was, with its notes, only in the new order.
        val before = old.data.routines.first().exercises.associateBy { it.id }
        assertEquals(listOf(before.getValue(pullUp), before.getValue(bench)), new.routines.single().exercises)
    }

    @Test
    fun changesAndDeletionsFollow() = runBlocking {
        connect()
        sync.run()
        val id = store.logWeight()
        store.edit { delete(WEIGH_IN, all(WEIGH_IN).first().id) }
        assertTrue(sync.run())
        assertSameAsPhone()
        store.edit { change(WEIGH_IN, id, weighIn(90_000)) }
        store.edit { delete(WEIGH_IN, id) }
        assertTrue(sync.run())
        assertSameAsPhone()
    }

    @Test
    fun goingOfflineAtAnyPointLosesNothing() = runBlocking {
        connect()
        // Enough for three parts of 100, all with the same change number.
        store.edit { repeat(250) { add(WEIGH_IN, weighIn(70_000L + it)) } }
        // Each round breaks a different request, first on the way there and then on the way back.
        for (loseAnswer in listOf(false, true)) {
            for (failAt in 1..12) {
                store.logWeight()
                var requests = 0
                val lose = { if (++requests == failAt) throw IOException("offline") }
                before = { _, _, _ -> if (!loseAnswer) lose() }
                after = { _, _ -> if (loseAnswer) lose() }
                sync = newSync()
                if (requests < failAt && !sync.run()) {
                    assertEquals(Problem.UNREACHABLE, now().problem)
                }
                store.logWeight()
                before = { _, _, _ -> }
                after = { _, _ -> }
                sync = newSync()
                assertTrue("back online after request $failAt", sync.run())
                assertNull(now().problem)
                assertSameAsPhone()
            }
        }
    }

    @Test
    fun anInterruptedFirstSyncIsReportedAndCarriesOnWhereItWas() = runBlocking {
        connect()
        store.edit { repeat(250) { add(WEIGH_IN, weighIn(70_000L + it)) } }
        before = { _, path, body -> if (path == "records" && body!!.text("part") == "3") throw IOException("offline") }
        assertFalse(sync.run())
        assertEquals(Problem.UNREACHABLE, now().problem)
        assertNull(now().copiedAt)
        val status = HttpRelay(address!!).call("GET", "status", null, keys.open(now().lockedKey))
        assertFalse(status.getValue("complete").jsonPrimitive.boolean)

        val parts = mutableListOf<String>()
        before = { _, path, body -> if (path == "records") parts += body!!.text("part") }
        sync = newSync()
        assertTrue(sync.run())
        assertEquals("parts 1 and 2 are not sent again", "3", parts.first())
        assertSameAsPhone()
    }

    @Test
    fun loggingDuringASyncIsIncludedBeforeItCountsAsDone() = runBlocking {
        connect()
        var logged = 0
        before = { _, path, _ -> if (path == "finish" && logged++ < 2) store.logWeight() }
        assertTrue(sync.run())
        assertEquals(3, sent.count { it == "POST finish" })
        assertSameAsPhone()
    }

    @Test
    fun switchingAKindOffDeletesItAndOnBringsItBack() = runBlocking {
        connect()
        sync.run()
        val noWeight = ALL_ON.copy(weight = false)
        sync.setSections(noWeight)
        assertEquals("still there until the relay confirms", ALL_ON, now().confirmed)
        assertTrue(sync.run())
        assertEquals(noWeight, now().confirmed)
        assertTrue(onTheRelay().none { it.text("kind").startsWith("weigh") })
        store.logWeight()
        assertTrue(sync.run())
        assertSameAsPhone(noWeight)
        sync.setSections(ALL_ON)
        assertTrue(sync.run())
        assertSameAsPhone()
    }

    @Test
    fun switchingOffDuringASyncLeavesNothingBehind() = runBlocking {
        connect()
        val noFood = ALL_ON.copy(nutrition = false)
        for (moment in listOf("start", "records", "finish")) {
            sync.setSections(ALL_ON)
            sync.run()
            store.logWeight()
            after = { _, path -> if (path == moment) sync.setSections(noFood) }
            assertTrue(sync.run())
            assertSameAsPhone(noFood)
            after = { _, _ -> }
        }
    }

    @Test
    fun disconnectingDeletesTheCopyEvenIfItTakesAWhile() = runBlocking {
        connect()
        sync.run()
        val key = keys.open(now().lockedKey)
        sync.disconnect()
        before = { _, _, _ -> throw IOException("offline") }
        assertFalse(sync.run())
        assertEquals(Phase.DISCONNECTING, now().phase)
        assertEquals(Problem.UNREACHABLE, now().problem)
        assertTrue(onTheRelay().isNotEmpty())

        // The relay does it, but the answer gets lost.
        before = { _, _, _ -> }
        after = { _, path -> if (path == "copy") throw IOException("offline") }
        sync = newSync()
        assertFalse(sync.run())
        after = { _, _ -> }
        assertTrue(sync.run())
        assertNull(sync.connection.value)
        assertFalse(schedule.regular)
        assertTrue(onTheRelay().isEmpty())
        val refused = assertThrows(RelayRefused::class.java) { runBlocking { HttpRelay(address!!).call("GET", "status", null, key) } }
        assertEquals("not_connected", refused.code)
        assertEquals("the phone still has everything", madeUpRecords.size, store.read { changes(0, rev) }.size)
    }

    @Test
    fun disconnectingDuringASyncStopsIt() = runBlocking {
        connect()
        after = { _, path -> if (path == "start") sync.disconnect() }
        assertFalse(sync.run())
        assertFalse("POST records" in sent)
        assertTrue(sync.run())
        assertNull(sync.connection.value)
        assertTrue(onTheRelay().isEmpty())
    }

    @Test
    fun aReinstalledAppReconnectsWithANewCode() = runBlocking {
        connect()
        sync.run()
        val oldPhone = sync
        // Another install: nothing saved, the data restored from a backup, and more logged since.
        RuntimeEnvironment.getApplication().deleteSharedPreferences("claude_connection")
        sync = newSync()
        assertNull(sync.connection.value)
        val used = assertThrows(RelayRefused::class.java) { runBlocking { sync.connect(address!!, "made-up-wrong-code-0000000000") { ALL_ON } } }
        assertEquals("wrong_setup_code", used.code)
        connect()
        store.logWeight()
        assertTrue(sync.run())
        assertSameAsPhone()

        assertTrue("no point in trying again", oldPhone.run())
        assertEquals(Phase.CUT_OFF, oldPhone.connection.value!!.phase)
    }

    @Test
    fun aPhoneThatWasCutOffCanConnectAgainOrDeleteTheCopy() = runBlocking {
        connect()
        sync.run()
        newSetupCode()
        assertTrue(sync.run())
        assertEquals(Phase.CUT_OFF, now().phase)
        connect()
        assertTrue(sync.run())
        assertSameAsPhone()

        newSetupCode()
        sync.run()
        sync.disconnect()
        assertTrue(sync.run())
        assertNull(sync.connection.value)
        assertTrue(onTheRelay().isEmpty())
    }

    @Test
    fun disconnectingWhileReconnectingStillDeletesTheCopy() = runBlocking {
        connect()
        sync.run()
        val code = newSetupCode()
        sync.run()
        after = { _, path -> if (path == "pair") sync.disconnect() }
        sync.connect(address!!, code) { ALL_ON }
        assertEquals(Phase.DISCONNECTING, now().phase)
        assertTrue(sync.run())
        assertNull(sync.connection.value)
        assertTrue(onTheRelay().isEmpty())
        val again = assertThrows(RelayRefused::class.java) { runBlocking { sync.connect(address, code) { ALL_ON } } }
        assertEquals("setup_code_used", again.code)
    }

    @Test
    fun aSwitchFlippedWhileConnectingCounts() = runBlocking {
        var choice = ALL_ON
        before = { _, path, _ -> if (path == "pair") choice = ALL_ON.copy(weight = false) }
        sync.connect(address!!, newSetupCode()) { choice }
        sync.run()
        assertSameAsPhone(ALL_ON.copy(weight = false))
    }

    @Test
    fun aRebuildThatWasCutOffDoesNotLookUpToDate() = runBlocking {
        connect(ALL_ON.copy(weight = false))
        sync.run()
        sync.setSections(ALL_ON)
        before = { _, path, _ -> if (path == "records") throw kotlin.coroutines.cancellation.CancellationException("Android stopped it") }
        runCatching { sync.run() }
        assertNull("nothing counts as copied", now().syncedRev)
        assertNotNull(now().running)
        before = { _, _, _ -> }
        sync = newSync()
        assertTrue(sync.run())
        assertSameAsPhone()
    }

    @Test
    fun theUnitTheScreensUseIsSentEvenIfItWasNeverPicked() = runBlocking {
        RuntimeEnvironment.getApplication().openOrCreateDatabase("the-lab.db", 0, null).use { it.execSQL("DELETE FROM records") }
        connect()
        assertTrue(sync.run())
        assertEquals(listOf("preferences"), onTheRelay().map { it.text("kind") })
        assertSameAsPhone()
    }

    @Test
    fun aLostAnswerDuringSetupDoesNotWasteTheCode() = runBlocking {
        val code = newSetupCode()
        after = { _, _ -> throw IOException("offline") }
        assertThrows(IOException::class.java) { runBlocking { sync.connect(address!!, code) { ALL_ON } } }
        assertNull(sync.connection.value)
        after = { _, _ -> }
        sync = newSync()
        sync.connect(address!!, code) { ALL_ON }
        assertTrue(sync.run())
        assertSameAsPhone()
        val key = now().lockedKey
        newSetupCode().let { sync.run(); sync.connect(address, it) { ALL_ON } }
        assertFalse("every setup that worked gets its own key", key == now().lockedKey)
    }

    @Test
    fun whatClaudeSuggestsIsAddedOnceItIsApproved() = runBlocking {
        // The relay dates suggestions by its own clock.
        clock = OffsetDateTime.now()
        connect()
        sync.run()
        val before = store.read { all(FOOD_ENTRY) }

        proposeFood("Made-up chili")
        // The answer to the first try gets lost.
        after = { _, path -> if (path == "proposals") throw IOException("offline") }
        sync.run()
        after = { _, _ -> }
        assertTrue(sync.run())
        val waiting = store.read { waitingProposals(clock) }.single()
        assertEquals("nothing changes by itself", before, store.read { all(FOOD_ENTRY) })
        assertSameAsPhone()

        assertTrue(store.approve(waiting.id, clock))
        val added = (store.read { all(FOOD_ENTRY) } - before.toSet()).single().data
        assertEquals("Made-up chili" to "claude_estimate", added.name to added.source)
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals("approved", lastProposal().text("status"))
        assertTrue(sync.run())
        assertEquals("only once", before.size + 1, store.read { all(FOOD_ENTRY) }.size)
    }

    @Test
    fun aMealClaudeSuggestsIsAddedFoodByFood() = runBlocking {
        clock = OffsetDateTime.now()
        connect()
        sync.run()
        val before = store.read { all(FOOD_ENTRY) }
        fun food(name: String, kcal: Int) = """{"name":"$name","brand":null,"is_estimate":true,"amount":2,"unit":"slices","weight_g":null,
            "energy_kcal":$kcal,"protein_g":5.4,"carbs_g":29.5,"fat_g":2,"fiber_g":null}"""
        val input = """{"change":{"type":"meal","eaten_at":"${clock.toLocalDateTime().minusMinutes(5).toString().take(16)}",
            "foods":[${food("Toast", 160)},${food("Cheese", 220)}]},"reason":"Made-up reason"}""".replace("\n", "")
        claude("propose_change", input)
        assertTrue(sync.run())
        assertEquals("nothing changes by itself", before, store.read { all(FOOD_ENTRY) })
        assertTrue(store.approve(store.read { waitingProposals(clock) }.single().id, clock))
        val added = store.read { all(FOOD_ENTRY) } - before.toSet()
        assertEquals(listOf("Toast", "Cheese"), added.map { it.data.name })
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals("approved", lastProposal().text("status"))
        assertTrue(sync.run())
        assertEquals("only once", before.size + 2, store.read { all(FOOD_ENTRY) }.size)
    }

    @Test
    fun aRecipeClaudeSuggestsIsAddedOnceAndNotLogged() = runBlocking {
        clock = OffsetDateTime.now()
        connect()
        sync.run()
        val (before, logged) = store.read { all(RECIPE) to all(FOOD_ENTRY) }
        val input = """{"change":{"type":"recipe","name":"Made-up curry","servings":3,"ingredients":[
            {"name":"Chicken","amount":1.5,"unit":"1 lb","weight_g":680.4,"energy_kcal":816,"protein_g":153,"carbs_g":0,"fat_g":18,"fiber_g":0},
            {"name":"Coconut milk","amount":1,"unit":"can","weight_g":null,"energy_kcal":720,"protein_g":7,"carbs_g":11,"fat_g":72,"fiber_g":null}]},
            "reason":"Made-up reason"}""".replace("\n", "")
        val proposed = claude("propose_change", input).getValue("proposal").jsonObject.getValue("change").jsonObject
        assertTrue(sync.run())
        assertEquals("nothing changes by itself", before, store.read { all(RECIPE) })
        assertTrue(store.approve(store.read { waitingProposals(clock) }.single().id, clock))
        val added = (store.read { all(RECIPE) } - before.toSet()).single().data
        assertEquals("1 can", added.ingredients[1].unit)
        assertEquals(1_536_000L, added.total.energyCal)
        assertEquals("Claude sees the same serving", "512", proposed.getValue("one_serving").jsonObject.text("energy_kcal"))
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals("approved", lastProposal().text("status"))
        assertTrue(sync.run())
        assertEquals("only once", before.size + 1, store.read { all(RECIPE) }.size)
        assertEquals("nothing was logged as eaten", logged, store.read { all(FOOD_ENTRY) })
    }

    @Test
    fun suggestionsAreSavedBeforeTheRelayDeletesThem() = runBlocking {
        clock = OffsetDateTime.now()
        connect()
        sync.run()
        proposeFood("Made-up soup")
        sync.setSections(ALL_ON.copy(nutrition = false))
        assertTrue(sync.run())
        assertEquals(1, store.read { waitingProposals(clock) }.size)

        sync.setSections(ALL_ON)
        sync.run()
        proposeFood("Made-up stew")
        sync.disconnect()
        assertTrue(sync.run())
        assertEquals(2, store.read { waitingProposals(clock) }.size)
    }

    @Test
    fun aSignInCodeCanBeMade() = runBlocking {
        connect()
        val code = sync.newSignInCode()
        assertTrue(Regex("[A-Z2-9]{4}-[A-Z2-9]{4}").matches(code.code))
    }

    @Test
    fun aWorkoutClaudePlansForOneDayGoesBackAndForth() = runBlocking {
        clock = OffsetDateTime.now()
        val today = clock.toLocalDate()
        connect()
        sync.run()
        val input = """{"change":{"type":"planned_workout","day":"${today.plusDays(1)}","name":"Hotel gym","weight_unit":"lb","exercises":[
            {"exercise_id":"std-pull-up","sets":[{"count":2,"reps_min":5}]},
            {"new_exercise":{"name":"Suitcase squat","main_muscle":"quads","equipment":"other","tracking":"weight_reps"},"sets":[{"reps_min":12}]}]},"reason":"Made-up reason"}""".replace("\n", "")
        claude("propose_change", input)
        // Opening the app is enough to see it.
        sync.checkSuggestions().join()
        assertTrue(store.approve(store.read { waitingProposals(clock) }.single().id, clock))
        assertTrue(sync.run())
        assertSameAsPhone()
        val planned = store.read { oneTimeWorkouts(today) }.single()
        fun waiting() = claude("get_programs", "{}").getValue("one_time_workouts").jsonArray.map { it.jsonObject.text("id") }
        assertEquals("Claude can change it later", listOf(planned.id), waiting())

        val exercise = planned.data.exercises.last()
        assertEquals("the new exercise is in the list now", "Suitcase squat", store.read { get(EXERCISE, exercise.exerciseId) }!!.data.name)
        val doing = WorkoutExercise("made-up-doing", exercise.id, exercise.exerciseId, exercise.exercise, null, null, null, emptyList())
        store.edit { add(WORKOUT, Workout(today, clock.truncatedTo(ChronoUnit.SECONDS), null, "Hotel gym", null, null, null, null, listOf(doing))) }
        assertTrue(sync.run())
        assertEquals("it was started", emptyList<String>(), waiting())
        assertEquals(emptyList<Any>(), store.read { oneTimeWorkouts(today) })
    }

    @Test
    fun aPhaseAndExerciseSettingsAreChangedOnceApproved() = runBlocking {
        clock = OffsetDateTime.now()
        connect()
        sync.run()
        claude("propose_change", """{"change":{"type":"exercise_settings","weight_unit":"kg","exercises":[{"exercise_id":"std-pull-up","rest_seconds":90}]},"reason":"Made-up reason"}""")
        val goal = """{"type":"goal","based_on_version":null,"phase":"maintain","weight_unit":"kg","weekly_change":0,"goal_weight":null,
            "every_day":{"energy_kcal":2400,"protein_g":160,"carbs_g":260,"fat_g":80,"fiber_g":null},"training_day":null,"rest_day":null}""".replace("\n", "")
        claude("propose_change", """{"change":$goal,"reason":"Made-up reason"}""")
        assertTrue(sync.run())
        val waiting = store.read { waitingProposals(clock) }
        assertEquals(2, waiting.size)
        waiting.forEach { assertTrue(store.approve(it.id, clock)) }
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals(90L, store.read { get(EXERCISE_SETTINGS, "std-pull-up") }!!.data.restS)
        assertEquals(Goal.Phase.MAINTAIN, store.read { inForce(GOAL, clock.toLocalDate()) }!!.data.phase)
    }

    @Test
    fun waterAndAPlannedMealAreAddedOnceApproved() = runBlocking {
        clock = OffsetDateTime.now()
        val today = clock.toLocalDate()
        connect()
        sync.run()
        val eaten = store.read { all(FOOD_ENTRY) }
        val drunkAt = clock.toLocalDateTime().minusMinutes(5).toString().take(16)
        claude("propose_change", """{"change":{"type":"water_entry","eaten_at":"$drunkAt","name":"Bottle","volume":16.9,"volume_unit":"fl_oz"},"reason":"Made-up reason"}""")
        claude("propose_change", """{"change":{"type":"water_goal","based_on_version":null,"a_day":80,"volume_unit":"fl_oz"},"reason":"Made-up reason"}""")
        val meal = """{"type":"planned_meal","planned_for":"${today.plusDays(1)}T19:00","foods":[{"name":"Salmon","brand":null,"is_estimate":true,"amount":1,
            "unit":"fillet","weight_g":170,"energy_kcal":350,"protein_g":38,"carbs_g":0,"fat_g":21,"fiber_g":0}]}""".replace("\n", "")
        claude("propose_change", """{"change":$meal,"reason":"Made-up reason"}""")
        assertTrue(sync.run())
        val waiting = store.read { waitingProposals(clock) }
        assertEquals(3, waiting.size)
        assertTrue("nothing changes by itself", store.read { all(WATER_ENTRY).isEmpty() && all(WATER_GOAL).isEmpty() && all(PLANNED_FOOD).isEmpty() })
        waiting.forEach { assertTrue(store.approve(it.id, clock)) }
        assertTrue(sync.run())
        assertSameAsPhone()
        assertEquals("499793", store.read { all(WATER_ENTRY) }.single().data.volumeUl.toString())
        assertEquals("a plan isn't eaten yet", eaten, store.read { all(FOOD_ENTRY) })
        assertTrue("Claude sees the plan", "Salmon" in claude("get_meal_plan", "{}").toString())
        assertEquals("80", claude("get_water", """{"from":"$today","to":"$today"}""").getValue("current_goal").jsonObject.text("a_day"))
    }
}
