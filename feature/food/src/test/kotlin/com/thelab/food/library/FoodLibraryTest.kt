package com.thelab.food.library

import com.thelab.core.data.Nutrients
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Uses the real food database that ships in the app. */
@RunWith(RobolectricTestRunner::class)
class FoodLibraryTest {
    private val library = FoodLibrary.of(RuntimeEnvironment.getApplication())

    private fun search(query: String) = runBlocking { library.search(query) }

    /** What people type, and the food they mean by it. It has to be among the first three. */
    @Test
    fun everydayFoodsComeFirst() {
        val expected = mapOf(
            "egg" to "Egg, whole, raw",
            "eggs" to "Egg, whole, raw",
            "scrambled eggs" to "Egg, whole, scrambled",
            "egg white" to "Egg white, raw",
            "chicken breast" to "Chicken breast, skinless, roasted",
            "grilled chicken" to "Chicken breast, skinless, grilled",
            "chicken thigh" to "Chicken thigh, skinless, roasted",
            "ground beef 80/20" to "Ground beef, 80% lean / 20% fat, raw",
            "ground beef 93" to "Ground beef, 93% lean / 7% fat, raw",
            "ground turkey" to "Ground turkey, cooked",
            "ribeye" to "Beef steak, ribeye, cooked",
            "salmon" to "Salmon, Atlantic, farmed, baked",
            "tuna" to "Tuna, canned",
            "shrimp" to "Shrimp, raw",
            "bacon" to "Bacon, pork, cooked",
            "rice" to "Rice, white, cooked",
            "white rice" to "Rice, white, cooked",
            "brown rice cooked" to "Rice, brown, cooked",
            "oats" to "Oats, rolled, old fashioned, dry",
            "oatmeal" to "Oatmeal, made with water",
            "pasta" to "Pasta, cooked",
            "potato" to "Potato, baked, with skin",
            "sweet potato" to "Sweet potato, baked",
            "bread" to "Bread, white",
            "bagel" to "Bagel",
            "tortilla" to "Tortilla, flour",
            "milk" to "Milk, whole",
            "2% milk" to "Milk, 2% reduced fat",
            "skim milk" to "Milk, fat free (skim)",
            "greek yogurt" to "Yogurt, Greek, plain, nonfat",
            "cottage cheese" to "Cottage cheese, 2% low fat",
            "cheddar" to "Cheese, cheddar",
            "whey protein" to "Whey protein powder",
            "peanut butter" to "Peanut butter",
            "olive oil" to "Olive oil",
            "butter" to "Butter, salted",
            "almonds" to "Almonds",
            "banana" to "Banana, raw",
            "apple" to "Apple, raw",
            "blueberry" to "Blueberries, raw",
            "avocado" to "Avocado, raw",
            "broccoli" to "Broccoli, raw",
            "bell pepper" to "Bell pepper, red, raw",
            "black beans" to "Black beans, canned",
            "garbanzo" to "Chickpeas, canned",
            "fries" to "French fries",
            "mac and cheese" to "Macaroni and cheese",
            "pizza" to "Pizza, cheese",
            "coffee" to "Coffee, brewed",
            "beer" to "Beer",
        )
        val missed = expected.mapNotNull { (query, name) ->
            val first = search(query).take(3).map { it.name }
            if (name in first) null else "$query: $first"
        }
        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun findsFoodsWhileTheWordIsStillBeingTyped() {
        assertTrue(search("chick").any { it.name.startsWith("Chicken breast") })
        assertTrue(search("chic bre").any { it.name.startsWith("Chicken breast") })
        assertEquals(emptyList<Food>(), search("c"))
        assertEquals(emptyList<Food>(), search("  "))
        assertEquals(emptyList<Food>(), search("xqzxqz"))
        assertEquals(emptyList<Food>(), search("\"* OR ("))
    }

    @Test
    fun commonFoodsStayWhileALongWordIsBeingTyped() {
        for (word in listOf("chocolate", "vegetable", "strawberry", "scrambled", "tomatoes")) {
            for (length in 3..word.length) {
                val typed = word.take(length)
                assertTrue(typed, search(typed).any { it.origin != FoodOrigin.LABEL })
            }
        }
    }

    @Test
    fun startsFromASensibleServing() {
        val expected = mapOf("banana" to "1 banana", "olive oil" to "1 tbsp", "eggs" to "1 egg", "turkey breast roasted" to "3 oz")
        for ((query, serving) in expected) assertEquals(serving, search(query).first().servings.first().label)
        // Whatever comes up first for an ordinary search shouldn't open on a day's worth of food.
        for (query in listOf("bread", "cheese", "oil", "nuts", "steak", "potato", "soup", "popcorn", "ice cream")) {
            for (food in search(query).take(10)) assertTrue("$food", food.usualPortion().nutrients.energyCal!! < 900_000)
        }
    }

    @Test
    fun usesTheSpaceForCommonFoodsWhenNoPackageMatches() = assertEquals(50, search("lamb raw").size)

    @Test
    fun recoversFromADamagedCopy() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        library.find("usda-171477")
        val copy = app.noBackupFilesDir.resolve("usda").listFiles()!!.single()
        copy.writeBytes(ByteArray(100_000) { 7 })
        val fresh = FoodLibrary(app)
        assertEquals("Chicken breast, skinless, roasted", fresh.find("usda-171477")?.name)
    }

