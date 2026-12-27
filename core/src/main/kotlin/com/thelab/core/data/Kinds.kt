package com.thelab.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.WeekFields
import java.util.Locale

/*
 * What the app saves. Units, limits and meanings are in docs/SYNC_FORMAT.md. To change a class here,
 * follow docs/SAVED_DATA.md, or records that are already on the phone can become unreadable.
 */

val FOOD_ENTRY = EntryKind("food_entry", FoodEntry.serializer(), FoodEntry::check)

/**
 * Food the owner plans to eat, saved as the entry it becomes once eaten. It has a kind of its own, so that nothing
 * which adds up what was eaten can count it. Logging it adds a [FOOD_ENTRY] and deletes this. Stays on the phone.
 */
val PLANNED_FOOD = EntryKind("planned_food", FoodEntry.serializer(), FoodEntry::check)

val NUTRITION_DAY = DayKind("nutrition_day", NutritionDay.serializer()) { checkDay(it.day) }
val EXPENDITURE_DAY = DayKind("expenditure_day", ExpenditureDay.serializer(), ExpenditureDay::check)
val WEIGH_IN = EntryKind("weigh_in", WeighIn.serializer(), WeighIn::check)
val WEIGHT_TREND_DAY = DayKind("weight_trend_day", WeightTrendDay.serializer(), WeightTrendDay::check)
val GOAL = VersionedKind("goal", Goal.serializer(), Goal::check)
val TARGETS = VersionedKind("targets", Targets.serializer(), Targets::check)

/** What a day has more or less than its targets, to save for a big day. Kept apart, so that no target is edited. */
val TARGET_SHIFT = DayKind("target_shift", TargetShift.serializer(), TargetShift::check)
val PREFERENCES = SingleKind("preferences", Preferences.serializer())
val PROPOSAL = EntryKind("proposal", Proposal.serializer(), Proposal::check)
val CUSTOM_FOOD = EntryKind("custom_food", CustomFood.serializer(), CustomFood::check)
val RECIPE = EntryKind("recipe", Recipe.serializer(), Recipe::check)

/** Saved under "menu-" and the restaurant's own short name, so that a newer menu takes the place of the old one. */
val RESTAURANT_MENU = KeyedKind("restaurant_menu", RestaurantMenu.serializer(), RestaurantMenu::check)

/** Written by the app itself. They are backed up, but not counted when telling the owner how much was logged. */
internal val ESTIMATES = setOf(WEIGHT_TREND_DAY.name, EXPENDITURE_DAY.name, AUTOMATIC_CHANGE.name)

/** Amounts in small whole units: calories (1 kcal is 1,000) and milligrams. `null` means unknown, never zero. */
@Serializable
data class Nutrients(
    @SerialName("energy_cal") val energyCal: Long?,
    @SerialName("protein_mg") val proteinMg: Long?,
    @SerialName("carbs_mg") val carbsMg: Long?,
    @SerialName("fat_mg") val fatMg: Long?,
    @SerialName("fiber_mg") val fiberMg: Long?,
) {
    internal fun check() = Nutrient.entries.forEach { checkSmall(it.of(this), it.name) }

    companion object {
        val UNKNOWN = Nutrients(null, null, null, null, null)
    }
}

