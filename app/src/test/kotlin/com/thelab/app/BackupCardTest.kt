package com.thelab.app

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import com.thelab.core.data.LabStore
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WeighIn
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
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
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * Uses the real backup buttons. Only Android's own file screens are replaced: they always choose [file].
 * Without [LabApp], whose background work could open the saved data just before a test damages it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO, application = Application::class)
class BackupCardTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private lateinit var file: File

    private val filePicker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, Uri.fromFile(file))
            }
        }
    }

    private fun show(name: String = "backup.gz") {
        file = folder.newFile(name)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides filePicker) {
                LabTheme { Surface { Column(Modifier.verticalScroll(rememberScrollState())) { BackupCard() } } }
            }
        }
        // The buttons move down once the saved data is read. A tap before that could land on another one.
        compose.waitUntil(10_000) {
            listOf("to back up yet.", "Not backed up yet.", "Last backup:", "can't be").any { compose.onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()
    }

    private fun restoreFromFile() {
        compose.onNodeWithText("Restore a backup").performScrollTo().performClick()
        waitForDialog("Choose a file")
        compose.onNodeWithText("Choose a file").performClick()
    }

    /** A dialog's own text doesn't scroll. */
    private fun waitForDialog(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun damage() =
        RuntimeEnvironment.getApplication().getDatabasePath("the-lab.db").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(8192) { 7 })

    private fun weighIn() = runBlocking {
        store.edit { add(WEIGH_IN, WeighIn(LocalDate.parse("2031-04-05"), OffsetDateTime.parse("2031-04-05T06:45:00+02:00"), 80_150)) }
    }

    private fun weighIns() = runBlocking { store.read { all(WEIGH_IN) } }

    @Test
    fun savesABackupAndBringsBackADeletedApp() {
        show()
        waitFor("Nothing to back up yet.")
        weighIn()
        val before = weighIns()
        waitFor("Not backed up yet.")
        waitFor("Not saved to a file yet.")
        compose.onNodeWithText("Save to a file").performScrollTo().performClick()
        waitFor("Backup saved and checked.")
        waitFor("Last saved to a file: Today")
        waitFor("Not backed up yet.") // The copies on the phone are counted apart.
        compose.onNode(isRoot()).saveScreenshot("backup-saved")

        // Leave the phone as empty as a new one.
        RuntimeEnvironment.getApplication().openOrCreateDatabase("the-lab.db", 0, null).use { it.execSQL("DELETE FROM records") }
        assertEquals(0, weighIns().size)

        restoreFromFile()
        waitForDialog("1 record")
        compose.onNode(isDialog()).saveScreenshot("backup-restore-question")
        assertEquals("nothing happens before yes", 0, weighIns().size)
        compose.onNodeWithText("Restore").performClick()
        waitFor("Restored. 1 record added")
        assertEquals(before.map { it.data }, weighIns().map { it.data })
    }

    @Test
    fun deletedEntriesComeBackOnlyWhenAsked() {
        show()
        val id = weighIn()
        compose.onNodeWithText("Save to a file").performScrollTo().performClick()
        waitFor("Backup saved and checked.")
        runBlocking { store.edit { delete(WEIGH_IN, id) } }
        restoreFromFile()
        waitForDialog("You deleted 1 record after this backup.")
        compose.onNode(isDialog()).saveScreenshot("backup-restore-deleted")
        compose.onNodeWithText("Restore").performClick()
        waitFor("There was nothing to restore")
        assertEquals(0, weighIns().size)

        restoreFromFile()
        waitForDialog("Bring back deleted entries")
        compose.onNodeWithText("Bring back deleted entries", substring = true).performClick()
        compose.onNodeWithText("Restore").performClick()
        waitFor("Restored. 1 record added")
        assertEquals(id, weighIns().single().id)
    }

    @Test
    fun damagedDataIsExplainedInsteadOfClosingTheApp() {
        damage()
        show()
        waitFor("Your saved data can't be read right now.")
        val lastWeek = byteArrayOf(1, 2, 3)
        file.writeBytes(lastWeek)
        compose.onNodeWithText("Save to a file").performScrollTo().performClick()
        waitFor("Nothing was written to the file you chose.")
        assertTrue("an older backup survives", file.readBytes().contentEquals(lastWeek))
    }

    @Test
    fun savesOnThePhoneAndGoesBackToIt() {
        show()
        val id = weighIn()
        waitFor("Not backed up yet.")
        compose.onNodeWithText("Save one now").performClick()
        waitFor("Backup saved and checked.")
        waitFor("Last backup: Today")
        waitFor("Nothing has changed since.")
        waitFor("Copies kept: 1")
        compose.onNode(isRoot()).saveScreenshot("backup-automatic")
        runBlocking { store.edit { delete(WEIGH_IN, id) } }
        waitFor("You've made changes since.")

        compose.onNodeWithText("Restore a backup").performClick()
        waitForDialog("Which backup?")
        compose.onNode(isDialog()).saveScreenshot("backup-choose")
        compose.onNode(hasText("Today, ", substring = true) and hasAnyAncestor(isDialog())).performClick()
        waitForDialog("Bring back deleted entries")
        compose.onNodeWithText("Bring back deleted entries", substring = true).performClick()
        compose.onNodeWithText("Restore").performClick()
        waitFor("Restored. 1 record added")
        assertEquals(id, weighIns().single().id)
    }

    @Test
    fun aBackupReplacesDamagedData() {
        weighIn()
        val before = weighIns()
        val app = RuntimeEnvironment.getApplication()
        assertTrue(runBlocking { AutoBackup.of(app).run() })
        damage()
        assertFalse(runBlocking { AutoBackup.of(app).run() })
        show()
        waitFor("it can't be backed up")
        compose.onNode(isRoot()).saveScreenshot("backup-damaged")
        compose.onNodeWithText("Restore a backup").performScrollTo().performClick()
        waitForDialog("Which backup?")
        compose.onNode(hasText("Today, ", substring = true) and hasAnyAncestor(isDialog())).performClick()
        waitForDialog("Replace the damaged data?")
        compose.onNode(isDialog()).saveScreenshot("backup-replace-question")
        compose.onNodeWithText("Replace").performClick()
        waitFor("Replaced. 1 record restored.")
        assertEquals(before, weighIns())
        assertTrue("backups work again", runBlocking { AutoBackup.of(app).run() })
    }

    @Test
    fun cancellingARestoreChangesNothing() {
        show()
        weighIn()
        compose.onNodeWithText("Save to a file").performScrollTo().performClick()
        waitFor("Backup saved and checked.")
        weighIn()
        restoreFromFile()
        waitForDialog("Restore this backup?")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Restore this backup?").assertDoesNotExist()
        assertEquals(2, weighIns().size)
    }

    @Test
    fun problemsAreExplained() {
        show()
        weighIn()
        file.writeText("a shopping list")
        restoreFromFile()
        waitFor("isn't a backup from The Lab")

        file = File(folder.root, "no-such-folder/backup.gz")
        compose.onNodeWithText("Save to a file").performScrollTo().performClick()
        waitFor("The backup didn't save.")
        waitFor("Not saved to a file yet.")
        assertTrue(weighIns().size == 1)
    }
}
