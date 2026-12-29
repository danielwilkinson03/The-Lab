package com.thelab.app

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.thelab.core.Background
import com.thelab.core.FeaturePart
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.LabStore
import com.thelab.core.data.WeekReview
import com.thelab.core.data.preferences
import com.thelab.core.data.weekReview
import com.thelab.core.data.weekStart
import com.thelab.core.openAppAt
import com.thelab.core.ui.ASK_CLAUDE_PART
import com.thelab.weight.changeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Opens the weekly review. */
internal const val REVIEW_LINK = "the-lab:review"

/** Opens it with the request to Claude ready to share. */
internal const val COACHING_LINK = "the-lab:review-with-claude"

/** The owner can change how it sounds in Android's settings. Never rename it: that undoes their choice. */
internal const val WEEK_READY_CHANNEL = "week_ready"

internal const val WEEK_READY_ID = 30

/** Belongs to [WEEKLY_REVIEW_PART], and does nothing while that is hidden. */
val WEEK_READY_PART = FeaturePart("review.ready", "Tell me when my week is ready", "A notification at 9 on the first morning of each week")

/** The first estimate of calories burned that has seen the whole week is there by morning. */
private val MORNING = LocalTime.of(9, 0)

/** Days into the new week that the news is still worth showing, such as after the phone was off. */
private const val DAYS_SHOWN = 3L

/** Weeks closer together than this are one week whose first day was changed in Settings. */
private const val DAYS_APART = 4L

/** When to look again after the saved data couldn't be read. */
private val RETRY = Duration.ofHours(1)

/** Tells the owner once a week that last week can be looked back on. It works without the connection to Claude. */
internal object WeekReady {
    private val oneAtATime = Mutex()

    /** Call when the app starts. Looks again after each save and when something is hidden or shown. */
    fun keepUpToDate(app: Context) {
        Background.of(app).launch { merge(LabStore.of(app).everySave, FeatureVisibility.changes(app)).conflate().collect { update(app) } }
    }

    /** Shows the news if it is due, and sets the alarm for the next time. It is safe to run at any time. */
    suspend fun update(app: Context, now: ZonedDateTime = ZonedDateTime.now()) = oneAtATime.withLock {
        val saved = settings(app)
        val visibility = FeatureVisibility.load(app)
        if (!visibility.isShown(WEEKLY_REVIEW_PART.id) || !visibility.isShown(WEEK_READY_PART.id)) {
            notifications(app).cancel(WEEK_READY_ID)
            setAlarm(app, null)
            // Switched on again halfway through a week, it waits for the next one.
            saved.edit().clear().apply()
            return@withLock
        }
        try {
            val today = now.toLocalDate()
            val store = LabStore.of(app)
            val week = today.weekStart(store.read { preferences() }.weekStartsOn)
            val ready = week.atTime(MORNING).atZone(now.zone)
            // A date from the future comes from a clock that was wrong.
            val told = saved.getString(TOLD, null)?.let(LocalDate::parse)?.takeIf { it <= today }
                ?: if (now < ready) week.minusWeeks(1) else week
            val isNew = ChronoUnit.DAYS.between(told, week) >= DAYS_APART
            if (now >= ready && isNew && today < week.plusDays(DAYS_SHOWN)) {
                val (review, checkIn, words) = store.read {
                    val review = weekReview(today, 1)
                    val checkIn = checkIn(review, now.toOffsetDateTime(), app, visibility)
                    Triple(review, checkIn, weekWords(review, checkIn, Shown(visibility)).inVoice(Voice.of(app), review.turn()))
                }
                show(app, review, checkIn, words, visibility, now, until = week.plusDays(DAYS_SHOWN).atStartOfDay(now.zone))
            }
            // Only now, so that a phone that dies in between tells it twice rather than never.
            saved.edit().putString(TOLD, (if (now >= ready && isNew) week else told).toString()).apply()
            setAlarm(app, if (now < ready) ready else week.plusWeeks(1).atTime(MORNING).atZone(now.zone))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Unreadable data. The app says so.
            setAlarm(app, now + RETRY)
        }
    }

    /** Once the owner has looked at last week, there is nothing left to tell about it. */
    suspend fun seen(app: Context, lastWeek: WeekReview) = oneAtATime.withLock {
        settings(app).edit().putString(TOLD, lastWeek.from.plusWeeks(1).toString()).apply()
        notifications(app).cancel(WEEK_READY_ID)
    }

    // Does nothing until the owner allows notifications, which the weekly review asks for.
    @SuppressLint("MissingPermission")
    private fun show(app: Context, review: WeekReview, checkIn: CheckIn, words: String?, visibility: FeatureVisibility, now: ZonedDateTime, until: ZonedDateTime) {
        val shown = Shown(visibility)
        val highlights = review.highlights(shown).ifEmpty { return } // Nothing to look back on.
        val weight = review.weight.trend?.change7DaysG?.takeIf { shown.weight }?.let { "Weight trend: ${review.unit.changeText(it)} over 7 days" }
        notifications(app).createNotificationChannel(
            NotificationChannel(WEEK_READY_CHANNEL, "Weekly review", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "On the first morning of each week, when the last one can be looked back on."
            },
        )
        fun base() = Notification.Builder(app, WEEK_READY_CHANNEL)
            .setSmallIcon(R.drawable.ic_review)
            .setContentTitle("Your week is ready")
            .setTimeoutAfter(Duration.between(now, until).toMillis())
            .setAutoCancel(true)
            .setContentIntent(openAppAt(app, REVIEW_LINK))
        val notification = base()
            // One line, until it is opened. A question waits for an answer, so that goes first.
            .setContentText(checkIn.summary().takeIf { checkIn.lowDays.isNotEmpty() || words == null } ?: words ?: highlights)
            .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(words, checkIn.summary(), highlights, weight).joinToString("\n")))
            // The numbers stay off a locked screen, unless the phone is set to show private notifications there.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().build())
        if (visibility.isShown(ASK_CLAUDE_PART.id)) {
            notification.addAction(Notification.Action.Builder(null, "Review with Claude", openAppAt(app, COACHING_LINK)).build())
        }
        notifications(app).notify(WEEK_READY_ID, notification.build())
    }

    /** A few minutes late is fine, so this leaves Android free to pick the moment. */
    private fun setAlarm(app: Context, next: ZonedDateTime?) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(app, 0, Intent(app, WeekReadyReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (next == null) alarms.cancel(alarm) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), alarm)
    }

    /** The first day of the newest week whose predecessor the owner was told about or has seen. */
    private const val TOLD = "told"

    private fun settings(app: Context) = app.getSharedPreferences("week_ready", Context.MODE_PRIVATE)
    private fun notifications(app: Context) = app.getSystemService(NotificationManager::class.java)
}

/** Gets the alarm, and the news that the phone restarted or its clock changed. */
class WeekReadyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        Background.of(context).launch {
            try {
                WeekReady.update(context.applicationContext)
            } finally {
                pending?.finish()
            }
        }
    }
}