/** Something eaten. It carries its own copy of the nutrition, so editing a food later can't change it. */
@Serializable
data class FoodEntry(
    /** The day it counts toward, which can differ from the date in [at] for a snack after midnight. */
    val day: Day,
    val at: Moment,
    val name: String,
    val brand: String?,
    /** Where the numbers came from: a short code such as `usda` or `quick_add`. */
    val source: String,
    val amount: Double?,
    val unit: String?,
    @SerialName("weight_mg") val weightMg: Long?,
    @SerialName("energy_cal") val energyCal: Long?,
    @SerialName("protein_mg") val proteinMg: Long?,
    @SerialName("carbs_mg") val carbsMg: Long?,
    @SerialName("fat_mg") val fatMg: Long?,
    @SerialName("fiber_mg") val fiberMg: Long?,
    /** Finds the food again, to log it with its current numbers. `null` when it was never looked up. Stays on the phone. */
    @SerialName("food_id") val foodId: String? = null,
) {
    constructor(
        day: LocalDate, at: OffsetDateTime, name: String, brand: String?, source: String,
        amount: Double?, unit: String?, weightMg: Long?, nutrients: Nutrients, foodId: String? = null,
    ) : this(
        day, at, name, brand, source, amount, unit, weightMg,
        nutrients.energyCal, nutrients.proteinMg, nutrients.carbsMg, nutrients.fatMg, nutrients.fiberMg, foodId,
    )

    /** The nutrition of the amount eaten, not of 100 g. */
    val nutrients get() = Nutrients(energyCal, proteinMg, carbsMg, fatMg, fiberMg)

    /** False for amounts so large that saving would be refused, to say so before trying. */
    val canBeSaved get() = runCatching { check() }.isSuccess

    internal fun check() {
        checkDay(day)
        checkMoment(at)
        require(SOURCE.matches(source)) { "source needs 1 to 30 lower case letters, digits or _" }
        require(amount == null || amount in 0.0..1_000_000.0) { "amount is out of range" }
        checkSmall(weightMg, "weight")
        nutrients.check()
    }
}

/** Says something about a whole day of eating. An ordinary day doesn't need one. */
@Serializable
data class NutritionDay(val day: Day, val status: Status) {
    @Serializable
    enum class Status {
        /** Counts like a day without a mark. The owner said that everything is logged, however little it looks. */
        @SerialName("complete") COMPLETE,
        @SerialName("partial") PARTIAL,
        /** Nothing was eaten: a real zero, unlike a day nobody logged. */
        @SerialName("fasted") FASTED,
    }
}

/** The app's estimate of the calories burned on a day. */
@Serializable
data class ExpenditureDay(val day: Day, @SerialName("energy_cal") val energyCal: Long) {
    internal fun check() {
        checkDay(day)
        checkSmall(energyCal, "energy")
    }
}

@Serializable
data class WeighIn(val day: Day, val at: Moment, @SerialName("weight_g") val weightG: Long) {
    internal fun check() {
        checkDay(day)
        checkMoment(at)
        checkWeight(weightG)
    }
}

/** The app's smoothed weight for a day. */
@Serializable
data class WeightTrendDay(val day: Day, @SerialName("weight_g") val weightG: Long) {
    internal fun check() {
        checkDay(day)
        checkWeight(weightG)
    }
}

/** A bulk, cut or maintain phase, from a day until the next one starts. A planned cycle is several of these. */
@Serializable
data class Goal(
    @SerialName("effective_from") val effectiveFrom: Day,
    val phase: Phase,
    /** Negative when losing. */
    @SerialName("weekly_change_g") val weeklyChangeG: Long?,
    @SerialName("goal_weight_g") val goalWeightG: Long?,
) {
    @Serializable
    enum class Phase {
        @SerialName("bulk") BULK,
        @SerialName("cut") CUT,
        @SerialName("maintain") MAINTAIN,
    }

    internal fun check() {
        checkDay(effectiveFrom)
        require(weeklyChangeG == null || weeklyChangeG in -10_000..10_000) { "weekly change is out of range" }
        goalWeightG?.let(::checkWeight)
    }
}

/** What to eat, from a day until the next targets start. */
@Serializable
data class Targets(
    @SerialName("effective_from") val effectiveFrom: Day,
    @SerialName("every_day") val everyDay: Nutrients,
    /** When set, replaces [everyDay] on days with a workout. */
    @SerialName("training_day") val trainingDay: Nutrients?,
    /** When set, replaces [everyDay] on days without one. */
    @SerialName("rest_day") val restDay: Nutrients?,
) {
    internal fun check() {
        checkDay(effectiveFrom)
        listOfNotNull(everyDay, trainingDay, restDay).forEach(Nutrients::check)
    }
}

/** Read it with `dayTargets`, which adds it to the day's targets. Plan it with [withBigDay]. */
@Serializable
data class TargetShift(
    val day: Day,
    /** Negative on a day that saves. The macros aren't saved: they follow from the calories. */
    @SerialName("energy_cal") val energyCal: Long,
) {
    internal fun check() {
        checkDay(day)
        require(energyCal != 0L && energyCal in -MOST_SHIFTED_CAL..MOST_SHIFTED_CAL) { "the shift is out of range" }
    }

    companion object {
        const val MOST_SHIFTED_CAL = 10_000_000L
    }
}

