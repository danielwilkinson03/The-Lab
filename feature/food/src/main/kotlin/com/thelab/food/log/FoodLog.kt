package com.thelab.food.log

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.thelab.core.data.Editor
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.FoodEntry
import com.thelab.core.data.LabStore
import com.thelab.core.data.NUTRITION_DAY
import com.thelab.core.data.NutritionDay
import com.thelab.core.data.Record
import com.thelab.food.library.Food
import com.thelab.food.library.FoodLibrary
import com.thelab.food.library.FoodOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the last change to the log was, and how to take it back. */
class LastChange(val text: String, val revert: Editor.() -> Unit)

/**
 * Every change to the food log goes through here, so that each one can be undone from whichever screen comes
 * next. It belongs to the app instead of a screen, because a save must not stop when its screen closes.
 */
class FoodLog(private val store: LabStore, private val lookUp: suspend (String) -> Food?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var lastChange by mutableStateOf<LastChange?>(null)
        private set

    /** Set when the last save failed. */
    var failure by mutableStateOf<String?>(null)
        private set

    private val running = mutableSetOf<String>()
    private val finished = mutableMapOf<String, Long>()

    /** [then] gets the new ids. It isn't called when the save failed. */
    fun add(entries: List<FoodEntry>, text: String = "Added ${entries.summary()}", then: (List<String>) -> Unit = {}) = save("food ${entries.map { it.foodKey }}", then) {
        val ids = entries.map { add(FOOD_ENTRY, it) }
        ids to LastChange(text) { ids.forEach { delete(FOOD_ENTRY, it) } }
    }

    fun change(old: Record<FoodEntry>, new: FoodEntry, then: () -> Unit) = save<Unit>("entry ${old.id}", { then() }) {
        change(FOOD_ENTRY, old.id, new)
        Unit to LastChange("Changed ${new.name}") { if (get(FOOD_ENTRY, old.id) != null) change(FOOD_ENTRY, old.id, old.data) }
    }

    fun delete(records: List<Record<FoodEntry>>, then: () -> Unit = {}) = save<Unit>("entry ${records.map { it.id }}", { then() }) {
        records.forEach { delete(FOOD_ENTRY, it.id) }
        Unit to LastChange("Deleted ${records.map { it.data }.summary()}") {
            records.forEach { if (get(FOOD_ENTRY, it.id) == null) undoDelete(FOOD_ENTRY, it) }
        }
    }

    /** Deletes what [add] just saved. [foods] are the same as for [add], so a double tap can't add and take back at once. */
    fun takeBack(ids: List<String>, foods: List<FoodEntry>) = save<Unit>("food ${foods.map { it.foodKey }}", {}) {
        val records = ids.mapNotNull { get(FOOD_ENTRY, it) }
        records.forEach { delete(FOOD_ENTRY, it.id) }
        Unit to LastChange("Took back ${records.map { it.data }.summary()}") {
            records.forEach { if (get(FOOD_ENTRY, it.id) == null) undoDelete(FOOD_ENTRY, it) }
        }
    }

    /** A `null` [status] is an ordinary day. */
    fun mark(day: LocalDate, status: NutritionDay.Status?) = save<Unit>("mark $day", {}) {
        if (status == null) clear(NUTRITION_DAY, day) else set(NUTRITION_DAY, NutritionDay(day, status))
        Unit to null
    }

    fun undo() {
        val change = lastChange ?: return
        save<Unit>("undo", { forget(change) }) {
            change.revert(this)
            Unit to null
        }
    }

    fun forget(change: LastChange) {
        if (lastChange === change) lastChange = null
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
                if (change != null) lastChange = change
                then(value)
            }.onFailure { failure = "That didn't save. Nothing was changed." }
        }
    }

    companion object {
        @SuppressLint("StaticFieldLeak") // Only ever holds the app itself.
        private var current: Pair<Context, FoodLog>? = null

        /** The app's one food log. */
        @Synchronized
        fun of(context: Context): FoodLog {
            val app = context.applicationContext
            current?.let { (owner, log) -> if (owner === app) return log }
            return FoodLog(LabStore.of(app)) { FoodLibrary.of(app).find(it) }.also { current = app to it }
        }
    }
}

private val KEPT_ON_PHONE = setOf(FoodOrigin.CUSTOM.code, FoodOrigin.RECIPE.code, FoodOrigin.MENU.code)

private const val DOUBLE_TAP = 600L

private fun millis() = System.nanoTime() / 1_000_000

private fun List<FoodEntry>.summary() = singleOrNull()?.name ?: "$size foods"
