# Saved data

How the app keeps what the owner logs. Read this before saving, reading or changing any of it. The code is in `core/src/main/kotlin/com/thelab/core/data/`. Units, limits and rounding are in `docs/SYNC_FORMAT.md`.

## How it works
One file on the phone holds a table of records. Each record has a kind (such as `food_entry`), a permanent id, a change number (`rev`), the time it was saved and its data as JSON. Every kind shares the table, so backup, restore and sync cover a new kind without extra work.

`LabStore.of(context)` is the only way in, for screens, widgets and sync alike.

```kotlin
val store = LabStore.of(context)
store.edit { add(WEIGH_IN, WeighIn(day, at, weightG = 80_150)) }   // saves everything in the block, or nothing
store.read { foodDays(from, to) }                                 // everything read in one block belongs together
store.watch { inForce(TARGETS, today)?.data }                     // a Flow that updates after every save
```

- Use the shared sums in `Summaries.kt` and the rounding in `Numbers.kt`, never a screen's own. Tests check them against the relay's answers. Add a sum there when a second screen or Claude needs it.
- Keep the record returned by `get` or `all` before deleting it, and offer Undo with `undoDelete`.
- In a screen, read with `rememberSaved { ... }` from `core/ui`. It updates after every save, and shows damaged data as unreadable instead of closing the app.
- If a screen needs a view model, make it with `viewModel { MyModel(LabStore.of(app)) }`, where `app` is `LocalContext.current.applicationContext`. Don't use `AndroidViewModel`: in tests it keeps the previous test's app, and with it that test's data.
- Dates are the phone's: pass `LocalDate.now()` in, so tests can choose the day. In a screen, use `rememberToday()`.
- A widget has no screen to update it. Redraw it on every `everySave` and at midnight, as `FoodWidgets` does.
- Never save `WEIGHT_TREND_DAY` yourself. Every `edit` that touches a weigh-in, a restore included, brings the trend up to date in the same save (`Editor.finish`).
- The same goes for `EXPENDITURE_DAY`, the calories burned: every `edit` that touches food, day marks, weigh-ins or goals brings it up to date.
- Start a phase with `startPhase`, which saves the goal, its targets and its lifting program together, and drop or move a planned one with `cancelPhase` or `replaces`, which take all three along. `season` (`Season.kt`) gives the whole cycle with the weights to expect. `checkTargets` gives the weekly update and saves nothing. `WeeklyTargets` in `feature/food` applies it by itself on the first day of the week, unless its `waits` says that it needs a yes.
- Food planned ahead is a `PLANNED_FOOD`: a `FoodEntry` under another kind, so nothing that adds up what was eaten can count it. Logging one adds a `FOOD_ENTRY` and deletes the plan in the same save. Never save a `FOOD_ENTRY` for something that wasn't eaten yet.
- For what to eat on a day, ask `dayTargets` (`DayTargets.kt`), never the saved targets themselves. It picks the training or rest day targets when there are any, what holds the weight on a day in a pause, and adds what is saved for a big day either way.
- A big day is a `TARGET_SHIFT` on each day of its week that differs, and the shifts add up to 0 (`BigDay.kt`). Plan one with `withBigDay` and `saveShifts`, which leave past days alone.
- Water is a `WATER_ENTRY` for each drink, `WATER_GOAL` and `WATER_SETTINGS` (`Water.kt`), in thousandths of a milliliter. Read it with `waterDays` and `waterSettings`, change it through `FoodLog`, and compare it with the goal by `leftIn`, never by the saved numbers: each cup in ounces was rounded a little. It stays on the phone, because the relay doesn't know these kinds. Drinks in the food log don't count as water, so nothing is counted twice.
- Whether everything is on hold comes from `lifePause()`, or `lifePauses()` for past days (`LifePauses.kt`). Turn it on with `startLifePause` and off with `endLifePause`. A `LIFE_PAUSE` is all that is saved: habits, targets and the program work out from it what they do, so nothing else is changed and nothing has to be brought back. Ask it in anything new that plans, reminds, or counts a day as missed.
- Anything the app changes by itself goes through `doItself` or `doWhenAsked`, never a plain `edit`. See `docs/AUTOMATIONS.md`.
- `preferences()` gives the saved units, or the usual ones for the phone's region until the owner has chosen.

- A `NUTRITION_DAY` marked `complete` counts like a day without a mark. It says that the owner was asked about a low day and that everything is logged.

## The five types of kind
| Type | For | What it allows |
|---|---|---|
| `EntryKind` | Food entries, planned food, water, weigh-ins, custom foods, recipes, workouts, gyms, lighter weeks, coming back after time off, pauses, experiments | Add, change, delete, undo |
| `DayKind` | One per day: trend, calories burned, a shift for a big day, a day marked partial or fasted, how the owner felt before training | Set, clear |
| `KeyedKind` | One per thing with an id of its own: exercises, settings per exercise, restaurant menus, and habit check-offs and amounts (habit id plus day) | Set, clear |
| `VersionedKind` | Goals, targets, programs, habits, the water goal | Add a version from a date, or cancel one that hasn't started. Never change one |
| `SingleKind` | Preferences, the water unit and cups | Set |

- A planned bulk and cut cycle is several `GOAL` versions with later dates. Switching phase today is one more version from today.
- An import uses `addOnce` with an id worked out from the source, such as a hash of the row. Importing twice then adds nothing, and entries land by their own date.
- Claude's proposals go through `Proposals.kt`: `approve` saves the change and the answer in one `edit`. A new type of proposal is added there and in `relay/src/proposals.ts`.

