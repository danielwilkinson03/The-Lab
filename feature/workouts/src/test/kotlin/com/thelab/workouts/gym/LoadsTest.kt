package com.thelab.workouts.gym

import com.thelab.core.data.Equipment
import com.thelab.core.data.Exercise
import com.thelab.core.data.Gym
import com.thelab.core.data.Muscle
import com.thelab.core.data.Tracking
import com.thelab.core.data.WeightUnit
import com.thelab.core.data.WeightUnit.KG
import com.thelab.core.data.WeightUnit.LB
import com.thelab.core.data.shownLoad
import com.thelab.core.data.toGrams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class LoadsTest {
    private fun WeightUnit.g(weight: String) = toGrams(weight.toBigDecimal())

    private fun exercise(equipment: Equipment, tracking: Tracking = Tracking.WEIGHT_REPS) =
        Exercise("Example", Muscle.CHEST, emptyList(), equipment, tracking)

    /** A made-up gym. Plates are "45" for as many as needed or "45x2" for two pairs. */
    private fun gym(unit: WeightUnit, plates: String, bar: String = if (unit == LB) "45" else "20", machines: List<Gym.Machine> = emptyList()) = Gym(
        name = "Example",
        weightUnit = unit,
        bars = listOf(Gym.Bar("Olympic bar", Equipment.BARBELL, unit.g(bar)), Gym.Bar("Curl bar", Equipment.EZ_BAR, unit.g("10"))),
        plates = plates.split(' ').filter { it.isNotEmpty() }.map { plate ->
            Gym.Plate(unit.g(plate.substringBefore('x')), plate.substringAfter('x', "").toIntOrNull())
        },
        dumbbellsG = listOf("5", "10", "12.5", "20").map { unit.g(it) },
        machines = machines,
    )

    private fun Gym.loads(equipment: Equipment, id: String = "example-1", tracking: Tracking = Tracking.WEIGHT_REPS) =
        loadsFor(this, id, exercise(equipment, tracking), weightUnit)

    private fun Gym.text(weight: String) = loads(Equipment.BARBELL).plates(weightUnit.g(weight))!!.let { "${weightUnit.shownLoad(it.weightG)}: ${it.text}" }

    @Test
    fun commonWeights() {
        val pounds = gym(LB, "45 35 25 10 5 2.5")
        assertEquals("45: Just the bar", pounds.text("45"))
        assertEquals("135: 45 per side", pounds.text("135"))
        assertEquals("185: 45 + 25 per side", pounds.text("185"))
        assertEquals("230: 2 × 45 + 2.5 per side", pounds.text("230"))
        assertEquals("495: 5 × 45 per side", pounds.text("495"))
        val kilos = gym(KG, "25 20 15 10 5 2.5 1.25")
        assertEquals("100: 25 + 15 per side", kilos.text("100"))
        assertEquals("62.5: 20 + 1.25 per side", kilos.text("62.5"))
    }

    @Test
    fun aWeightThatCannotBeMadeBecomesTheClosestLighterOneFirst() {
        val pounds = gym(LB, "45 35 25 10 5")
        assertEquals("135: 45 per side", pounds.text("140"))
        assertEquals("145: 45 + 5 per side", pounds.text("141"))
        assertEquals("45: Just the bar", pounds.text("20"))
    }

    @Test
    fun aLimitedNumberOfPlatesIsRespected() {
        val few = gym(KG, "20x1 15x2 5x1")
        assertEquals("90: 20 + 15 per side", few.text("90"))
        assertEquals("130: 20 + 2 × 15 + 5 per side", few.text("500"))
        assertNull(few.loads(Equipment.BARBELL).above(KG.g("130")))
        // Taking the heaviest plate first would get stuck here.
        assertEquals("80: 2 × 15 per side", gym(KG, "20 15").text("80"))
    }

    /** Compares with every combination of plates, tried one by one. */
    @Test
    fun everyAnswerMatchesTryingAllCombinations() {
        val random = Random(7)
        repeat(150) {
            val unit = if (it % 2 == 0) LB else KG
            val sizes = listOf(4500, 3500, 2500, 2000, 1500, 1000, 500, 250, 125).shuffled(random).take(4)
            val pairs = sizes.map { random.nextInt(1, 4) }
            val oneEnd = it % 5 == 0
            val bar = listOf(4500, 2000, 1000).random(random)
            val gym = gym(
                unit, sizes.indices.joinToString(" ") { i -> "${sizes[i].toBigDecimal().movePointLeft(2).toPlainString()}x${pairs[i]}" },
                machines = listOf(Gym.Machine("example-1", null, unit.grams(bar.toLong()), oneEnd)),
            )
            // Each total with the fewest plates that make it.
            var sums = mapOf(0 to 0)
            for (i in sizes.indices) {
                sums = sums.flatMap { (sum, count) -> (0..pairs[i] * (if (oneEnd) 2 else 1)).map { n -> sum + n * sizes[i] to count + n } }
                    .groupBy({ (sum, _) -> sum }, { (_, count) -> count }).mapValues { (_, counts) -> counts.min() }
            }
            val totals = sums.mapKeys { (sum, _) -> bar + sum * (if (oneEnd) 1 else 2) }
            val loads = gym.loads(Equipment.BARBELL)
            repeat(20) {
                // Never within 0.02 of a real weight, which would count as that weight.
                val wanted = random.nextInt(0, 12_000) * 5
                val grams = unit.grams(wanted.toLong())
                val closest = totals.keys.minWith(compareBy({ abs(it - wanted) }, { it }))
                val setup = loads.plates(grams)!!
                assertEquals(unit.grams(closest.toLong()), setup.weightG)
                assertEquals(totals[closest], setup.plates.sumOf { it.count })
                assertEquals(closest.toLong(), bar + setup.plates.sumOf { unit.hundredths(it.weightG) * it.count } * (if (oneEnd) 1 else 2))
                assertEquals(totals.keys.filter { it > wanted }.minOrNull()?.let { unit.grams(it.toLong()) }, loads.above(grams))
                assertEquals(totals.keys.filter { it < wanted }.maxOrNull()?.let { unit.grams(it.toLong()) }, loads.below(grams))
                assertEquals(wanted in totals, loads.has(grams))
            }
        }
    }

    @Test
    fun steppingUpAndBackDownGoesThroughTheSameWeights() {
        val loads = gym(LB, "45 35 25 10 5 2.5").loads(Equipment.BARBELL)
        val up = generateSequence(LB.g("45")) { loads.above(it) }.take(80).toList()
        assertEquals((0..79).map { LB.g("${45 + 5 * it}") }, up)
        assertEquals(up.reversed(), generateSequence(up.last()) { loads.below(it) }.toList())
        assertTrue(up.all(loads::has))
    }

    @Test
    fun platesOfOddSizesStayQuick() {
        val loads = gym(LB, "45 35 25 10 5 2.5 44.09 22.05").loads(Equipment.BARBELL)
        val started = System.nanoTime()
        assertTrue(warmUps(LB.g("500"), loads).isNotEmpty())
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 1_000)
    }

    @Test
    fun aGymInTheOtherUnitKeepsItsOwnPlates() {
        val loads = loadsFor(gym(LB, "45 25 10 5 2.5"), "example-1", exercise(Equipment.BARBELL), KG)
        assertEquals(LB, loads.unit)
        val setup = loads.plates(KG.g("61.2"))!!
        assertEquals("45 per side" to LB.g("135"), setup.text to setup.weightG)
    }

    @Test
    fun weightsTypedInTheOtherUnitStillCount() {
        for ((plates, own) in listOf(LB to KG, KG to LB)) {
            val loads = loadsFor(gym(plates, if (plates == LB) "45 25 10 5 2.5" else "20 10 5 2.5 1.25"), "example-1", exercise(Equipment.BARBELL), own)
            val real = generateSequence(plates.g(if (plates == LB) "45" else "20")) { loads.above(it) }.take(60).toList()
            // What the owner sees and types, with two decimals.
            val typed = real.map { own.toGrams(own.shownLoad(it)) }
            assertTrue(typed.all(loads::has))
            assertEquals(real.drop(1), typed.dropLast(1).map { loads.above(it) })
            assertEquals(real.dropLast(1), typed.drop(1).map { loads.below(it) })
        }
    }

    @Test
    fun eachKindOfEquipment() {
        val stack = Gym.Machine("stack-example", listOf("10", "20", "35").map { LB.g(it) }, null)
        val gym = gym(LB, "45 25 10", machines = listOf(stack, Gym.Machine("sled-example", null, LB.g("75")), stack.copy(exerciseId = "std-assisted-pull-up")))
        assertEquals(LB.g("12.5"), gym.loads(Equipment.DUMBBELL).nearest(LB.g("14")))
        assertNull(gym.loads(Equipment.DUMBBELL).above(LB.g("20")))
        assertNull(gym.loads(Equipment.DUMBBELL).plates(LB.g("20")))
        assertEquals(LB.g("35"), gym.loads(Equipment.CABLE, "stack-example").above(LB.g("20")))
        assertEquals("45 per side", gym.loads(Equipment.PLATE_LOADED, "sled-example").plates(LB.g("165"))!!.text)
        assertEquals("only the plates count until the owner says more", "45 per side", gym.loads(Equipment.PLATE_LOADED).plates(LB.g("90"))!!.text)
        assertEquals("2 × 45", gym.loads(Equipment.PLATE_LOADED, "std-t-bar-row").plates(LB.g("90"))!!.text)
        assertEquals("45", gym.loads(Equipment.BARBELL, "std-landmine-row").plates(LB.g("90"))!!.text)
        val belt = gym.loads(Equipment.BODYWEIGHT, tracking = Tracking.BODYWEIGHT_REPS)
        assertEquals("25 + 10", belt.plates(LB.g("35"))!!.text)
        assertEquals("less help is the next step up", LB.g("-15"), belt.above(LB.g("-20")))
        assertEquals(0L, belt.above(LB.g("-5")))
        assertEquals(LB.g("-5"), belt.below(0))
        assertNull(belt.plates(LB.g("-20")))
        val described = gym(LB, "45 25 10", machines = listOf(stack.copy(exerciseId = "std-pull-up"), Gym.Machine("std-chest-dip", null, 0, true)))
        for (id in listOf("std-pull-up", "std-chest-dip")) {
            val loads = described.loads(Equipment.BODYWEIGHT, id, Tracking.BODYWEIGHT_REPS)
            assertEquals("plain bodyweight and help stay possible", listOf(0L, LB.g("-20")), listOf(0L, LB.g("-20")).map(loads::nearest))
        }
        val assisted = gym.loads(Equipment.MACHINE, "std-assisted-pull-up", Tracking.BODYWEIGHT_REPS)
        assertEquals(LB.g("-10"), assisted.above(LB.g("-20")))
    }

    @Test
    fun whatTheGymDoesNotSayGoesByRoundSteps() {
        for (loads in listOf(
            loadsFor(null, "example-1", exercise(Equipment.BARBELL), KG),
            loadsFor(gym(LB, "45"), "example-1", exercise(Equipment.CABLE), KG),
            loadsFor(gym(LB, "45"), "example-1", exercise(Equipment.TRAP_BAR), KG),
        )) {
            assertFalse(loads.known)
            assertEquals(KG.g("62.5"), loads.nearest(KG.g("61.3")))
            assertEquals(KG.g("65"), loads.above(KG.g("62.5")))
            assertEquals(KG.g("60"), loads.below(KG.g("62.5")))
            assertNull(loads.plates(KG.g("60")))
        }
    }

    private fun warm(loads: Loads, weight: String, alreadyWarm: Boolean = false) =
        warmUps(loads.unit.g(weight), loads, alreadyWarm).map { "${loads.unit.shownLoad(it.weightG)}x${it.reps}" }

    @Test
    fun warmUpsGetHeavierInStepsThatTheGymHas() {
        val pounds = gym(LB, "45 35 25 10 5 2.5")
        val bar = pounds.loads(Equipment.BARBELL)
        assertEquals(listOf("45x10", "115x5", "155x3", "185x1"), warm(bar, "225"))
        assertEquals(listOf("45x10", "65x5", "95x3"), warm(bar, "135"))
        assertEquals(listOf("45x10"), warm(bar, "65"))
        assertEquals(emptyList<String>(), warm(bar, "45"))
        assertEquals("one is enough once the muscle is warm", listOf("155x3"), warm(bar, "225", alreadyWarm = true))
        assertEquals(listOf("10x8", "12.5x4"), warm(pounds.loads(Equipment.DUMBBELL), "20"))
        assertEquals("light weights need none", emptyList<String>(), warm(pounds.loads(Equipment.DUMBBELL), "15"))
        assertEquals(listOf("0x5", "25x3"), warm(pounds.loads(Equipment.BODYWEIGHT, tracking = Tracking.BODYWEIGHT_REPS), "50"))
    }

    @Test
    fun warmUpsAreAlwaysLighterAndLoadable() {
        for (gym in listOf(gym(LB, "45 35 25 10 5 2.5"), gym(LB, "45"), gym(KG, "25 20 15 10 5 2.5 1.25"), gym(KG, "20x2 10x1"))) {
            for (equipment in listOf(Equipment.BARBELL, Equipment.EZ_BAR, Equipment.DUMBBELL, Equipment.PLATE_LOADED, Equipment.CABLE)) {
                val loads = gym.loads(equipment)
                for (working in 0L..300_000L step 2_300) {
                    val sets = warmUps(working, loads)
                    assertTrue(sets.all { loads.has(it.weightG) && it.weightG < working })
                    assertEquals(sets.map { it.weightG }.distinct().sorted(), sets.map { it.weightG })
                }
            }
        }
    }
}
