package com.thelab.food.restaurants

import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.RESTAURANT_MENU
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.FoodOrigin
import com.thelab.food.library.usualPortion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** `menus.json` is what `food-data/make_menu_file.py` makes of the made-up tables beside it. */
internal val MADE_UP_MENUS = MenusTest::class.java.getResource("/menus/menus.json")!!.readText()

@RunWith(RobolectricTestRunner::class)
class MenusTest {
    private val store = LabStore.of(RuntimeEnvironment.getApplication())
    private val library = FoodLibrary.of(RuntimeEnvironment.getApplication())

    private fun add(text: String = MADE_UP_MENUS) = runBlocking { store.edit { saveMenus(readMenuFile(text.byteInputStream())) } }
    private fun search(query: String) = runBlocking { library.search(query) }
    private fun menus() = runBlocking { store.read { all(RESTAURANT_MENU) } }.associate { it.id to it.data }

    @Test
    fun aMenuItemKeepsThePublishedNumbers() {
        assertEquals(listOf("Example Grill", "Made-Up Burger"), add())
        val bowl = runBlocking { library.find("menu-examplegrill-grilled-chicken-bowl") }!!
        assertEquals("Example Grill", bowl.brand)
        assertEquals("1 bowl (510 g)", bowl.usualPortion().describe())
        assertEquals(Nutrients(650_000, 45_000, 62_000, 24_000, 11_000), bowl.usualPortion().nutrients)
        // No weight is published, and no fiber.
        val drink = runBlocking { library.find("menu-examplegrill-lemonade-1-large") }!!
        assertEquals("1 large", drink.usualPortion().describe())
        assertNull(drink.usualPortion().nutrients.fiberMg)
        assertNull(runBlocking { library.find("menu-examplegrill-gone") })
    }

    @Test
    fun namingTheRestaurantPutsItsMenuFirst() {
        assertTrue(search("example grill chicken").isNotEmpty())
        add()
        assertEquals("Grilled chicken bowl", search("example grill chicken bowl").first().name)
        assertEquals(List(8) { "Example Grill" }, search("example grill").take(8).map { it.brand })
        // Without its name, the menu is found but doesn't push away the ordinary food.
        val chicken = search("chicken")
        assertTrue(chicken.first().origin != FoodOrigin.MENU)
        assertTrue(chicken.any { it.id == "menu-examplegrill-chicken" })
        assertEquals(50, chicken.size)
    }

    @Test
    fun aNewerFileReplacesAMenuAndAnOlderOneDoesNot() {
        add()
        val newer = MADE_UP_MENUS.replace("2031-04-01", "2031-06-01").replace("650000", "640000")
        add(newer)
        assertEquals(640_000L, runBlocking { library.find("menu-examplegrill-grilled-chicken-bowl") }!!.nutrients.energyCal)
        assertEquals(listOf("Made-Up Burger"), add())
        assertEquals(640_000L, menus().getValue("menu-examplegrill").items.first().nutrients.energyCal)
    }

    @Test
    fun aFileThatCannotBeUsedChangesNothing() {
        add()
        val before = menus()
        fun refused(text: String) = assertThrows(BadMenuFile::class.java) { add(text) }.reason
        val newer = MADE_UP_MENUS.replace("2031-04-01", "2031-06-01")
        assertEquals(BadMenuFile.Reason.NOT_MENUS, refused("a holiday photo"))
        assertEquals(BadMenuFile.Reason.NOT_MENUS, refused("[]"))
        assertEquals(BadMenuFile.Reason.NOT_MENUS, refused("""{"format":"the-lab-backup"}"""))
        assertEquals(BadMenuFile.Reason.NEWER_APP, refused(newer.replace("menus-1", "menus-2")))
        assertEquals(BadMenuFile.Reason.DAMAGED, refused(newer.replace("\"carbs_mg\"", "\"carbs\"")))
        assertEquals(BadMenuFile.Reason.DAMAGED, refused(newer.replace("lemonade-1-large", "lemonade-1-medium")))
        // The second restaurant is the wrong one, so the first must not be saved either.
        assertEquals(BadMenuFile.Reason.DAMAGED, refused(newer.replace("540000", "-540000")))
        assertEquals(before, menus())
    }
}
