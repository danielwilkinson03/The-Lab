package com.thelab.workouts.gym

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.Navigator
import com.thelab.core.data.Equipment
import com.thelab.core.data.GYM
import com.thelab.core.data.Gym
import com.thelab.core.data.LabStore
import com.thelab.core.data.PREFERENCES
import com.thelab.core.data.Preferences
import com.thelab.core.data.WeekStart
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.toGrams
import com.thelab.core.ui.LabTheme
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import com.thelab.workouts.Plates
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.WorkoutsHome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Taps through the real screens, opened the way the app does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class GymScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private var screens by mutableStateOf(listOf<NavKey>(WorkoutsHome))

    private fun show(vararg opened: NavKey) {
        screens = listOf(WorkoutsHome) + opened
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                screens = screens + screen
            }

            override fun back() {
                screens = screens.dropLast(1)
            }
        }
        val entries = entryProvider<NavKey> { with(WorkoutsFeature) { screens(navigator) } }
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            LabTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    holder.SaveableStateProvider(screens.toString()) { entries(screens.last()).Content() }
                }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }

    private fun keys(vararg keys: String) = keys.forEach { compose.onNodeWithContentDescription(it).performClick() }

    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun gyms() = runBlocking { store.read { all(GYM) } }

    private fun lb(weight: Int) = WeightUnit.LB.toGrams(weight.toBigDecimal())

    private fun addGym(change: (Gym) -> Gym = { it }) = runBlocking {
        store.edit {
            set(PREFERENCES, Preferences(WeightUnit.LB, WeekStart.SUNDAY))
            add(GYM, change(usualEquipment("Example gym", WeightUnit.LB)))
        }
    }

    private fun lookAround(suffix: String) {
        val stack = Gym.Machine("std-lat-pulldown", (10..200 step 10).map(::lb), null)
        val id = addGym { it.copy(machines = listOf(stack, Gym.Machine("std-leg-press", null, lb(75)))) }
        show()
        tap("Plates and gyms")
        waitFor("Example gym")
        picture("gyms-$suffix")
        tap("Work out plates")
        waitFor("Type a weight")
        keys("2", "4", "0")
        waitFor("2 × 45 + 5 + 2.5 per side")
        picture("plates-$suffix")
        screens = listOf(WorkoutsHome, GymInfo(id))
        waitFor("Lat pulldown")
        picture("gym-$suffix")
        screens = listOf(WorkoutsHome, EditPlates(id))
        waitFor("Sizes your gym has")
        picture("gym-plates-$suffix")
        screens = listOf(WorkoutsHome, EditMachine(id, "std-lat-pulldown"))
        waitFor("10 to 200 lb, 20 weights")
        picture("gym-stack-$suffix")
        screens = listOf(WorkoutsHome, EditMachine(id, "std-leg-press"))
        waitFor("Saved: takes plates")
        picture("gym-plate-machine-$suffix")
        screens = listOf(WorkoutsHome, EditBar(id, 0))
        waitFor("Change bar")
        picture("gym-bar-$suffix")
    }

    @Test
    fun light() = lookAround("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = lookAround("dark")

    @Test
    fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        lookAround("large-text")
    }

    @Test
    fun aGymIsAddedWithTheUsualEquipmentAndCanComeBackAfterDeleting() {
        show()
        tap("Plates and gyms")
        tap("Add your gym")
        waitFor("New gym")
        compose.onNode(hasSetTextAction()).performTextInput("Garage")
        tap("kg")
        picture("gym-new")
        compose.onAllNodesWithText("Save").onFirst().performClick()
        waitFor("Check that this matches")
        assertEquals(usualEquipment("Garage", WeightUnit.KG), gyms().single().data)
        val before = gyms().single()
        screens = listOf(WorkoutsHome, GymInfo(before.id))
        tap("Delete this gym")
        waitFor("Gym deleted")
        assertEquals(emptyList<Any>(), gyms())
        tap("Undo")
        waitFor("Check that this matches")
        assertEquals(before.data, gyms().single().data)
        assertEquals(before.id, gyms().single().id)
    }

    @Test
    fun barsCanBeAddedChangedAndRemoved() {
        val id = addGym()
        val usual = gyms().single().data.bars
        show(GymInfo(id))
        tap("Add a bar")
        waitFor("New bar")
        compose.onNode(hasSetTextAction()).performTextInput("Squat bar")
        keys("6", "5", "Save")
        waitFor("65 lb")
        assertEquals(usual + Gym.Bar("Squat bar", Equipment.BARBELL, lb(65)), gyms().single().data.bars)
        tap("Squat bar")
        waitFor("Change bar")
        keys("7", "0", "Save")
        waitFor("70 lb")
        tap("Olympic bar")
        tap("Remove this bar")
        compose.waitUntil(10_000) { gyms().single().data.bars.size == usual.size }
        assertEquals(usual.drop(1) + Gym.Bar("Squat bar", Equipment.BARBELL, lb(70)), gyms().single().data.bars)
    }

    @Test
    fun platesCanBeTakenOffPutBackAndLimited() {
        val id = addGym { it.copy(plates = listOf(Gym.Plate(lb(45), 3), Gym.Plate(lb(10), null))) }
        fun plates() = gyms().single().data.plates.associate { it.weightG to it.pairs }
        fun until(expected: Map<Long, Int?>) = compose.waitUntil(10_000) { plates() == expected }
        show(EditPlates(id))
        tap("45")
        until(mapOf(lb(10) to null))
        tap("45")
        until(mapOf(lb(45) to 3, lb(10) to null))
        keys("1", "5", "Add")
        until(mapOf(lb(45) to 3, lb(10) to null, lb(15) to null))
        waitFor("15 lb")
        compose.onAllNodesWithText("2 pairs").onFirst().performScrollTo().performClick()
        until(mapOf(lb(45) to 2, lb(10) to null, lb(15) to null))
    }

    @Test
    fun aStackIsTypedOnceAndCopiedToAnotherMachine() {
        val id = addGym()
        fun machines() = gyms().single().data.machines
        show(EditMachine(id, "std-lat-pulldown"))
        waitFor("No weights yet")
        keys("1", "0", "Next", "5", "5")
        compose.onNode(hasText("Steps of")).performClick()
        keys("1", "0", "Add")
        waitFor("10 to 55 lb, 6 weights")
        keys("1", "5", "Next", "Add")
        waitFor("10 to 55 lb, 7 weights")
        tap("40")
        compose.waitUntil(10_000) { machines().single().weightsG == listOf(10, 15, 20, 30, 50, 55).map(::lb) }
        screens = listOf(WorkoutsHome, EditMachine(id, "std-seated-cable-row"))
        tap("Lat pulldown")
        compose.waitUntil(10_000) { machines().size == 2 }
        assertEquals(machines()[0].weightsG, machines()[1].weightsG)
        tap("Remove from this gym")
        compose.waitUntil(10_000) { machines().size == 1 }
        tap("Undo")
        compose.waitUntil(10_000) { machines().size == 2 }
    }

    @Test
    fun aStackReplacedByMistakeComesBack() {
        val stack = Gym.Machine("std-lat-pulldown", listOf(lb(10), lb(25)), null)
        val id = addGym { it.copy(machines = listOf(stack)) }
        show(EditMachine(id, "std-lat-pulldown"))
        tap("Takes plates")
        waitFor("Where the plates go")
        keys("2", "5", "Save")
        compose.waitUntil(10_000) { gyms().single().data.machines.single().emptyG == lb(25) }
        tap("Undo: bring back what it was")
        compose.waitUntil(10_000) { gyms().single().data.machines == listOf(stack) }
        waitFor("10 to 25 lb, 2 weights")
    }

    @Test
    fun aPlateMachineRemembersItsWeightAndSide() {
        val id = addGym()
        show(EditMachine(id, "std-t-bar-row"))
        waitFor("Where the plates go")
        keys("2", "5", "Save")
        compose.waitUntil(10_000) { gyms().single().data.machines == listOf(Gym.Machine("std-t-bar-row", null, lb(25), true)) }
        tap("On both sides")
        compose.waitUntil(10_000) { gyms().single().data.machines == listOf(Gym.Machine("std-t-bar-row", null, lb(25), false)) }
    }

    @Test
    fun aWeightTheGymCannotLoadSaysWhatIsClosest() {
        val id = addGym { it.copy(plates = listOf(Gym.Plate(lb(45), null), Gym.Plate(lb(10), 1))) }
        show(Plates(id, "std-barbell-bench-press", lb(160)))
        waitFor("Closest here: 155 lb")
        waitFor("45 + 10 per side")
        picture("plates-closest")
        compose.onNode(hasContentDescription("Add 5")).performClick()
        waitFor("Closest here: 155 lb")
    }

    @Test
    fun withoutAGymItOffersToAddOne() {
        show(Plates())
        tap("Add your gym")
        waitFor("New gym")
    }
}
