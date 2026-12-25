package com.thelab.app.macrofactor

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation3.runtime.NavKey
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.LabStore
import com.thelab.core.data.WEIGH_IN
import com.thelab.core.data.WORKOUT
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Uses the real buttons. Only Android's own file screen is replaced: it always chooses [files]. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO, application = Application::class)
class ImportScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var files = emptyList<File>()

    private val filePicker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, files.map(Uri::fromFile))
            }
        }
    }

    private fun show() {
        val nowhere = object : Navigator {
            override fun open(screen: NavKey) = Unit
            override fun openFresh(screen: NavKey) = Unit
            override fun close(screen: NavKey) = Unit
            override fun back() = Unit
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides filePicker) { LabTheme { Surface { ImportScreen(nowhere) } } }
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(20_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) = compose.onNode(hasText(text, substring = true) and hasClickAction()).performClick()

    private fun counts() = runBlocking { store.read { listOf(all(FOOD_ENTRY), all(WEIGH_IN), all(WORKOUT)).map { it.size } } }

    private fun madeUp(): List<File> {
        val odd = listOf(DAY.plusDays(4).serial(), "1:00:00", "Upper B", "Zercher Something Entirely Else", "Standard Set", 60, 10)
        return listOf(
            writeSheets(folder.newFile("food.xlsx"), "Food Log" to foodRows() + listOf(listOf("someday", "08:00", "Toast", "1 slice", 1, 30, 80))),
            writeSheets(folder.newFile("weight.xlsx"), "Scale Weight" to weightRows(), "Expenditure" to listOf(listOf("Date", "Expenditure"), listOf(DAY.serial(), 2900))),
            writeSheets(folder.newFile("workouts.xlsx"), "Workout Log" to workoutRows() + listOf(odd)),
        )
    }

    @Test
    fun theOwnerDecidesWhichWeightsAreCutInHalf() {
        show()
        waitFor("Get your files")
        val lifts = listOf("Dumbbell Shrug", "Dumbbell Lateral Raise").map { listOf(DAY.serial(), "1:00:00", "Upper", it, "Standard Set", 60, 10) }
        files = listOf(writeSheets(folder.newFile("workouts.xlsx"), "Workout Log" to listOf(WORKOUT_HEADER) + lifts))
        tap("Choose export files")
        waitFor("Two dumbbells or handles")
        val switch = compose.onNode(hasText("Dumbbell Shrug") and isToggleable())
        switch.performScrollTo().assertIsOn().performClick()
        compose.waitUntil(20_000) { runCatching { switch.assertIsOff() }.isSuccess }
        compose.onNode(isRoot()).saveScreenshot("import-both-hands")
        compose.waitUntil(20_000) { runCatching { compose.onNodeWithText("Import 1 record").assertIsEnabled() }.isSuccess }
        tap("Import 1 record")
        waitFor("Imported 1 record.")
        val weights = runBlocking { store.read { all(WORKOUT) } }.single().data.exercises.map { it.sets.single().weightG }
        assertEquals("60 lb as in the file, and 30 lb", listOf(27_216L, 13_608L), weights)
    }

    @Test
    fun showsWhatWasFoundAndSavesItOnlyAfterYes() {
        show()
        waitFor("Get your files")
        compose.onNode(isRoot()).saveScreenshot("import-start")
        files = madeUp()
        tap("Choose export files")
        waitFor("Nothing is saved yet")
        compose.onNode(isRoot()).saveScreenshot("import-preview")
        assertEquals("only looking saves nothing", listOf(0, 0, 0), counts())
        compose.onNodeWithText("Choose 1 exercise first", substring = true).assertIsDisplayed()
        compose.onNode(hasText("Import ", substring = true) and hasClickAction() and !isToggleable()).assertIsNotEnabled()
        compose.onNodeWithText("food, row 6", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNode(isRoot()).saveScreenshot("import-left-out")

        compose.onNodeWithText("Zercher Something Entirely Else").performScrollTo()
        compose.onNode(isRoot()).saveScreenshot("import-exercises")
        tap("Zercher Something Entirely Else")
        waitFor("Exercise, muscle or equipment")
        compose.onNodeWithContentDescription("Search exercises").performTextInput("zercher squat")
        waitFor("Zercher squat")
        tap("Zercher squat")
        waitFor("Import 10 records")
        tap("Import 10 records")
        waitFor("Imported 10 records.")
        assertEquals(listOf(4, 3, 3), counts())
        val note = runBlocking { store.read { all(WORKOUT) } }.last().data.exercises.single().note
        assertEquals("the name it had is kept", "In MacroFactor: Zercher Something Entirely Else", note)

        waitFor("4 food entries, 3 weigh-ins, 3 workouts.")
        compose.onNode(isRoot()).saveScreenshot("import-done")
        compose.onNodeWithText("Remove what was imported").performScrollTo().performClick()
        compose.onNode(isDialog()).saveScreenshot("import-remove-question")
        tap("Cancel")
        assertEquals(listOf(4, 3, 3), counts())
        compose.onNodeWithText("Remove what was imported").performScrollTo().performClick()
        compose.onNode(hasText("Remove") and hasClickAction()).performClick()
        waitFor("was removed")
        assertEquals(listOf(0, 0, 0), counts())
        files = files.take(2)
        tap("Choose export files")
        waitFor("Import 7 records")
    }

    @Test
    fun eachPartCanBeLeftOut() {
        show()
        files = madeUp()
        tap("Choose export files")
        waitFor("Nothing is saved yet")
        compose.onAllNodes(isToggleable())[2].performScrollTo().performClick()
        waitFor("Import 7 records")
        compose.onNodeWithText("Import 7 records").assertIsEnabled().performClick()
        waitFor("Imported 7 records.")
        assertEquals(listOf(4, 3, 0), counts())
    }

    @Test
    fun otherFilesAreExplained() {
        show()
        files = listOf(folder.newFile("photo.png").apply { writeBytes(ByteArray(50)) })
        tap("Choose export files")
        waitFor("photo.png isn't a spreadsheet that can be read.")
        files = listOf(folder.newFile("list.csv").apply { writeText("milk,eggs\n1,2\n") })
        tap("Choose export files")
        waitFor("There's no food, weight or workout history in that file.")
        files = listOf(folder.newFile("weight.csv").apply { writeText("Date,Weight\n2025-03-10,180\n") })
        tap("Choose export files")
        waitFor("Choose pounds or kilograms first.")
        compose.onNode(hasText("lb") and hasClickAction()).performClick()
        waitFor("Import 1 record")
        assertEquals(listOf(0, 0, 0), counts())
    }
}
