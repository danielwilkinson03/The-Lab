package com.thelab.food.log

import com.thelab.core.data.FoodEntry
import com.thelab.core.data.Nutrients
import com.thelab.core.data.Record
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/* Made-up food for tests. */

val ZONE: ZoneId = ZoneId.of("America/Chicago")
val TODAY: LocalDate = LocalDate.parse("2031-04-05")

fun time(text: String, day: LocalDate = TODAY): ZonedDateTime = day.atTime(LocalTime.parse(text)).atZone(ZONE)

private fun food(name: String, amount: Double, unit: String, weightMg: Long?, n: Nutrients, brand: String? = null) =
    { daysAgo: Long, at: String ->
        val day = TODAY.minusDays(daysAgo)
        FoodEntry(day, time(at, day).toOffsetDateTime(), name, brand, "usda_lab", amount, unit, weightMg, n)
    }

val oats = food("Rolled oats", 60.0, "g", 60_000, Nutrients(227_400, 7_900, 40_600, 3_900, 6_100), "Example Mills")
val milk = food("Milk, 2%", 1.5, "1 cup", 366_000, Nutrients(183_000, 12_100, 17_600, 7_300, 0))
val eggs = food("Eggs", 3.0, "1 large", 150_000, Nutrients(215_000, 18_900, 1_100, 14_300, 0))
val toast = food("Wheat toast", 2.0, "1 slice", 60_000, Nutrients(160_000, 7_000, 28_000, 2_000, 4_000))
val rice = food("White rice, cooked", 250.0, "g", 250_000, Nutrients(325_000, 6_800, 70_500, 700, 1_000))
val chicken = food("Chicken breast, grilled", 180.0, "g", 180_000, Nutrients(297_000, 55_800, 0, 6_500, 0))
val bar = food("Protein bar", 1.0, "1 bar", null, Nutrients(210_000, 20_000, 23_000, 7_000, null), "Made-Up Foods")

fun List<FoodEntry>.records() = mapIndexed { i, it -> Record("made-up-%04d".format(i), i + 1L, it) }
