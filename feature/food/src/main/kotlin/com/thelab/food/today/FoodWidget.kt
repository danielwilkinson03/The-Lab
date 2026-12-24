package com.thelab.food.today

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thelab.core.FeatureVisibility
import com.thelab.core.data.DayStatus
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrient
import com.thelab.core.openAppAt
import com.thelab.core.ui.LabCard
import com.thelab.core.ui.LabHint
import com.thelab.core.ui.LabSecondaryButton
import com.thelab.food.FoodFeature
import com.thelab.food.R
import com.thelab.food.targets.TARGETS_PART
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

internal const val FOOD_LINK = "the-lab:food"
internal const val ADD_FOOD_LINK = "the-lab:food/add"

private const val NEW_DAY = "com.thelab.food.NEW_DAY"
private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * What is left to eat today, on the Home Screen. Never rename or move this class: Android would remove the widget
 * from the owner's Home Screen.
 */
class FoodWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE, NEW_DAY, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                val pending: PendingResult? = goAsync()
                scope.launch {
                    try {
                        FoodWidgets.draw(context.applicationContext)
                    } finally {
                        pending?.finish()
                    }
                }
            }
        }
    }
}

object FoodWidgets {
    private val oneAtATime = Mutex()

    /** Call when the app starts. Draws every widget now, after each save and when something is hidden or shown. */
    fun keepUpToDate(app: Context) {
        scope.launch { merge(LabStore.of(app).everySave, FeatureVisibility.changes(app)).conflate().collect { draw(app) } }
    }

    /** One at a time, so that an older number never lands on top of a newer one. */
    internal suspend fun draw(app: Context, now: ZonedDateTime = ZonedDateTime.now()) = oneAtATime.withLock {
        val manager: AppWidgetManager = AppWidgetManager.getInstance(app) ?: return@withLock
        val widgets = manager.getAppWidgetIds(ComponentName(app, FoodWidget::class.java))
        if (widgets.isEmpty()) return@withLock
        // First, so that trouble with drawing can't leave yesterday's numbers there for good.
        drawAgainAtMidnight(app, now)
        // Android picks the largest one that fits.
        manager.updateAppWidget(widgets, RemoteViews(views(app, now)))
    }

    /** What to show, by the least room it needs in dp. */
    internal suspend fun views(app: Context, now: ZonedDateTime): Map<SizeF, RemoteViews> {
        val visibility = FeatureVisibility.load(app)
        if (!visibility.isShown(FoodFeature.id)) return message(app, R.string.food_widget_hidden)
        val day = try {
            LabStore.of(app).read { dayFood(now.toLocalDate()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return message(app, R.string.food_widget_unreadable)
        }
        val shown = if (visibility.isShown(TARGETS_PART.id)) day else day.copy(targets = null)
        // Larger text needs more room, so it gets the next smaller one sooner.
        val scale = maxOf(1f, app.resources.configuration.fontScale)
        return mapOf(
            SizeF(110f, 110f) to numbers(app, R.layout.food_widget_small, shown, emptySet()),
            SizeF(110f, 160f * scale) to numbers(app, R.layout.food_widget_small, shown, setOf(Nutrient.PROTEIN)),
            SizeF(330f * scale, 110f * scale) to numbers(app, R.layout.food_widget_wide, shown, setOf(Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT)),
        )
    }

    private fun message(app: Context, text: Int) = mapOf(
        SizeF(110f, 110f) to RemoteViews(app.packageName, R.layout.food_widget_message).apply {
            setTextViewText(R.id.message, app.getString(text))
            setOnClickPendingIntent(android.R.id.background, openAppAt(app, FOOD_LINK))
        },
    )

    private fun numbers(app: Context, layout: Int, day: DayFood, macros: Set<Nutrient>) = RemoteViews(app.packageName, layout).apply {
        val lines = day.left()
        val calories = lines.first()
        setTextViewText(R.id.calories, "1" + calories.short)
        setTextViewText(R.id.calories_meaning, calories.meaning)
        setBar(R.id.calories_bar, calories)
        setTextViewText(
            R.id.status,
            when {
                day.food.status == DayStatus.MISSING -> "Nothing logged yet"
                day.food.status == DayStatus.FASTED -> "Fasted"
                else -> calories.eatenText?.removeSuffix(" kcal eaten")?.let { "Ate $it" } ?: "today"
            },
        )
        // Only the small layout has room for leaving it out.
        setViewVisibility(R.id.protein_part, if (Nutrient.PROTEIN in macros) View.VISIBLE else View.GONE)
        for (line in lines) {
            if (line.nutrient !in macros) continue
            val (text, bar) = when (line.nutrient) {
                Nutrient.PROTEIN -> R.id.protein to R.id.protein_bar
                Nutrient.CARBS -> R.id.carbs to R.id.carbs_bar
                else -> R.id.fat to R.id.fat_bar
            }
            setTextViewText(text, if (line.number == null) line.short else "${line.short} ${line.meaning}")
            setBar(bar, line)
        }
        setOnClickPendingIntent(android.R.id.background, openAppAt(app, FOOD_LINK))
        setOnClickPendingIntent(R.id.add, openAppAt(app, ADD_FOOD_LINK))
    }

    /** Without a target there is nothing to fill. */
    private fun RemoteViews.setBar(bar: Int, line: Left) {
        setViewVisibility(bar, if (line.left == null) View.GONE else View.VISIBLE)
        setProgressBar(bar, FULL, (line.share * FULL).toInt(), false)
    }

    /** Doesn't wake the phone: if it's asleep at midnight, this happens as soon as it wakes up. */
    private fun drawAgainAtMidnight(app: Context, now: ZonedDateTime) {
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val intent = Intent(app, FoodWidget::class.java).setAction(NEW_DAY)
        app.getSystemService(AlarmManager::class.java)
            .setWindow(AlarmManager.RTC, midnight, 10 * 60_000L, PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }

    private const val FULL = 1000
}

/** For Settings: adds the widget without searching for it in the phone's own list. */
@Composable
fun FoodWidgetCard() {
    val context = LocalContext.current
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context) ?: return
    if (!manager.isRequestPinAppWidgetSupported) return
    LabCard(title = "Home Screen widget") {
        LabHint("Shows what you have left to eat today, with a button to add food.")
        LabSecondaryButton(
            "Add the widget",
            onClick = { manager.requestPinAppWidget(ComponentName(context, FoodWidget::class.java), null, null) },
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
