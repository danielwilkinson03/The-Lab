package com.thelab.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteOpenHelper

/** Goes up whenever saved data changes shape, tables or records. docs/SAVED_DATA.md has the steps. */
internal const val DATA_VERSION = 27

/** The file on the phone. Its name must never change. */
private const val FILE = "the-lab.db"

internal class LabDatabase(private val context: Context) : SQLiteOpenHelper(context, FILE, DATA_VERSION, SETTINGS) {
    /** Moves a damaged file out of the way, so that the next use starts a new one. Returns the way to undo that. */
    @Synchronized
    fun setAside(now: Long): () -> Unit {
        // The journal belongs to its own file, and would damage a new one. So it goes first and comes back last.
        fun move(from: String, to: String) = listOf("-journal", "").let { if (from == FILE) it else it.reversed() }.forEach { end ->
            val file = context.getDatabasePath(from + end)
            if (file.exists()) check(file.renameTo(context.getDatabasePath(to + end))) { "The damaged file could not be moved" }
        }
        val aside = "the-lab-damaged-$now.db"
        close()
        try {
            move(FILE, aside)
        } catch (e: IllegalStateException) {
            move(aside, FILE)
            throw e
        }
        return {
            synchronized(this) {
                close()
                SQLiteDatabase.deleteDatabase(context.getDatabasePath(FILE))
                move(aside, FILE)
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE records (
                kind TEXT NOT NULL,
                id TEXT NOT NULL,
                rev INTEGER NOT NULL,
                saved_at INTEGER NOT NULL,
                day TEXT,
                time INTEGER,
                json TEXT,
                PRIMARY KEY (kind, id)
            )""",
        )
        db.execSQL("CREATE INDEX records_by_day ON records (kind, day, time)")
        db.execSQL("CREATE INDEX records_by_rev ON records (rev)")
        db.execSQL("CREATE TABLE state (name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        db.setState("rev", "0")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 2 added food_id to food entries. An older entry reads as having none, so nothing has to change.
        // 3 added custom foods and recipes.
        // 4 added the kinds for lifting.
        // 5 added habits.
        // 6 added one_end to a gym's machines. An older one reads as loaded on both sides.
        // 7 added progression to exercise settings and planned exercises. An older one reads as having no rule of its own.
        // 8 added habit reminders.
        // 9 added planned food.
        // 10 added habit counts, and goal to habits. An older one reads as done with one tick.
        // 11 added the choices for what the app does by itself, and the changes it made.
        // 12 added workouts planned for one day.
        // 13 added goals for weekly sets.
        // 14 added goal to exercise settings. An older one reads as having no goal.
        // 15 added lighter weeks. New kinds need no steps.
        // 16 added what a gym doesn't have. An older one reads as not saying.
        // 17 added easier to workouts. An older one reads as a normal workout.
        // 18 added what a day has more or less than its targets, for a big day.
        // 19 added moved_from and note to workouts for one day, plan_id to planned exercises, and planned_id to workouts. Older ones have none.
        // 20 added extra_sets to goals for weekly sets. An older one reads as having none.
        // 21 added easing back in.
        // 22 added pauses for when life gets in the way.
        // 23 added restaurant menus.
        // 24 added cardio to exercises, and incline_tenths and level_tenths to sets. An older one reads as not saying.
        // 25 added experiments.
        // 26 added how the owner felt before training.
        // 27 added water.
        check(oldVersion in 1..<newVersion) { "No steps to bring saved data from version $oldVersion to $newVersion" }
    }

    private companion object {
        val SETTINGS: SQLiteDatabase.OpenParams = SQLiteDatabase.OpenParams.Builder()
            // Wait until each save has really reached the phone's storage, so a dead battery can't undo it.
            .setJournalMode(SQLiteDatabase.JOURNAL_MODE_TRUNCATE)
            .setSynchronousMode(SQLiteDatabase.SYNC_MODE_FULL)
            // Android's own answer to a damaged file is to delete it. Keep it, because most of it can be rescued.
            .setErrorHandler { throw SQLiteDatabaseCorruptException("The saved data is damaged. Nothing was deleted.") }
            .build()
    }
}
