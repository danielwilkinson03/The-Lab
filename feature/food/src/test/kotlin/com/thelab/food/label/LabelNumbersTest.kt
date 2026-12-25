package com.thelab.food.label

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

/** Each label is made up and written as rows. A gap of three spaces or more starts a new piece of text. */
class LabelNumbersTest {
    private val plain = """
        Nutrition Facts
        8 servings per container
        Serving size      2/3 cup (55g)
        Amount per serving
        Calories          230
                          % Daily Value*
        Total Fat 8g      10%
          Saturated Fat 1g      5%
          Trans Fat 0g
        Cholesterol 0mg      0%
        Sodium 160mg      7%
        Total Carbohydrate 37g      13%
          Dietary Fiber 4g      14%
          Total Sugars 12g
            Includes 10g Added Sugars      20%
        Protein 3g
        Vitamin D 2mcg      10%
        The % Daily Value tells you how much a nutrient in
        a serving of food contributes to a daily diet. 2,000
        calories a day is used for general nutrition advice.
    """

    /** [bend] moves text down the further right it stands, as on a round or tilted package. */
    private fun lines(label: String, bend: Float = 0f) = label.trimIndent().lines().flatMapIndexed { row, text ->
        PIECE.findAll(text).map { piece ->
            val from = piece.range.first * 10f
            val to = (piece.range.last + 1) * 10f
            val y = row * 30f
            TextLine(piece.value, 1f, Point(from, y + from * bend), Point(to, y + to * bend), 22f, List(piece.value.length) { (it + 1f) / piece.value.length })
        }
    }

    private fun assertReads(label: String, calories: String?, fat: String?, carbs: String?, fiber: String?, protein: String?, bend: Float = 0f): LabelNumbers {
        val read = readLabel(lines(label, bend))
        assertEquals(listOf(calories, fat, carbs, fiber, protein), with(read) { listOf(this.calories, this.fat, this.carbs, this.fiber, this.protein) }.map { it?.toPlainString() })
        return read
    }

    @Test
    fun anOrdinaryLabel() {
        val read = assertReads(plain, "230", "8", "37", "4", "3")
        assertEquals(ServingSize("2/3 cup", BigDecimal(55), inMilliliters = false), read.serving)
    }

    @Test
    fun aTiltedLabel() {
        assertReads(plain, "230", "8", "37", "4", "3", bend = 0.05f)
    }

    @Test
    fun twoColumnsGiveTheOneForAServing() {
        val read = assertReads(
            """
            Serving size   12 fl oz (355mL)
                               Per serving   Per container
            Calories           120           240
            Total Fat          1.5g   2%     3g   4%
            Total Carb.        21g   8%      42g   15%
            Dietary Fiber      <1g   3%      2g   7%
            Protein            6g            12g
            """,
            "120", "1.5", "21", "0.5", "6",
        )
        assertEquals(ServingSize("12 fl oz", BigDecimal(355), inMilliliters = true), read.serving)
    }

    @Test
    fun aSmallLabelThatRunsOnLikeASentence() {
        assertReads(
            """
            Nutrition Facts Servings: 17, Serv. size: 1 Tbsp. (15mL),
            Amount per serving: Calories 15, Total Fat 0g (0% DV), Total
            Carb. 3g (1% DV), Fiber 0g (0% DV), Total Sugars 3g (Incl. 0g
            Added Sugars, 0% DV), Protein 0g, Vit. D (0% DV), Iron (0% DV).
            """,
            "15", "0", "3", "0", "0",
        )
    }

    @Test
    fun anOlderLabelKeepsItsDailyAmountsApart() {
        assertReads(
            """
            Serving Size 1 bar (40g)
            Calories 160   Calories from Fat 50
            Total Fat 6g   9%
            Total Carbohydrate 24g   8%
            Sugars 9g
            Protein 4g
            Calories:   2,000   2,500
            Total Fat   Less than   65g   80g
            Total Carbohydrate   300g   375g
            Dietary Fiber   25g   30g
            """,
            "160", "6", "24", null, "4",
        )
    }

    @Test
    fun aGramSignTakenForANineIsNoticed() {
        val read = assertReads(
            """
            Serving size   3 cookies (369)
            Calories   180
            Total Fat 79   9%
            Total Carbohydrate 259   9%
            Dietary Fiber Og   0%
            Protein 29
            """,
            "180", "7", "25", "0", "2",
        )
        assertEquals(BigDecimal(36), read.serving?.size)
    }

    @Test
    fun aNumberThatDoesNotFitItsPercentageIsLeftOut() {
        assertNull(readLabel(lines("Total Fat 3g   17%")).fat)
        // The same row, read right.
        assertEquals(BigDecimal(13), readLabel(lines("Total Fat 13g   17%")).fat)
    }

    @Test
    fun caloriesWithAHiddenDigitAreLeftOut() {
        assertNull(readLabel(lines("Calories 23\nTotal Fat 8g   10%\nProtein 30g")).calories)
    }

    @Test
    fun aServingThatDoesNotFitItsOuncesIsLeftOut() {
        assertNull(readLabel(lines("Serving size   12 fl oz (55mL)")).serving)
    }

    @Test
    fun aListOfIngredientsHasNoNumbers() {
        assertEquals(LabelNumbers(), readLabel(lines("INGREDIENTS: Soy protein, sugar, 2% salt, corn fiber\nContains: milk protein\nNet Wt 14 oz (397g)")))
    }

    private companion object {
        val PIECE = Regex("""\S+(?: {1,2}\S+)*""")
    }
}