## Adding a kind or changing a field
1. Write the class and its `Kind` in `Kinds.kt`, `WorkoutKinds.kt` for lifting or `HabitKinds.kt` for habits. Everything Claude, Today or the weekly review reads belongs there, not in a feature.
2. Raise `DATA_VERSION` in `LabDatabase.kt`, once per pull request. This also stops an older app from misreading a newer backup.
3. In `onUpgrade`, bring old records to the new shape. A new kind, or a new field with a default, needs no steps, but the version must still be accepted. Anything else must change the saved JSON, both there and in `readBackup`, because old backups must keep working. A waiting `proposal` holds a `food_entry`, the foods of a `meal` or a `recipe` in its `change`, so bring those along too. An `automatic_change` holds copies of records in `touched`: the same goes for those.
4. Add `core/src/test/resources/saved-data/version-N.sql` with made-up data that has every kind, and add the kind to `KINDS` in `TestData.kt`. Never edit an older file.
5. Run `:core:testDebugUnitTest`. `OlderVersionsTest` fails if a step was missed.

Once a kind or field has been released, never rename it, change its unit or reuse its name.

If two branches raise `DATA_VERSION` to the same number, the second to merge takes the next one.

## Sync
`changes(afterRev, throughRev)` gives the records to send, in the relay's order. Send only the kinds and fields in `docs/SYNC_FORMAT.md`: the app may save more than the relay accepts, and `proposal` never goes that way. `claude/` does this: a new field or kind stays on the phone until it is added to `Outgoing.kt`, after the relay knows it. Restored records get new change numbers, so a normal sync sends them too.

## Backup
The counts it shows leave out the app's own estimates (`ESTIMATES` in `Kinds.kt`), because the owner never logged those.

The app saves a backup by itself, and Settings has Save one now, Restore and Save to a file. A backup is one compressed text file with every record and a checksum. It is not encrypted, and the screen says so.

- A save counts only after the file was read back and matched.
- A restore checks the whole file first, then adds what is missing. Where both sides have a record, the one saved last stays. It never removes anything that was only on the phone, and asks before bringing back what was deleted since.
- If the saved data can't be read at all, a restore offers to replace it (`replaceUnreadable`). The damaged file is renamed to `the-lab-damaged-….db`, never deleted, and comes back if the restore fails. Call `ClaudeSync.startOver` after it, because the change numbers go back too.
- Hidden tabs, what is on Today, the app's voice and other display choices are not in the backup.
- Android's cloud backup stays off for this app, so files the owner saves elsewhere are the only copy outside the phone. When the app is deleted, Android offers to keep its data (`hasFragileUserData`).

### Automatic backups
`AutoBackup.kt` in `app` decides when, and `PhoneCopies.kt` in `core/data` keeps the files, in the app's own storage where no other app can read them.

- Android runs `BackupJob` every six hours, and it saves only if something changed. Opening the app catches up if the last copy is over a day old.
- The last copy of each day is kept, for the 14 newest days with one. Old ones go only after the new one was read back and matched, and never if they hold more records than the new one.
- Order comes from the number in a file's name, never its date: the clock can be wrong.
- A failure shows on Today and in Settings until a save works. From the second in a row there is also a notification, once a day at most.
- Copies on the phone don't count as saved elsewhere: `backupStatus(automatic = true)` and `backupStatus()` are separate.
- There is no switch to turn it off, on purpose.
- To add another place, such as the owner's cloud storage, give it what `PhoneCopies` has: list, open, add and remove old ones. Sending backups anywhere needs the owner's OK first (`docs/SECURITY.md`).

## Bringing over MacroFactor history
Settings > MacroFactor history reads MacroFactor's export files (`app/.../macrofactor/`), shows what it found, and saves only after a yes. `ImportPlan.kt` has the rules:

- **MacroFactor doesn't publish its columns.** `Column` in `Values.kt` lists the names that are recognized. A row that can't be read is shown to the owner, never guessed. Sheets with plans, targets or estimates are left out.
- **Ids start with `mf-`** and come from the row itself: day, time and name for a food, the day for a weigh-in, day and name for a workout. Never change how they are made, or importing again would add everything twice.
- **The owner's own log goes first.** A day with food logged in The Lab gets no food from MacroFactor. Weigh-ins and workouts work the same way, each on their own.
- A day with only a daily total gets one entry for it, which goes away once that day's separate foods are imported.
- Days marked as partly logged in MacroFactor get that mark here too, on days whose food all came from there.
- Something the owner deleted after importing comes back only when asked. "Remove what was imported" deletes every `mf-` record and nothing else.
- An export has no start time for a workout, so it starts at noon. A weigh-in gets noon too. Everywhere in the app, exactly noon means that the time is unknown (`Workout.startTime`), so nothing learns a usual time from it. Its sets are spread over its length. Without a length it ends when it starts, and screens then leave the length out (`Workout.lengthText`).
- A guessed exercise name is shown to check, and MacroFactor's own name stays in the note.
- An exercise the owner made in MacroFactor is added to the exercise list when a workout needs it (`mf-custom-`). It stays there when the import is removed.
- MacroFactor adds up both hands (two 50 lb dumbbells are 100), and the app saves one. `isForBothHands` says which exercises are cut in half, and the owner can change that before importing.
- A machine's own weight (`Exercise Base Weight`) is left out, as everywhere in the app until the owner gives the machine one. So is a food's serving weight, which is often made up.
- A left and a right set that are the same become one set, as MacroFactor counts them. If they differ, both stay.
- Real exports are personal. Tests use `MadeUpExport.kt`.