@Serializable
data class Preferences(
    @SerialName("weight_unit") val weightUnit: WeightUnit,
    @SerialName("week_starts_on") val weekStartsOn: WeekStart,
)

/** The saved preferences, or what is usual in the phone's region until the owner has chosen. */
fun Reader.preferences(region: Locale = Locale.getDefault()): Preferences = get(PREFERENCES)?.data ?: Preferences(
    weightUnit = if (region.country in setOf("US", "LR", "MM")) WeightUnit.LB else WeightUnit.KG,
    weekStartsOn = WeekStart.entries.firstOrNull { it.day == WeekFields.of(region).firstDayOfWeek } ?: WeekStart.MONDAY,
)

@Serializable
enum class WeightUnit {
    @SerialName("kg") KG,
    @SerialName("lb") LB,
}

@Serializable
enum class WeekStart(val day: DayOfWeek) {
    @SerialName("monday") MONDAY(DayOfWeek.MONDAY),
    @SerialName("sunday") SUNDAY(DayOfWeek.SUNDAY),
    @SerialName("saturday") SATURDAY(DayOfWeek.SATURDAY),
}

/**
 * A change Claude suggested. Saving it changes nothing else. Approving one saves the change and the new
 * [status] in a single [LabStore.edit], so a crash can't apply it twice.
 */
@Serializable
data class Proposal(
    /** What it changes, such as `targets` or `food_entry`. */
    val type: String,
    val change: JsonObject,
    val reason: String,
    /** The [Record.rev] of what it was based on, to notice when that changed since. `null` for something new. */
    @SerialName("base_rev") val baseRev: Long?,
    val status: Status,
    val at: Moment,
    @SerialName("decided_at") val decidedAt: Moment?,
) {
    @Serializable
    enum class Status {
        @SerialName("waiting") WAITING,
        @SerialName("approved") APPROVED,
        @SerialName("rejected") REJECTED,
        @SerialName("expired") EXPIRED,
    }

    internal fun check() {
        checkMoment(at)
        decidedAt?.let(::checkMoment)
        require((status == Status.WAITING) == (decidedAt == null)) { "a decided proposal needs a time, a waiting one has none" }
    }
}

/** A food the owner typed in, usually from a label. Changing one never changes what was already eaten. */
@Serializable
data class CustomFood(
    val name: String,
    val brand: String?,
    /** Digits only, without leading zeros. See [withoutLeadingZeros]. */
    val barcode: String?,
    /** What one serving is called, such as "1 bar". */
    @SerialName("serving_name") val servingName: String,
    /** The weight of one serving, when the label gives grams. */
    @SerialName("serving_weight_mg") val servingWeightMg: Long?,
    /** The volume of one serving in thousandths of a milliliter, when the label gives that instead of grams. */
    @SerialName("serving_volume_ul") val servingVolumeUl: Long?,
    /** For exactly one serving. */
    val nutrients: Nutrients,
) {
    internal fun check() {
        require(name.isNotBlank()) { "a food needs a name" }
        require(servingName.isNotBlank()) { "a serving needs a name" }
        require(barcode == null || BARCODE.matches(barcode)) { "a barcode is digits without leading zeros" }
        require(servingWeightMg == null || servingVolumeUl == null) { "a serving has a weight or a volume, not both" }
        checkAboveZero(servingWeightMg, "serving weight")
        checkAboveZero(servingVolumeUl, "serving volume")
        nutrients.check()
    }
}

/** A dish made of [ingredients]. Changing one never changes what was already eaten. */
@Serializable
data class Recipe(
    val name: String,
    val ingredients: List<Ingredient>,
    /** What the finished dish weighs. Cooking adds or removes water, so it is not the sum of the ingredients. */
    @SerialName("cooked_weight_mg") val cookedWeightMg: Long?,
    /** How many servings the whole dish makes. */
    val servings: Double,
) {
    internal fun check() {
        require(name.isNotBlank()) { "a recipe needs a name" }
        require(ingredients.isNotEmpty()) { "a recipe needs an ingredient" }
        ingredients.forEach(Ingredient::check)
        checkAboveZero(cookedWeightMg, "cooked weight")
        require(servings > 0 && servings <= 10_000) { "servings is out of range" }
        total.check()
    }
}

