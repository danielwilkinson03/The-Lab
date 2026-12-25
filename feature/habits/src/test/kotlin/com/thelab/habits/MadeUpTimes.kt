package com.thelab.habits

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.thelab.core.data.LabStore
import com.thelab.core.data.setHabitDone
import com.thelab.core.data.setHabitReminder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A reminder set three weeks before [today], and a tick at each of [times] on the days up to [today], as if the app was really used then. */
internal suspend fun Application.usedAt(habitId: String, reminder: String, times: List<String>, today: LocalDate) {
    val days = times.indices.map { today.minusDays(times.size - it.toLong()) }
    LabStore.of(this).edit {
        setHabitReminder(habitId, LocalTime.parse(reminder))
        for (day in days) setHabitDone(habitId, day, true)
    }
    fun ms(day: LocalDate, time: String) = day.atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    SQLiteDatabase.openDatabase(getDatabasePath("the-lab.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
        fun savedAt(ms: Long, kind: String, id: String) = db.execSQL("UPDATE records SET saved_at = ? WHERE kind = ? AND id = ?", arrayOf<Any>(ms, kind, id))
        savedAt(ms(today.minusDays(21), "12:00"), "habit_reminder", habitId)
        for ((day, time) in days.zip(times)) savedAt(ms(day, time), "habit_check", "$habitId-$day")
    }
}
