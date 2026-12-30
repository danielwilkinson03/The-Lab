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
import com.thelab.core.FeatureVisibility
import com.thelab.core.Voice
import com.thelab.core.data.LabStore
import com.thelab.core.data.experiments
import com.thelab.core.openAppAt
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

/** Opens the experiments. */
internal const val EXPERIMENT_LINK = "the-lab:experiments"

/** The owner can change how it sounds in Android's settings. Never rename it: that undoes their choice. */
internal const val EXPERIMENT_CHANNEL = "experiment"

internal const val EXPERIMENT_ID = 31

private val MORNING = LocalTime.of(8, 0)

/** When to look again after the saved data couldn't be read. */
private val RETRY = Duration.ofHours(1)

/** Says each morning of an experiment which kind of day it is, and at the end that there is an answer. */
internal object ExperimentMornings {
    private val oneAtATime = Mutex()

    /** Call when the app starts. Looks again after each save and when something is hidden or shown. */
    fun keepUpToDate(app: Context) {
        Background.of(app).launch { merge(LabStore.of(app).everySave, FeatureVisibility.changes(app)).conflate().collect { update(app) } }
    }

    private class News(val title: String, val text: String)

    /** Shows today's message if it is due, takes away an old one, and sets the alarm. It is safe to run at any time. */
    suspend fun update(app: Context, now: ZonedDateTime = ZonedDateTime.now()) = oneAtATime.withLock {
        val saved = settings(app)
        val today = now.toLocalDate()
        val visibility = FeatureVisibility.load(app)
        val isShown = visibility.isShown(EXPERIMENTS_PART.id) && visibility.isShown(EXPERIMENT_MORNING_PART.id) && Shown(visibility).workouts
        val (id, current) = try {
            if (!isShown) null to null else LabStore.of(app).read { experiments().lastOrNull()?.id to experimentNow(today) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { // Unreadable data. The app says so.
            return@withLock setAlarm(app, now + RETRY)
        }
        val plan = current?.plan
        val done = current?.done
        // What the message is about. The same one never comes twice, and another one takes its place.
        val about = when {
            plan != null && plan.on(today) != null -> "$id $today ${plan.on(today)!!.with}"
            done != null -> "$id done ${done.first.weeks.size}"
            else -> null
        }
        if (about == null || saved.getString(SHOWN, null).let { it != null && it != about }) notifications(app).cancel(EXPERIMENT_ID)
        // One that starts today was just read on the page where it was started.
        val isNew = id != null && saved.getString(KNOWN, null) != id
        val due = today.atTime(MORNING).atZone(now.zone)
        val changes = saved.edit()
        if (id != null) changes.putString(KNOWN, id)
        if (about != null && now >= due && saved.getString(SHOWN, null) != about) {
            val voice = Voice.of(app)
            val news = if (done != null) News(voice.done, done.first.headline(done.second) + ".") else plan!!.textOn(today)!!.let { News(it.title, it.details + voice.cheer) }
            if (!isNew) show(app, news, now, today)
            changes.putString(SHOWN, about)
        }
        // Only now, so that a phone that dies in between tells it twice rather than never.
        changes.apply()
        // On hold there is nothing to tell. Coming back is a save, which leads here.
        val isWaiting = plan != null && (plan.on(today) != null || today < plan.experiment.day || plan.lastDay != null)
        setAlarm(app, if ((about != null || isWaiting) && now < due) due else if (isWaiting) due.plusDays(1) else null)
    }

    // Does nothing until the owner allows notifications, which starting an experiment asks for.
    @SuppressLint("MissingPermission")
    private fun show(app: Context, news: News, now: ZonedDateTime, today: LocalDate) {
        notifications(app).createNotificationChannel(
            NotificationChannel(EXPERIMENT_CHANNEL, "Experiments", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Each morning of an experiment, which kind of day it is."
            },
        )
        fun base() = Notification.Builder(app, EXPERIMENT_CHANNEL)
            .setSmallIcon(com.thelab.core.R.drawable.lab_test)
            .setContentTitle("Your experiment")
            .setTimeoutAfter(Duration.between(now, today.plusDays(1).atStartOfDay(now.zone)).toMillis())
            .setAutoCancel(true)
            .setContentIntent(openAppAt(app, EXPERIMENT_LINK))
        val notification = base()
            .setContentTitle(news.title)
            .setContentText(news.text)
            // What is tested stays off a locked screen, unless the phone is set to show private notifications there.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().build())
        notifications(app).notify(EXPERIMENT_ID, notification.build())
    }

    /** A few minutes late is fine, so this leaves Android free to pick the moment. */
    private fun setAlarm(app: Context, next: ZonedDateTime?) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(app, 0, Intent(app, ExperimentReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (next == null) alarms.cancel(alarm) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), alarm)
    }

    /** The message that was shown last. */
    private const val SHOWN = "shown"

    /** The experiment that was there the last time. */
    private const val KNOWN = "known"

    private fun settings(app: Context) = app.getSharedPreferences("experiment", Context.MODE_PRIVATE)
    private fun notifications(app: Context) = app.getSystemService(NotificationManager::class.java)
}

private val Voice.done
    get() = when (this) {
        Voice.PLAIN -> "Your experiment is done"
        Voice.HYPE -> "YOUR RESULTS ARE IN!"
        Voice.SERGEANT -> "Experiment complete. Here's the report"
        Voice.SCIENTIST -> "Data collection is complete"
    }

/** The same on both kinds of days: more cheer on one kind could change how a workout goes, and with it the answer. */
private val Voice.cheer
    get() = when (this) {
        Voice.PLAIN -> ""
        Voice.HYPE -> " Let's GO!"
        Voice.SERGEANT -> " Those are your orders."
        Voice.SCIENTIST -> " Stick to the protocol."
    }

/** Gets the alarm, and the news that the phone restarted or its clock changed. */
class ExperimentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        Background.of(context).launch {
            try {
                ExperimentMornings.update(context.applicationContext)
            } finally {
                pending?.finish()
            }
        }
    }
}