    @Test
    fun findsBrands() {
        for (brand in listOf("Chobani", "Oreo", "Fairlife", "Premier Protein", "Jack Link's", "M&M's", "A&W", "H-E-B")) {
            val first = search(brand).first()
            assertTrue("$brand: $first", first.origin == FoodOrigin.LABEL && first.brand.orEmpty().startsWith(brand))
        }
        assertEquals(search("jalapeño"), search("jalapeno"))
        assertTrue(search("jalapeño").isNotEmpty())
    }

    @Test
    fun offersTheClosestWhenAWordMatchesNothing() = runBlocking {
        val matches = library.lookUp("banana xqzxqz")
        assertFalse(matches.exact)
        assertEquals("Banana, raw", matches.foods.first().name)
        assertTrue(library.lookUp("banana").exact)
    }

    @Test
    fun everyFoodShownHasASourceAndMacrosThatFit() {
        for (food in listOf("chicken", "yogurt", "bar", "soup", "juice", "cereal").flatMap(::search)) {
            val macros = with(food.nutrients) { listOf(proteinMg, carbsMg, fatMg) }
            assertTrue("$food", food.nutrients.energyCal != null && macros.all { it != null })
            assertTrue("$food", macros.sumOf { it!! } <= 145_000)
            assertTrue("$food", food.servings.all { it.label.isNotBlank() && it.size.signum() > 0 })
            assertEquals(food, runBlocking { library.find(food.id) })
        }
    }

    @Test
    fun knownFoodHasTheUsdaNumbers() {
        // https://fdc.nal.usda.gov/food-details/171477/nutrients
        val chicken = runBlocking { library.find("usda-171477") }!!
        assertEquals("Chicken breast, skinless, roasted", chicken.name)
        assertEquals(Nutrients(165_000, 31_020, 0, 3_570, 0), chicken.nutrients)
        assertEquals(Nutrients(247_500, 46_530, 0, 5_355, 0), chicken.nutrients(BigDecimal(150)))
        assertEquals(FoodOrigin.REFERENCE, chicken.origin)
    }

    @Test
    fun findsBarcodesHoweverTheyAreWritten() = runBlocking {
        val food = library.search("chobani").first { it.barcode != null }
        val barcode = food.barcode!!
        assertEquals(food, library.findBarcode(barcode))
        assertEquals(food, library.findBarcode(barcode.padStart(12, '0')))
        assertEquals(food, library.findBarcode(barcode.padStart(14, '0')))
        assertEquals(food, library.search(barcode.padStart(12, '0')).single())
        assertNull(library.findBarcode("0000000000000"))
        assertEquals("10099205", library.findBarcode("10099205")?.barcode)
        assertNull(library.findBarcode(""))
        assertNull(library.findBarcode("99999999999999999999"))
        assertNull(library.find("custom-1"))
        assertNull(library.find("usda-0"))
    }

    @Test
    fun expandsShortBarcodes() {
        assertEquals("012345000058", expandUpcE("01234558"))
        assertEquals("042100005264", expandUpcE("04252614"))
        assertNull(expandUpcE("04252615"))
        assertNull(expandUpcE("0000042526149"))
    }

    @Test
    fun ranksOtherFoodsTheSameWay() {
        fun mine(name: String, brand: String? = null) = Food(
            "custom-$name", name, brand, FoodOrigin.CUSTOM, Measure.SERVINGS, BigDecimal.ONE, Nutrients.UNKNOWN, emptyList(),
        )
        val foods = listOf(mine("Chicken soup with rice"), mine("Rice"), mine("Bar", "Rice Co"), mine("Oat bar"))
        assertEquals(listOf("Rice", "Bar", "Chicken soup with rice"), foods.matching("rice").map { it.name })
        assertEquals(emptyList<Food>(), foods.matching(""))
    }
}
