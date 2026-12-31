package com.thelab.claude

import androidx.compose.material3.Surface
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.thelab.claude.Connection.Phase
import com.thelab.core.data.LabStore
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

/** Uses the connection screen the way a person would. The relay's answers are made up; RealRelayTest uses the real one. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val saved = ConnectionStore(RuntimeEnvironment.getApplication())
    private val keys = FakeKeyLock()
    private val sent = mutableListOf<String>()

    /** Set to make every request fail. */
    private var failure: IOException? = null

    private val sync = ClaudeSync(store, saved, keys, FakeSchedule(), relayAt = { address ->
        Relay { method, path, _, _ -> answer(method, "$address/$path") }
    })

    private suspend fun answer(method: String, url: String): JsonObject {
        failure?.let { throw it }
        sent += "$method $url"
        val json = when (url.substringAfterLast('/')) {
            "sections" -> """{"synced_rev":null,"running_sync":null}"""
            "start" -> """{"sync_id":"x","parts_received":0,"received_through":null}"""
            "finish" -> """{"synced_rev":${store.read { rev }},"complete":true,"data_as_of":"2031-04-06T10:15:00Z"}"""
            "sign-in-code" -> """{"code":"ABCD-2345","expires_at":"${Instant.now().plusSeconds(600)}"}"""
            else -> "{}"
        }
        return Json.parseToJsonElement(json).jsonObject
    }

    private fun show(connection: Connection? = null) {
        saved.update { connection }
        val model = ClaudeConnectionModel(sync)
        compose.setContent { LabTheme { Surface { ClaudeConnectionScreen(model, onOpenSuggestions = {}, onBack = {}) } } }
    }

    private val connected =
        Connection("https://relay.example", keys.lock("made-up"), Phase.CONNECTED, ALL_ON, ALL_ON, syncedRev = 0, copiedAt = "2031-04-06T10:15:00Z")

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()

    private fun flip(switch: String) = compose.onNode(hasText(switch) and isToggleable()).performScrollTo().performClick()

    private fun type(label: String, text: String) =
        compose.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextInput(text)

    private fun picture(name: String) {
        compose.waitForIdle()
        compose.onNode(isRoot()).saveScreenshot("claude-connection-$name")
    }

    @Test
    fun connectsWithAnAddressAndACode() {
        show()
        picture("new")
        flip("Weight")
        type("Address", "the-lab-relay.example.workers.dev/mcp")
        type("Setup code", "made-up-setup-code-0000000001")
        compose.onNode(hasText("Setup code") and hasSetTextAction()).performImeAction()
        waitFor("Up to date.")
        assertEquals("POST https://the-lab-relay.example.workers.dev/pair", sent.first())
        assertEquals(ALL_ON.copy(weight = false), saved.connection.value!!.sections)
        picture("connected")
    }

    @Test
    fun oneSetupLineFillsInBoth() {
        show()
        type("Address", "https://the-lab-relay.example.workers.dev#made-up-setup-code-0000000001")
        compose.onNode(hasText("https://the-lab-relay.example.workers.dev") and hasSetTextAction()).assertExists()
        picture("setup-line")
        tap("Connect")
        waitFor("Up to date.")
        assertEquals("POST https://the-lab-relay.example.workers.dev/pair", sent.first())
    }

    @Test
    fun aSetupLineAlsoWorksInTheOtherFieldAndWhenTheAddressIsKnown() {
        val model = ClaudeConnectionModel(sync)
        model.typeSetupCode(" https://relay.example#made-up-code \n")
        assertEquals("https://relay.example" to "made-up-code", model.address.trim() to model.setupCode)
        model.typeSetupCode("typed-code")
        assertEquals("typed-code", model.setupCode)
        model.typeAddress("https://other.example")
        assertEquals("a line without a code leaves what was typed", "typed-code", model.setupCode)

        show(connected.copy(phase = Phase.CUT_OFF))
        type("Setup code", "https://relay.example#made-up-setup-code-0000000002")
        tap("Connect")
        waitFor("Up to date.")
        assertEquals("POST https://relay.example/pair", sent.first())
    }

    @Test
    @Config(qualifiers = "+night")
    fun givesACodeToSignClaudeIn() {
        show(connected)
        waitFor("Up to date.")
        tap("Get a sign-in code")
        waitFor("ABCD-2345")
        compose.onNodeWithText("ABCD-2345").performScrollTo()
        picture("sign-in-code-dark")
        failure = IOException("offline")
        tap("Get a new code")
        waitFor("There's no code right now")
    }

    @Test
    fun setupProblemsAreExplained() {
        show()
        type("Address", "http://relay.example")
        type("Setup code", "made-up")
        tap("Connect")
        waitFor("doesn't look right")
        assertTrue("nothing goes out unencrypted", sent.isEmpty())
    }

    @Test
    fun aWrongSetupCodeIsExplained() {
        failure = RelayRefused(403, "wrong_setup_code")
        show(connected.copy(phase = Phase.CUT_OFF))
        waitFor("This phone was cut off")
        type("Setup code", "made-up")
        tap("Connect")
        waitFor("That setup code isn't right.")
        picture("cut-off")
        assertEquals("the old key can still delete the copy", connected.lockedKey, saved.connection.value!!.lockedKey)
        failure = null
        tap("Connect")
        waitFor("Up to date.")
    }

    @Test
    fun aDisconnectKeepsItsRetriesWhenAnOlderRequestIsRefused() {
        show(connected)
        failure = RelayRefused(401, "not_connected")
        val schedule = FakeSchedule().apply { regular = true }
        lateinit var racing: ClaudeSync
        racing = ClaudeSync(store, saved, keys, schedule, relayAt = { Relay { _, path, _, _ -> if (path == "sections") racing.disconnect(); throw failure!! } })
        runBlocking { racing.run() }
        assertEquals(Phase.DISCONNECTING, saved.connection.value!!.phase)
        assertTrue(schedule.regular)
    }

    @Test
    fun beingOfflineIsExplained() {
        failure = IOException("offline")
        show(connected)
        flip("Food")
        waitFor("couldn't be reached. Nothing is lost")
        waitFor("still in the copy")
        picture("offline")
        failure = null
        tap("Copy now")
        waitFor("Up to date.")
        waitFor("Switching one off deletes it")
    }

    @Test
    fun disconnectingAsksFirstAndSaysWhenItIsNotDone() {
        show(connected)
        tap("Disconnect and delete the copy")
        compose.onNode(isDialog()).saveScreenshot("claude-connection-disconnect-question")
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(Phase.CONNECTED, saved.connection.value!!.phase)

        failure = IOException("offline")
        tap("Disconnect and delete the copy")
        compose.onNodeWithText("Delete").performClick()
        waitFor("The copy is not deleted yet")
        picture("not-disconnected-yet")
        failure = null
        tap("Try again now")
        waitFor("Claude can answer from your real numbers")
        assertEquals("DELETE https://relay.example/copy", sent.last())
        assertNull(saved.connection.value)
    }

    @Test
    fun aDeletedRelayCanBeForgotten() {
        failure = IOException("no such address")
        show(connected.copy(phase = Phase.DISCONNECTING, problem = Problem.UNREACHABLE))
        tap("I deleted it in Cloudflare")
        compose.onNodeWithText("It's gone").performClick()
        waitFor("Claude can answer from your real numbers")
        assertNull(saved.connection.value)
    }

    @Test
    fun aLostKeyNeverLooksLikeADeletedCopy() {
        keys.lost = true
        show(connected)
        tap("Copy now")
        waitFor("This phone was cut off")
        tap("Disconnect and delete the copy")
        compose.onNodeWithText("Delete").performClick()
        waitFor("it can't delete the copy itself")
        assertTrue(sent.isEmpty())
        assertEquals(Phase.DISCONNECTING, saved.connection.value!!.phase)
    }

    @Test
    fun openingTheAppFetchesSuggestionsAndNothingElse() = runBlocking {
        sync.checkSuggestions().join()
        assertEquals("not connected", emptyList<String>(), sent)
        saved.update { connected }
        sync.checkSuggestions().join()
        assertEquals(listOf("GET https://relay.example/proposals"), sent)
        failure = IOException("offline")
        sync.checkSuggestions().join()
        assertNull("being offline for a moment is no problem to report", sync.connection.value!!.problem)
        saved.update { connected.copy(phase = Phase.DISCONNECTING) }
        failure = null
        sync.checkSuggestions().join()
        assertEquals(1, sent.size)
    }
}
