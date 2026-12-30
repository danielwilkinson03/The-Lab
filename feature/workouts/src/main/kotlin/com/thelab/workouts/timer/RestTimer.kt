package com.thelab.workouts.timer

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.thelab.core.Background
import com.thelab.core.FeaturePart
import com.thelab.core.FeatureVisibility
import com.thelab.core.OnePerApp
import com.thelab.core.Voice
import com.thelab.core.data.LabStore
import com.thelab.core.openAppAt
import com.thelab.workouts.R
import com.thelab.workouts.WorkoutsFeature
import com.thelab.workouts.session.WorkoutLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

val REST_TIMER_PART = FeaturePart("workouts.rest_timer", "Rest timer", "Counts down between sets, also on the lock screen.")

/** Opens the workout that a notification is about. */
internal const val WORKOUT_LINK = "the-lab:workouts/"

/** For the countdown, which must never make a sound. */
internal const val QUIET = "rest_countdown"

/** For the end of a rest. The owner can change its sound in Android's settings. Never rename either one: that undoes it. */
internal const val LOUD = "rest_over"

internal const val COUNTDOWN_ID = 1
internal const val READY_ID = 2

/** How long the next set stays on the lock screen, for a workout that was never finished. */
private const val FORGOTTEN_MS = 30 * 60_000L

/**
 * The rest timer outside the app. It follows what is saved, so a set counts wherever it was ticked. Android itself
 * counts down on the lock screen, and an alarm ends the rest. Neither needs the app to be open or the screen on.
 */
class RestTimer private constructor(private val app: Context) {
    private val oneAtATime = Mutex()
    private val saved = app.getSharedPreferences("rest_timer", Context.MODE_PRIVATE)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val alarms = app.getSystemService(AlarmManager::class.java)

    /** What the owner did to the latest rest. Only worth keeping until the next one, so it is not part of the history. */
    internal val change: StateFlow<RestChange?> get() = changes
    private val changes = MutableStateFlow(
        saved.getString("rest", null)?.let { RestChange(it, saved.getLong("ends_at", 0).takeIf { ms -> ms > 0 }?.let(Instant::ofEpochMilli)) },
    )

    /** Call when the app starts. */
    fun keepUpToDate() {
        // Made before any screen, because the notification's button needs it on another thread. See UsualMealAsks.
        WorkoutLog.of(app)
        Background.of(app).launch { merge(LabStore.of(app).everySave, FeatureVisibility.changes(app)).conflate().collect { update() } }
    }

    internal suspend fun change(change: RestChange, now: Instant = Instant.now()) {
        saved.edit().putString("rest", change.restId).putLong("ends_at", change.endsAt?.toEpochMilli() ?: 0).apply()
        changes.value = change
        update(now)
    }

    /** Adds time, from now when the rest was already over. */
    internal suspend fun addTime(rest: Rest, now: Instant = Instant.now()) =
        change(RestChange(rest.id, maxOf(rest.endsAt ?: now, now).plusSeconds(MORE_S)), now)

    internal suspend fun skip(rest: Rest, now: Instant = Instant.now()) = change(RestChange(rest.id, null), now)

    /** Goes back to the usual length, after the owner picked another one. */
    internal suspend fun forgetChange() {
        saved.edit().clear().apply()
        changes.value = null
        update()
    }

    internal suspend fun current(): Rest? = try {
        if (FeatureVisibility.load(app).run { isShown(WorkoutsFeature.id) && isShown(REST_TIMER_PART.id) }) LabStore.of(app).read { currentRest(change.value) } else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) { // Unreadable data. The workout screen says so.
        null
    }

