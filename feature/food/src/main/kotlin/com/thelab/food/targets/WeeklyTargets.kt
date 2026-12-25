package com.thelab.food.targets

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.thelab.core.Background
import com.thelab.core.data.LabStore
import com.thelab.core.data.Reader
import com.thelab.core.data.TARGETS
import com.thelab.core.data.TargetCheck
import com.thelab.core.data.WEEKLY_TARGETS
import com.thelab.core.data.checkTargets
import com.thelab.core.data.doItself
import com.thelab.core.data.preferences
import com.thelab.core.data.weekStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime

/** Applies the weekly calorie update by itself, when the owner has it on Do it. */
object WeeklyTargets {
    /** Call when the app starts. Looks now and after each save, such as when a gap in the food log is filled. */
    fun keepUpToDate(app: Context) {
        Background.of(app).launch { LabStore.of(app).everySave.conflate().collect { update(app) } }
    }

    /** Call when the app is opened, in case the alarm for the new week didn't go off. */
    fun look(context: Context) {
        val app = context.applicationContext
        Background.of(app).launch { update(app) }
    }

    internal suspend fun update(app: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val store = LabStore.of(app)
        val today = now.toLocalDate()
        try {
            val (isDue, nextWeek) = store.read { (due(today) != null) to today.weekStart(preferences().weekStartsOn).plusWeeks(1) }
            lookAgain(app, nextWeek, now)
            // An edit counts as a save even if it changes nothing, and each save leads back here.
            if (!isDue) return
            store.edit {
                val update = due(today) ?: return@edit
                doItself(WEEKLY_TARGETS, update.title(), update.reason(), now.toOffsetDateTime()) { addVersion(TARGETS, update.new) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Nothing was changed. The Targets page still offers the update, and the next look tries again.
        }
    }

    private fun Reader.due(today: LocalDate): TargetCheck.Update? =
        (checkTargets(today, preferences().weekStartsOn) as? TargetCheck.Update)?.takeIf { it.waits == null }

    /** Right after midnight, so that breakfast already goes by the new targets. Doesn't wake the phone. */
    private fun lookAgain(app: Context, day: LocalDate, now: ZonedDateTime) {
        val intent = PendingIntent.getBroadcast(app, 0, Intent(app, NewWeekReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        app.getSystemService(AlarmManager::class.java)
            .setWindow(AlarmManager.RTC, day.atStartOfDay(now.zone).toInstant().toEpochMilli(), 10 * 60_000L, intent)
    }
}

/** Gets the alarm for the first day of the week. */
class NewWeekReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        Background.of(context).launch {
            try {
                WeeklyTargets.update(context.applicationContext)
            } finally {
                pending?.finish()
            }
        }
    }
}
