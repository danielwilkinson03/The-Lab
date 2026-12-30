package com.thelab.food.log

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.thelab.core.OnePerApp
import com.thelab.core.data.Editor
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.PLANNED_FOOD
import com.thelab.core.data.Record
import com.thelab.core.data.WATER_ENTRY
import com.thelab.core.data.WATER_SETTINGS
import com.thelab.core.data.WaterEntry
import com.thelab.core.data.WaterSettings
import com.thelab.core.data.automaticChanges
import com.thelab.core.data.doWhenAsked
import com.thelab.core.data.newId
import com.thelab.core.data.setWaterGoal
import com.thelab.core.data.undoAutomatic
import com.thelab.core.data.waterSettings
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.FoodOrigin
import com.thelab.food.usual.USUAL_MEALS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/**
 * What the last change to the log was, and how to take it back. [automatic] is its id in the list of automatic changes, if
 * it is there. [ofWater] keeps it apart from the last change to food, so that a glass of water can't take away the Undo of a meal.
 */
class LastChange(val text: String, val automatic: String? = null, val ofWater: Boolean = false, val revert: Editor.() -> Unit)

/**
 * Every change to the food log and the meal plan goes through here, so that each one can be undone from whichever screen comes
 * next. It belongs to the app instead of a screen, because a save must not stop when its screen closes.
 */