    /**
     * Makes the notification and the alarm fit what is saved.
     *
     * @param endedRest the rest whose alarm just went off. Only that makes a sound, so no save can cause a second one.
     */
    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is always granted, which this check doesn't know.
    internal suspend fun update(now: Instant = Instant.now(), endedRest: String? = null) = oneAtATime.withLock {
        val rest = current()
        if (rest == null) {
            alarms.cancel(alarm(null))
            notifications.cancel(COUNTDOWN_ID)
            notifications.cancel(READY_ID)
        } else if (!rest.isOver(now)) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, rest.endsAt!!.toEpochMilli(), alarm(rest))
            notifications.cancel(READY_ID)
            post(COUNTDOWN_ID, countdown(rest))
        } else {
            val loud = endedRest == rest.id && rest.endsAt != null
            val shown = notifications.activeNotifications.firstOrNull { it.id == READY_ID }?.notification
            // The alarm often starts the app, which then looks at everything saved as well. If that made the notification
            // a quiet one, Android would cut off the sound that is just playing.
            val rang = shown?.channelId == LOUD && shown.extras.getString(RestReceiver.REST) == rest.id
            // Otherwise the owner swiped it away, or it is about to be posted by the alarm.
            val wanted = loud || rest.endsAt == null || shown != null
            if (rest.endsAt == null) alarms.cancel(alarm(null))
            if (wanted) post(READY_ID, ready(rest, loud || rang, rang))
            notifications.cancel(COUNTDOWN_ID)
        }
    }

    // Does nothing until the owner allows notifications, which the workout screen asks for.
    @SuppressLint("MissingPermission")
    private fun post(id: Int, notification: Notification) {
        notifications.createNotificationChannels(listOf(
            // Not a low importance, which Android can hide from the lock screen.
            NotificationChannel(QUIET, "Rest countdown", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
            NotificationChannel(LOUD, "Rest over", NotificationManager.IMPORTANCE_HIGH).apply {
                vibrationPattern = longArrayOf(0, 400, 200, 400)
                setShowBadge(false)
            },
        ))
        notifications.notify(id, notification)
    }

    private fun countdown(rest: Rest) = notification(rest, QUIET, "Next: ${rest.next.exercise.name}", "Rest") {
        setWhen(rest.endsAt!!.toEpochMilli())
        setShowWhen(true)
        setUsesChronometer(true)
        setChronometerCountDown(true)
    }.apply {
        addAction(action("+$MORE_S s", RestReceiver.MORE, rest))
        addAction(action("Skip rest", RestReceiver.SKIP, rest))
    }.build()

    /** @param rang whether it made its sound already. It never does twice. */
    private fun ready(rest: Rest, loud: Boolean, rang: Boolean): Notification {
        val title = if (loud) "${Voice.of(app).restOver()}: ${rest.next.exercise.name}" else "Next: ${rest.next.exercise.name}"
        return notification(rest, if (loud) LOUD else QUIET, title, null) { setShowWhen(false) }
            .setTimeoutAfter(FORGOTTEN_MS)
            .setOnlyAlertOnce(rang)
            .addExtras(Bundle().apply { putString(RestReceiver.REST, rest.id) })
            // Without its numbers a set can only be done in the app.
            .apply { if (rest.canTick) addAction(action("Log set", RestReceiver.LOG, rest)) }
            .build()
    }

    /** Shows the exercise and its numbers only if the owner lets the lock screen show private content. */
    private fun notification(rest: Rest, channel: String, title: String, about: String?, time: Notification.Builder.() -> Unit): Notification.Builder {
        fun base() = Notification.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_timer)
            .setCategory(Notification.CATEGORY_STOPWATCH)
            .setOngoing(true)
            .setContentIntent(openAppAt(app, WORKOUT_LINK + rest.workoutId))
            .apply(time)
        return base()
            .setContentTitle(title)
            .setContentText(rest.nextText())
            .setSubText(about)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(if (about == null) "Next set" else "Rest").build())
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) stayOnTop() }
    }

    /** A Live Update: first on the lock screen, with the countdown next to the clock while the phone is in use. */
    @SuppressLint("NewApi")
    private fun Notification.Builder.stayOnTop() {
        extras.putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true)
    }

    private fun action(label: String, action: String, rest: Rest) =
        Notification.Action.Builder(null, label, intent(action, rest)).build()

    private fun alarm(rest: Rest?) = intent(RestReceiver.OVER, rest)

    /** The rest it belongs to goes along, so that a late tap or alarm can't touch the next one. */
    private fun intent(action: String, rest: Rest?): PendingIntent = PendingIntent.getBroadcast(
        app, 0,
        Intent(app, RestReceiver::class.java).setAction(action)
            .putExtra(RestReceiver.REST, rest?.id).putExtra(RestReceiver.WORKOUT, rest?.workoutId).putExtra(RestReceiver.SET, rest?.nextSet?.id)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        /** What one tap adds to a rest. */
        internal const val MORE_S = 30L

        private val one = OnePerApp { RestTimer(it) }

        fun of(context: Context): RestTimer = one.of(context)
    }
}

/** Short, so that the exercise fits behind it. */
private fun Voice.restOver() = when (this) {
    Voice.PLAIN -> "Rest over"
    Voice.HYPE -> "GO TIME"
    Voice.SERGEANT -> "On your feet"
    Voice.SCIENTIST -> "Recovery complete"
}

/** Gets the alarm at the end of a rest, and the taps on the notification's buttons. */
class RestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        Background.of(context).launch {
            try {
                handle(context.applicationContext, intent)
            } finally {
                pending?.finish()
            }
        }
    }

    internal suspend fun handle(app: Context, intent: Intent, now: Instant = Instant.now()) {
        val timer = RestTimer.of(app)
        val rest = timer.current()?.takeIf { it.id == intent.getStringExtra(REST) }
        when (intent.action) {
            // Half a second, in case the phone's clock was set back a little since.
            OVER -> return timer.update(now.plusMillis(500), endedRest = rest?.id)
            MORE -> if (rest != null) timer.addTime(rest, now)
            SKIP -> if (rest != null) timer.skip(rest, now)
            LOG -> if (rest != null) WorkoutLog.of(app).tick(intent.getStringExtra(WORKOUT)!!, intent.getStringExtra(SET)!!).join()
        }
        // Also after a tap that came too late, so that the notification shows how things are now.
        timer.update(now)
    }

    internal companion object {
        const val OVER = "com.thelab.workouts.REST_OVER"
        const val MORE = "com.thelab.workouts.REST_MORE"
        const val SKIP = "com.thelab.workouts.REST_SKIP"
        const val LOG = "com.thelab.workouts.LOG_SET"
        const val REST = "rest"
        const val WORKOUT = "workout"
        const val SET = "set"
    }
}
