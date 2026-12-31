package com.thelab.claude

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import com.sun.net.httpserver.HttpServer
import com.thelab.core.data.LabStore
import com.thelab.core.data.RawRecord
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
class SyncPiecesTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun onlyListedFieldsAndKindsLeaveThePhone() {
        val targets = """{"effective_from":"2031-04-05","every_day":{"energy_cal":1,"secret":"x"},"training_day":null,"rest_day":null,"note":"x"}"""
        val data = RawRecord("targets", "made-up-1", 7, 0, targets).outgoing(ALL_ON)!!.getValue("data").jsonObject
        assertEquals(setOf("effective_from", "every_day", "training_day", "rest_day"), data.keys)
        assertEquals(setOf("energy_cal", "protein_mg", "carbs_mg", "fat_mg", "fiber_mg"), data.getValue("every_day").jsonObject.keys)
        assertEquals("a missing number is unknown, not zero", JsonNull, data.getValue("every_day").jsonObject["fat_mg"])

        assertNull(RawRecord("proposal", "made-up-2", 8, 0, "{}").outgoing(ALL_ON))
        assertNull(RawRecord("some_new_kind", "made-up-3", 9, 0, "{}").outgoing(ALL_ON))
        assertNull("not even that it was deleted", RawRecord("weigh_in", "made-up-4", 9, 0, null).outgoing(ALL_ON.copy(weight = false)))
    }

    @Test
    fun theMadeUpDataGoesOutUnchanged() {
        for (record in madeUpRecords) {
            val raw = RawRecord(record.text("kind"), record.text("id"), record.text("rev").toLong(), 0, record["data"].toString())
            assertEquals(record, raw.outgoing(ALL_ON))
        }
    }

    @Test
    fun workoutsGoOutWithoutTheOwnersNotes() {
        val saved = madeUpWorkouts.getValue("saved").jsonArray.map { it.jsonObject }
        val sent = saved.map { RawRecord(it.text("kind"), it.text("id"), it.text("rev").toLong(), 0, it["data"].toString()).outgoing(ALL_ON) }
        assertEquals(madeUpWorkouts.getValue("sent").jsonArray.toList(), sent)
        assertTrue("there are notes to leave out", "\"note\":\"" in saved.toString())
        assertFalse("note" in sent.toString())
        assertTrue(saved.all { RawRecord(it.text("kind"), it.text("id"), 1, 0, it["data"].toString()).outgoing(ALL_ON.copy(workouts = false)) == null })
    }

    @Test
    fun waterPlansOwnFoodsAndGoalsGoOutWithoutWhatOnlyThePhoneNeeds() {
        val saved = madeUpMore.getValue("saved").jsonArray.map { it.jsonObject }
        fun out(sections: Sections) = saved.map { RawRecord(it.text("kind"), it.text("id"), it.text("rev").toLong(), 0, it["data"].toString()).outgoing(sections) }
        val sent = out(ALL_ON)
        assertEquals(madeUpMore.getValue("sent").jsonArray.toList(), sent)
        for (field in listOf("barcode", "food_id", "extra_sets", "made-up-flask")) {
            assertTrue("$field is there to leave out", field in saved.toString())
            assertFalse(field, field in sent.toString())
        }
        assertEquals("each follows its switch", setOf("set_goals", "ease_back"), out(ALL_ON.copy(nutrition = false)).filterNotNull().map { it.text("kind") }.toSet())
    }

    @Test
    fun habitsGoOutAsWorkedOutSeparately() = runBlocking {
        val store = LabStore.of(app)
        store.fillWithMadeUpData(withHabits = true)
        val sent = store.read { outgoingHabits("made-up-sync", AT.toLocalDate()) }
        assertEquals(expectedHabits, JsonObject(sent - "sync_id"))
        assertEquals(JsonPrimitive("made-up-sync"), sent["sync_id"])
    }

    @Test
    fun aConnectionFromBeforeHabitsAndWorkoutsDoesNotStartSendingThem() {
        val saved = """{"address":"https://relay.example","lockedKey":"locked:x","phase":"connected","sections":{"nutrition":true,"weight":true,"goals":true}}"""
        app.getSharedPreferences("claude_connection", Context.MODE_PRIVATE).edit().putString("connection", saved).commit()
        assertEquals(ALL_ON.copy(habits = false, workouts = false), ConnectionStore(app).connection.value!!.sections)
    }

    @Test
    fun partsStayWithinTheRelaysLimits() {
        val long = """{"name":"${"é".repeat(90_000)}"}"""
        val records = List(450) { RawRecord("food_entry", "made-up-$it", 1, 0, long).outgoing(ALL_ON)!! }
        val parts = records.inParts()
        assertEquals(records, parts.flatten())
        assertTrue(parts.all { it.size <= 100 && it.toString().toByteArray().size < 500 * 1024 })
        assertTrue(emptyList<JsonObject>().inParts().isEmpty())
    }

    @Test
    fun onlyEncryptedAddressesAreAccepted() {
        val good = "https://the-lab-relay.example.workers.dev"
        for (typed in listOf(good, "$good/", "$good/mcp", " The-Lab-Relay.Example.workers.dev ")) assertEquals(good, relayAddress(typed))
        for (typed in listOf("", "relay", "http://relay.example", "https://me@relay.example", "two words.example")) assertNull(typed, relayAddress(typed))
    }

    /** A made-up web server, to see what the app does with answers that aren't the relay's. */
    private fun answering(status: Int, text: String, check: suspend (Relay) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            if (status == 302) exchange.responseHeaders.add("Location", "/elsewhere")
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(status, 0)
            exchange.responseBody.use { it.write(text.toByteArray()) }
        }
        server.start()
        try {
            runBlocking { check(HttpRelay("http://127.0.0.1:${server.address.port}")) }
        } finally {
            server.stop(0)
        }
    }

    private val body = buildJsonObject { put("made_up", true) }

    @Test
    fun aHotelWifiPageIsNotAnAnswer() {
        for (status in listOf(200, 302, 401, 404)) answering(status, "<html>Log in to the wifi</html>") { relay ->
            val error = assertThrows(IOException::class.java) { runBlocking { relay.call("POST", "start", body, "made-up") } }
            assertFalse("$status", error is RelayRefused)
        }
    }

    @Test
    fun theRelaysOwnNoIsUnderstoodAlsoWhenSomethingWasSent() = answering(401, """{"error":"not_connected","message":"x"}""") { relay ->
        val error = assertThrows(RelayRefused::class.java) { runBlocking { relay.call("POST", "start", body, "made-up") } }
        assertEquals(401 to "not_connected", error.status to error.code)
    }

    @Test
    fun androidIsAskedToSyncOnceAndToKeepTrying() {
        val jobs = SyncJobs(app)
        val android = app.getSystemService(JobScheduler::class.java)
        repeat(3) { jobs.soon(); jobs.regularly() }
        assertEquals(2, android.allPendingJobs.size)
        assertTrue(android.allPendingJobs.all { it.isPersisted && it.requiredNetwork != null && it.backoffPolicy == JobInfo.BACKOFF_POLICY_EXPONENTIAL })
        jobs.stop()
        assertTrue(android.allPendingJobs.isEmpty())
    }

    @Test
    fun nothingLoggedAsAJobEndsIsForgotten() {
        assertTrue("nothing is waiting", Requests.ask(isListed = false))
        assertFalse("the waiting job covers it", Requests.ask(isListed = true))
        Requests.started()
        assertFalse(Requests.ask(isListed = true))
        assertTrue("logged while it ran, so it goes on", Requests.goOn(done = true))
        assertFalse(Requests.goOn(done = true))
        assertTrue("Android still lists the job that just ended", Requests.ask(isListed = true))
        assertFalse(Requests.ask(isListed = true))
        Requests.started()
        Requests.stopped()
        assertFalse("Android starts a stopped job again", Requests.ask(isListed = true))
    }

    @Test
    fun savingSomethingAsksForASyncOnlyWhileConnected() = runBlocking {
        val store = LabStore.of(app)
        val saved = ConnectionStore(app)
        val schedule = FakeSchedule()
        val sync = ClaudeSync(store, saved, FakeKeyLock(), schedule, relayAt = { Relay { _, _, _, _ -> throw IOException() } })
        sync.keepUpToDate()
        store.logWeight()
        Thread.sleep(300)
        assertEquals(0, schedule.soon)
        saved.update { Connection("https://relay.example", "locked:x", Connection.Phase.CONNECTED, ALL_ON, ALL_ON, syncedRev = 1) }
        Thread.sleep(300)
        assertEquals("already copied", 0, schedule.soon)
        store.logWeight()
        val end = System.currentTimeMillis() + 5000
        while (schedule.soon == 0 && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(1, schedule.soon)
    }

    @Test
    fun whatIsSavedCanBeReadAgain() {
        val connection = Connection("https://relay.example", "locked:x", Connection.Phase.DISCONNECTING, ALL_ON, ALL_ON, RunningSync("id", true, 0, 9), 4, "2031-04-06T10:15:00Z", Problem.KEY_LOST)
        ConnectionStore(app).update { connection }
        assertEquals(connection, ConnectionStore(app).connection.value)
        ConnectionStore(app).setupTry = SetupTry("https://relay.example", "locked:y")
        assertEquals("locked:y", ConnectionStore(app).setupTry!!.lockedKey)
    }
}
