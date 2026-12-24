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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the last change to the log was, and how to take it back. [revert] is `null` when nothing was changed. */
class LastChange(val text: String, val revert: (Editor.() -> Unit)?)

/**
 * Every change to the food log goes through here, so that each one can be undone from whichever screen comes
 * next. It belongs to the app instead of a screen, because a save must not stop when its screen closes.
 */
class FoodLog(private val store: LabStore, private val lookUp: suspend (String) -> Food?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var lastChange by mutableStateOf<LastChange?>(null)
        private set

    /** True while saving, so that a quick double tap can't log a meal twice. */
    var busy by mutableStateOf(false)
        private set

    /** [then] gets the new ids. It isn't called when the save failed. */
    fun add(entries: List<FoodEntry>, text: String = "Added ${entries.summary()}", then: (List<String>) -> Unit = {}) = save(then) {
        val ids = entries.map { add(FOOD_ENTRY, it) }
        ids to LastChange(text) { ids.forEach { delete(FOOD_ENTRY, it) } }
    }

    fun change(old: Record<FoodEntry>, new: FoodEntry, then: () -> Unit) = save<Unit>({ then() }) {
        change(FOOD_ENTRY, old.id, new)
        Unit to LastChange("Changed ${new.name}") { if (get(FOOD_ENTRY, old.id) != null) change(FOOD_ENTRY, old.id, old.data) }
    }

    fun delete(records: List<Record<FoodEntry>>, then: () -> Unit = {}) = save<Unit>({ then() }) {
        records.forEach { delete(FOOD_ENTRY, it.id) }
        Unit to LastChange("Deleted ${records.map { it.data }.summary()}") {
            records.forEach { if (get(FOOD_ENTRY, it.id) == null) undoDelete(FOOD_ENTRY, it) }
        }
    }

    /** Deletes what [add] just saved. */
    fun takeBack(ids: List<String>) = save<Unit>({}) {
        val records = ids.mapNotNull { get(FOOD_ENTRY, it) }
        records.forEach { delete(FOOD_ENTRY, it.id) }
        Unit to LastChange("Took back ${records.map { it.data }.summary()}") {
            records.forEach { if (get(FOOD_ENTRY, it.id) == null) undoDelete(FOOD_ENTRY, it) }
        }
    }

    /** A `null` [status] is an ordinary day. */
    fun mark(day: LocalDate, status: NutritionDay.Status?) = save<Unit>({}) {
        if (status == null) clear(NUTRITION_DAY, day) else set(NUTRITION_DAY, NutritionDay(day, status))
        Unit to null
    }

    fun undo() {
        val revert = lastChange?.revert ?: return
        save<Unit>({}) {
            revert()
            Unit to null
        }
    }

    fun forget(change: LastChange) {
        if (lastChange === change) lastChange = null
    }

    /**
     * What logging [entry] again should save. When its food can still be found, that is the food as it is now, so
     * a corrected recipe is used from then on. Otherwise it is a copy of the entry.
     */
    suspend fun current(entry: FoodEntry): FoodEntry {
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

    private fun <T> save(then: (T) -> Unit, block: Editor.() -> Pair<T, LastChange?>) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { store.edit(block) }
            busy = false
            lastChange = result.fold({ it.second }, { LastChange("That didn't save. Nothing was changed.", revert = null) })
            result.onSuccess { then(it.first) }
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

private fun List<FoodEntry>.summary() = singleOrNull()?.name ?: "$size foods"
