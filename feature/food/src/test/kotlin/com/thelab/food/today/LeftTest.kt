package com.thelab.food.today

import com.thelab.core.data.DayStatus
import com.thelab.core.data.FoodDay
import com.thelab.core.data.Nutrient
import com.thelab.core.data.Nutrients
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class LeftTest {
    private val targets = Nutrients(2_500_000, 160_000, 300_000, 80_000, null)

    private fun day(
        eaten: Nutrients, targets: Nutrients? = this.targets, status: DayStatus = DayStatus.LOGGED,
        entries: Int = 2, unknown: Map<Nutrient, Int> = emptyMap(),
    ) = DayFood(FoodDay(LocalDate.parse("2031-04-05"), status, entries, eaten, unknown), targets).left()

    private fun texts(lines: List<Left>) = lines.map { it.text }

    @Test
    fun showsWhatIsLeftAndWhatIsOver() {
        val lines = day(Nutrients(1_650_000, 117_700, 300_000, 85_040, null))
        assertEquals(listOf("850 kcal left", "42.3 g left", "0.0 g left", "5.0 g over"), texts(lines))
        assertEquals("1,650 of 2,500 kcal eaten", lines.first().eatenText)
        assertEquals(0.66f, lines.first().share, 0.001f)
        assertEquals(1f, lines.last().share)
    }

    /** Rounding the difference instead would sometimes be one off from the two numbers in the food log. */
    @Test
    fun leftIsAlwaysTheDifferenceOfTheNumbersInTheFoodLog() {
        val random = Random(1)
        repeat(1_000) {
            val eaten = random.nextLong(4_000_000)
            val target = random.nextLong(4_000_000)
            val all = Nutrients(eaten, eaten / 10, eaten / 9, eaten / 8, null)
            val line = day(all, Nutrients(target, target / 10, target / 9, target / 8, null))
            for (l in line) assertEquals(l.nutrient.shown(l.nutrient.of(all)!!), l.target!! - l.left!!)
        }
    }

    @Test
    fun beforeAnythingIsLoggedTheWholeTargetIsLeft() =
        assertEquals("2,500 kcal left", day(Nutrients.UNKNOWN, status = DayStatus.MISSING, entries = 0).first().text)

    @Test
    fun withoutATargetAnEmptyDayIsNeverZero() {
        val line = day(Nutrients.UNKNOWN, targets = null, status = DayStatus.MISSING, entries = 0).first()
        assertNull(line.number)
        assertEquals("400 kcal eaten", day(Nutrients(400_000, 0, 0, 0, 0), targets = null).first().text)
    }

    @Test
    fun saysSoWhenMoreMayHaveBeenEaten() {
        val eaten = Nutrients(2_600_000, 100_000, null, 20_000, null)
        assertEquals(
            listOf("at least 100 kcal over", "up to 60.0 g left", "not known", "60.0 g left"),
            texts(day(eaten, unknown = mapOf(Nutrient.ENERGY to 1, Nutrient.PROTEIN to 1, Nutrient.CARBS to 2))),
        )
        assertEquals("up to 60.0 g left", day(eaten, status = DayStatus.PARTIAL).last().text)
    }

    @Test
    fun aMacroWithoutItsOwnTargetShowsWhatWasEaten() =
        assertEquals("20.0 g eaten", day(Nutrients(1, 1, 1, 20_000, null), targets.copy(fatMg = null)).last().text)
}