/**
 * Part of a [Recipe]: [amount] times [unit]. It carries its own copy of the food's numbers as the source gave them,
 * so the amount can be changed any number of times without rounding twice, even when the food is gone.
 */
@Serializable
data class Ingredient(
    val name: String,
    val brand: String?,
    val source: String,
    val amount: Double,
    /** Such as "g" or "1 cup". */
    val unit: String,
    /** What [unitSize] and [per] are measured in. */
    val measure: Measure,
    /** How much one [unit] is, such as 140 for a cup of 140 g. */
    @SerialName("unit_size") val unitSize: Double,
    /** The amount that [nutrients] is for, such as 100 for a food listed per 100 g. */
    val per: Double,
    val nutrients: Nutrients,
) {
    @Serializable
    enum class Measure {
        @SerialName("g") GRAMS,
        @SerialName("ml") MILLILITERS,
        /** Nobody knows the weight. */
        @SerialName("serving") SERVINGS,
    }

    internal fun check() {
        require(SOURCE.matches(source)) { "source needs 1 to 30 lower case letters, digits or _" }
        require(unit.isNotBlank()) { "an amount needs a unit" }
        for (size in listOf(amount, unitSize, per)) require(size > 0 && size <= 1_000_000) { "amount is out of range" }
        nutrients.check()
        used.check()
    }
}

/** What a restaurant publishes about its food. Replacing or removing a menu never changes what was already eaten. */
@Serializable
data class RestaurantMenu(
    val name: String,
    /** The page or document the numbers were copied from. */
    val source: String,
    /** When the numbers were last compared with [source]. Not the day of the record, so it isn't called `day`. */
    @SerialName("checked_on") val checkedOn: Day,
    /** In the order they are shown. */
    val items: List<MenuItem>,
) {
    internal fun check() {
        require(name.isNotBlank()) { "a restaurant needs a name" }
        checkDay(checkedOn)
        require(items.isNotEmpty()) { "a menu needs an item" }
        require(items.distinctBy { it.id }.size == items.size) { "two items have the same id" }
        items.forEach(MenuItem::check)
    }
}

@Serializable
data class MenuItem(
    /** Stays the same in a newer menu, so that a logged item is found again. */
    val id: String,
    /** The heading it is listed under, such as "Sides". */
    val section: String,
    val name: String,
    /** What the numbers are for, such as "1 bowl" or "4 oz". */
    @SerialName("serving_name") val servingName: String,
    /** `null` when the restaurant doesn't publish it. */
    @SerialName("serving_weight_mg") val servingWeightMg: Long?,
    /** For exactly one serving. */
    val nutrients: Nutrients,
) {
    internal fun check() {
        require(MENU_ITEM_ID.matches(id)) { "an item's id needs 1 to 60 lower case letters, digits or -" }
        require(section.isNotBlank() && name.isNotBlank() && servingName.isNotBlank()) { "an item needs a section, a name and a serving" }
        checkAboveZero(servingWeightMg, "serving weight")
        nutrients.check()
    }
}

private val MENU_ITEM_ID = Regex("[a-z0-9-]{1,60}")
private val BARCODE = Regex("[1-9][0-9]{0,13}")
private val SOURCE = Regex("[a-z0-9_]{1,30}")

// The relay's limits. One record outside them would hold up every later sync.
internal fun checkDay(day: LocalDate) = require(day.year in 2000..2099) { "the year is out of range" }

internal fun checkMoment(at: OffsetDateTime) {
    checkDay(at.toLocalDate())
    val offset = at.offset.totalSeconds
    require(offset % 60 == 0 && offset in -(15 * 3600 - 60)..(15 * 3600 - 60)) { "the time zone offset is out of range" }
}

internal fun checkWeight(grams: Long) = require(grams in 1..1_000_000) { "weight is out of range" }

internal fun checkSmall(amount: Long?, name: String) =
    require(amount == null || amount in 0..100_000_000) { "$name is out of range" }

private fun checkAboveZero(amount: Long?, name: String) {
    require(amount != 0L) { "$name is zero" }
    checkSmall(amount, name)
}
