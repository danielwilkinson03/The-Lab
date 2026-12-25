package com.thelab.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteOpenHelper

/** Goes up whenever saved data changes shape, tables or records. docs/SAVED_DATA.md has the steps. */
internal const val DATA_VERSION = 10

/** The file on the phone. Its name must never change. */
internal class LabDatabase(context: Context) : SQLiteOpenHelper(context, "the-lab.db", DATA_VERSION, SETTINGS) {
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
        // 9 added planned food. New kinds need no steps.
        // 10 added habit counts, and goal to habits. An older one reads as done with one tick.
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