class FoodLog(private val store: LabStore, private val lookUp: suspend (String) -> Food?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var lastChange by mutableStateOf<LastChange?>(null)
        private set

    /** The last change to water or the cups, with an Undo of its own. */
    var lastWaterChange by mutableStateOf<LastChange?>(null)
        private set

    /** Set when the last save failed. */
    var failure by mutableStateOf<String?>(null)
        private set

    private val running = mutableSetOf<String>()
    private val finished = mutableMapOf<String, Long>()

    /** [then] gets the new ids. It isn't called when the save failed. */
    fun add(
        entries: List<FoodEntry>,
        plan: Boolean = false,
        text: String = "${if (plan) "Planned" else "Added"} ${entries.summary()}",
        then: (List<String>) -> Unit = {},
    ) = save("food $plan ${entries.map { it.foodKey }}", then) {
        val kind = kind(plan)
        val ids = entries.map { add(kind, it) }
        ids to LastChange(text) { ids.forEach { delete(kind, it) } }
    }

    /** Lets the owner take back a suggestion of Claude's that was just approved. Approving itself saves the [entries], by their id. */
    fun approved(entries: Map<String, FoodEntry>, plan: Boolean = false) {
        val kind = kind(plan)
        lastChange = LastChange("${if (plan) "Planned" else "Added"} ${entries.values.toList().summary()}") {
            entries.keys.forEach { if (get(kind, it) != null) delete(kind, it) }
        }
    }

    /** The same for a drink. Its Undo goes where that of food does, because a page of suggestions shows only one. */
    fun approvedWater(id: String, text: String) {
        lastChange = LastChange("Added $text") { if (get(WATER_ENTRY, id) != null) delete(WATER_ENTRY, id) }
    }

    /** Turns [planned] food into what was eaten, all in one save. Each keeps its planned time, or gets the time [at]. */
    fun logPlanned(planned: List<Record<FoodEntry>>, at: LogTime?) = save<Unit>("plan ${planned.map { it.id }}", {}) {
        // Another screen may have logged or removed some of it a moment ago.
        val before = planned.mapNotNull { get(PLANNED_FOOD, it.id) }
        val left = before.map { it.id }.toSet()
        val eaten = planned.filter { it.id in left }.map { it.data }
        val ids = eaten.map { add(FOOD_ENTRY, if (at == null) it else it.copy(day = at.day, at = at.at)) }
        before.forEach { delete(PLANNED_FOOD, it.id) }
        Unit to if (before.isEmpty()) null else LastChange("Logged ${eaten.summary()}") {
            ids.forEach { delete(FOOD_ENTRY, it) }
            before.forEach { if (get(PLANNED_FOOD, it.id) == null) undoDelete(PLANNED_FOOD, it) }
        }
    }

    fun change(old: Record<FoodEntry>, new: FoodEntry, plan: Boolean = false, then: () -> Unit) = save<Unit>("entry ${old.id}", { then() }) {
        val kind = kind(plan)
        change(kind, old.id, new)
        Unit to LastChange("Changed ${new.name}") { if (get(kind, old.id) != null) change(kind, old.id, old.data) }
    }

    /** Moves food that was eaten to another [hour] of its day, all in one save. */
    fun move(records: List<Record<FoodEntry>>, hour: Int, now: ZonedDateTime, then: () -> Unit) = save<Unit>("move $hour ${records.map { it.id }}", { then() }) {
        val before = records.mapNotNull { get(FOOD_ENTRY, it.id) }
        before.forEach { change(FOOD_ENTRY, it.id, it.data.movedTo(Slot(it.data.day, hour), now)) }
        Unit to if (before.isEmpty()) null else LastChange("Moved ${before.map { it.data }.summary()} to ${hourName(hour)}") {
            before.forEach { if (get(FOOD_ENTRY, it.id) != null) change(FOOD_ENTRY, it.id, it.data) }
        }
    }

    fun delete(records: List<Record<FoodEntry>>, plan: Boolean = false, then: () -> Unit = {}) = save<Unit>("entry ${records.map { it.id }}", { then() }) {
        val kind = kind(plan)
        records.forEach { delete(kind, it.id) }
        Unit to LastChange("${if (plan) "Removed" else "Deleted"} ${records.map { it.data }.summary()}") {
            records.forEach { if (get(kind, it.id) == null) undoDelete(kind, it) }
        }
    }

    /** Deletes what [add] just saved. [foods] are the same as for [add], so a double tap can't add and take back at once. */
    fun takeBack(ids: List<String>, foods: List<FoodEntry>, plan: Boolean = false) = save<Unit>("food $plan ${foods.map { it.foodKey }}", {}) {
        val kind = kind(plan)
        val records = ids.mapNotNull { get(kind, it) }
        records.forEach { delete(kind, it.id) }
        Unit to LastChange("Took back ${records.map { it.data }.summary()}") {
            records.forEach { if (get(kind, it.id) == null) undoDelete(kind, it) }
        }
    }

    /**
     * Logs a usual meal after a tap on its notification, and lists it with the automatic changes. Returns the id of that
     * change, or `null` when any of it was eaten around then already, such as after a second tap.
     */
    suspend fun logUsual(foods: List<FoodEntry>, time: LogTime, why: String, now: OffsetDateTime): String? {
        val entries = foods.map { it.copy(day = time.day, at = time.at) }
        val text = "Logged ${entries.summary()}"
        val id = store.edit {
            val eaten = between(FOOD_ENTRY, time.day, time.day).map { it.data }
            val isLogged = Meal(entries).isStillOpen(time.at.toLocalTime(), eaten, emptyList()) &&
                doWhenAsked(USUAL_MEALS, text, why, now) { entries.forEach { add(FOOD_ENTRY, it) } }
            if (isLogged) automaticChanges(now.toLocalDate(), 1, USUAL_MEALS).first().id else null
        } ?: return null
        lastChange = LastChange(text, id) { undoAutomatic(id, OffsetDateTime.now()) }
        return id
    }

    /** Takes back what [logUsual] logged. Returns false when it was changed or taken back since. */
    suspend fun undoUsual(change: String, now: OffsetDateTime): Boolean {
        val undone = store.edit { undoAutomatic(change, now) }
        lastChange?.let { if (it.automatic == change) forget(it) }
        return undone
    }

    /** A `null` [status] is an ordinary day. */
    fun mark(day: LocalDate, status: NutritionDay.Status?) = save<Unit>("mark $day", {}) {
        if (status == null) clear(NUTRITION_DAY, day) else set(NUTRITION_DAY, NutritionDay(day, status))
        Unit to null
    }

    /** Every tap on a cup counts, however fast they come. A page that logs one drink and closes passes its own [page] id, so a double tap there logs one. */
    fun addWater(entry: WaterEntry, text: String, page: String = newId()) = save<Unit>("water $page", {}) {
        val id = add(WATER_ENTRY, entry)
        Unit to LastChange(text, ofWater = true) { delete(WATER_ENTRY, id) }
    }

    fun changeWater(old: Record<WaterEntry>, volumeUl: Long, text: String, then: () -> Unit) = save<Unit>("water ${old.id}", { then() }) {
        // Deleted a moment ago, it stays deleted.
        if (get(WATER_ENTRY, old.id) != null) change(WATER_ENTRY, old.id, old.data.copy(volumeUl = volumeUl))
        Unit to LastChange(text, ofWater = true) { if (get(WATER_ENTRY, old.id) != null) change(WATER_ENTRY, old.id, old.data) }
    }

    fun deleteWater(old: Record<WaterEntry>, text: String, then: () -> Unit) = save<Unit>("water delete ${old.id}", { then() }) {
        delete(WATER_ENTRY, old.id)
        Unit to LastChange(text, ofWater = true) { if (get(WATER_ENTRY, old.id) == null) undoDelete(WATER_ENTRY, old) }
    }

    fun setWaterGoal(today: LocalDate, volumeUl: Long?, then: () -> Unit) = save<Unit>("water goal $volumeUl", { then() }) {
        setWaterGoal(today, volumeUl)
        Unit to null
    }

    /** Changes the cups or their unit. [change] gets what is saved by then, so quick taps, such as to move a cup up twice, build on each other. */
    fun changeWaterSettings(text: String, then: () -> Unit = {}, change: (WaterSettings) -> WaterSettings) = save<Unit>("water ${newId()}", { then() }) {
        val before = waterSettings()
        val after = change(before)
        if (after != before) set(WATER_SETTINGS, after)
        // The second half of a double tap changes nothing, and must not take the place of what can be undone.
        Unit to if (after == before) null else LastChange(text, ofWater = true) { set(WATER_SETTINGS, before) }
    }

    fun undo(change: LastChange) {
        save<Unit>("undo ${change.ofWater}", { forget(change) }) {
            change.revert(this)
            Unit to null
        }
    }

    fun forget(change: LastChange) {
        if (lastChange === change) lastChange = null
        if (lastWaterChange === change) lastWaterChange = null
    }

    fun forgetFailure() {
        failure = null
    }

    /**
     * What logging [entry] again should save. For the owner's own foods, recipes and restaurant menus that is the food as it is now, so
     * a corrected recipe or a newer menu is used from then on. For anything else it is a copy of the entry, which needs no looking
     * up: opening the food database takes a few seconds after an update.
     */
    suspend fun current(entry: FoodEntry): FoodEntry {
        if (entry.source !in KEPT_ON_PHONE) return entry
        val food = entry.foodId?.let { find(it) } ?: return entry
        return food.portionLike(entry)?.toEntry(LogTime(entry.day, entry.at)) ?: entry
    }

    /** `null` when the food is gone, or can't be looked up right now. The log still works without it. */
    suspend fun find(foodId: String): Food? = try {
        lookUp(foodId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * A second tap on the same thing is ignored until shortly after the first is saved. Different things are
     * all saved, in the order they were tapped. The last change stays undoable when a save fails or has no undo of its own.
     */
    private fun <T> save(what: String, then: (T) -> Unit, block: Editor.() -> Pair<T, LastChange?>) {
        if (what in running || millis() - (finished[what] ?: Long.MIN_VALUE / 2) < DOUBLE_TAP) return
        running += what
        failure = null
        scope.launch {
            val result = runCatching { store.edit(block) }
            running -= what
            result.onSuccess { (value, change) ->
                finished[what] = millis()
                if (change != null) if (change.ofWater) lastWaterChange = change else lastChange = change
                then(value)
            }.onFailure { failure = "That didn't save. Nothing was changed." }
        }
    }

    companion object {
        private val one = OnePerApp { app -> FoodLog(LabStore.of(app)) { FoodLibrary.of(app).find(it) } }

        /** The app's one food log. */
        fun of(context: Context): FoodLog = one.of(context)
    }
}

private val KEPT_ON_PHONE = setOf(FoodOrigin.CUSTOM.code, FoodOrigin.RECIPE.code, FoodOrigin.MENU.code)

private fun kind(plan: Boolean) = if (plan) PLANNED_FOOD else FOOD_ENTRY

private const val DOUBLE_TAP = 600L

private fun millis() = System.nanoTime() / 1_000_000

internal fun List<FoodEntry>.summary() = singleOrNull()?.name ?: "$size foods"
