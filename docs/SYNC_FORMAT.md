# Sync format, version 1

What the phone sends to the relay (`relay/`). Read this before building saved data (F2) or the sync (C1c). The exact rules are in `relay/src/format.ts`; if the two differ, the code wins and this file needs fixing.

Covers food, weight, goals, workouts and habits. Habits travel in a way of their own, described under Habits.

## What F2 must store so this works
- **One change counter for the whole app, called `rev`.** Every save raises it by one and stamps the new value on each record it touched. Deleting counts as a change. It never goes down or repeats.
- **A permanent `id` on every record**: 8 to 64 letters, digits, `-` or `_`. A UUID fits.
- **Deleted records leave a marker** with their kind, id and new `rev`.
- **Whole numbers in small units**, so adding up gives the same answer on the phone and the relay. No decimals except `amount`.
- **`null` means unknown.** Never save 0 for a value nobody gave, such as fiber on a quick add.
- **Goals and targets are never edited in place.** A change adds a new record with its own `effective_from`.

## A record
```json
{"kind": "weigh_in", "id": "made-up-0001", "rev": 412, "deleted": false,
 "data": {"day": "2031-04-05", "at": "2031-04-05T06:45:00+02:00", "weight_g": 80150}}
{"kind": "weigh_in", "id": "made-up-0001", "rev": 413, "deleted": true}
```

- Every field below must be present. Any field not listed is refused, so nothing extra can leave the phone by accident.
- `day` is the day the app shows it under, which can differ from the date in `at` for a snack after midnight.
- `at` is local time with its offset, to the second. `Z` is refused, because it hides the local time.

| Switch | Kind | Fields |
|---|---|---|
| nutrition | `food_entry` | `day`, `at`, `name`, `brand`?, `source`, `amount`?, `unit`?, `weight_mg`?, and the nutrients |
| nutrition | `planned_food` | The same fields as `food_entry`: food for a later time, which counts as eaten only once it is logged |
| nutrition | `custom_food` | `name`, `brand`?, `serving_name`, `serving_weight_mg`?, `serving_volume_ul`?, `nutrients` of one serving |
| nutrition | `recipe` | `name`, `ingredients`, `cooked_weight_mg`?, `servings`. An ingredient has `name`, `brand`?, `source`, `amount`, `unit`, `measure`, `unit_size`, `per`, `nutrients` |
| nutrition | `water_entry` | `day`, `at`, `name`?, `volume_ul`: thousandths of a milliliter |
| nutrition | `water_goal` | `effective_from`, `volume_ul`? |
| nutrition | `water_settings` | `unit`: `fl_oz` or `ml`, `cups`: each a `name` and `volume_ul`. Only one of these records |
| nutrition | `nutrition_day` | `day`, `status`: `complete`, `partial` or `fasted` |
| nutrition | `expenditure_day` | `day`, `energy_cal`: the app's estimate of calories burned |
| weight | `weigh_in` | `day`, `at`, `weight_g` |
| weight | `weight_trend_day` | `day`, `weight_g`: the app's trend for that day |
| goals | `goal` | `effective_from`, `phase`: `bulk`, `cut` or `maintain`, `weekly_change_g`?, `goal_weight_g`? |
| goals | `targets` | `effective_from`, `every_day`, `training_day`?, `rest_day`?: each holds the nutrients |
| goals | `target_shift` | `day`, `energy_cal`: what the day has more than its targets, or less when negative. Never 0, at most one per day, from -10,000,000 to 10,000,000 |
| workouts | `workout` | `day`, `at`, `ended_at`?, `name`, `program_id`?, `routine_id`?, `gym_id`?, `easier`, `exercises`, `planned_id`?. See Lifting |
| workouts | `program` | `effective_from`, `program_id`, `name`, `order`: `next_in_line` or `weekdays`, `routines`, `cycle_weeks`, `cycle_start`?, `archived` |
| workouts | `active_program` | `effective_from`, `program_id`? |
| workouts | `lighter_week` | `day`, `last_day`: the first and last day with half the sets |
| workouts | `life_pause` | `day`, `last_day`?: the first and last day everything was on hold. No last day means it still is. The app also saves why and the calories, and never sends those |
| workouts | `planned_workout` | `day`, `name`, `program_id`?, `routine_id`?, `exercises` (planned exercises, like in a program), `moved_from`? |
| workouts | `exercise` | `name`, `main_muscle`, `other_muscles`, `equipment`, `tracking`, `cardio`? |
| workouts | `exercise_settings` | `rest_s`?, `max_g`?, `suggest`, `progression`?, `goal`?: `weight_g` and `since` |
| workouts | `set_goals` | `effective_from`, `goals`: each `muscles` and `sets`, `workouts_a_week`? |
| workouts | `ease_back` | `day`, `last_day`, `off_since`, `steps`: the days with lighter weights after time off |
| workouts | `gym` | `name`, `weight_unit`, `bars`, `plates`, `dumbbells_g`, `machines` |
| always sent | `preferences` | `weight_unit`: `kg` or `lb`, `week_starts_on`: `monday`, `sunday` or `saturday`. Only one of these records |

`?` means it can be `null`. The nutrients are `energy_cal`, `protein_mg`, `carbs_mg`, `fat_mg` and `fiber_mg`, and each can be `null`.

- **`energy_cal` is small calories: 1 kcal is 1,000.** The `_mg` fields are thousandths of a gram.
- What only the phone can use stays there: `food_id` with a `food_entry` or `planned_food`, the `barcode` of a `custom_food`, the `id` of a cup and the `extra_sets` of `set_goals`.
- The relay never adds a `planned_food` to what was eaten. Only `get_meal_plan` shows it.
- Water is apart from food, and a day compares with its goal after both are rounded to the unit shown.
- A `food_entry` carries its own copy of the nutrition for the amount eaten.
- `name`, `brand` and `unit` can be any length. The relay strips invisible characters and shortens them to 100, 60 and 30. The unit of an ingredient and a `serving_name` can have 60.
- Limits: dates from 2000 to 2099, weights above 0 and up to 1,000,000 g, other whole numbers from 0 to 100,000,000, `amount` from 0 to 1,000,000, `weekly_change_g` from -10,000 to 10,000. The app must not save anything outside them, because one refused record holds up the whole sync.
- `source` is a short code such as `usda` or `quick_add`: 1 to 30 lower case letters, digits and `_`.
- Send at most one `nutrition_day`, `expenditure_day` and `weight_trend_day` per day. No `nutrition_day` is needed for an ordinary day.
- The app works out the trend and the calories burned. The relay only passes them on, so there is one method, not two.
- Notes, photos, email and location have no field on purpose.

## Numbers
The app's screens must follow the same rules, so Claude's answers match them.

- Add up first, then round once. Exact halves round away from zero.
- Calories show as whole kcal. Macros show in grams with one decimal. Weight shows with one decimal, in kg or lb (1 lb is exactly 453.59237 g).
- A change in weight is the difference in grams, then rounded.
- A day with no entries is **missing**, unless it is marked `fasted`, which is a real zero. A `complete` mark on an empty day still means missing.
- Averages use finished days that were logged or fasted. They leave out missing days, `partial` days and today. If the phone hasn't synced today, the relay counts up to the day of the last sync instead and says so.
- With separate targets, a day uses `training_day` when at least one set was done in a workout, other than cardio, or when the program followed that day has fixed weekdays and planned something other than cardio for it, or a workout of that program was moved there or takes a routine's place. Any other day uses `rest_day`. Either one missing means `every_day`. `every_day` is the average day: the weekly update compares it with the calories burned and moves all three by the same amount. When the owner types both kinds of day, `withDays` works out `every_day` from how many of the seven are training days.
- A `target_shift` changes the calories of its one day, to save for a big day. It is added to whichever targets that day has, so a week whose shifts add up to 0 keeps its total. The app never takes a day below 1,200 kcal this way. The macros follow like in a weekly update: carbs first, protein last. The relay lists the shifts beside the targets and doesn't add them up.
- A nutrient's average uses only the days where at least one entry had a value for it.
- During a `life_pause` the app shows calories that hold the weight instead. Those aren't sent: the relay still answers with the owner's own targets, and `on_hold_since` says that they wait.
- The goal or targets in force on a day are the ones with the latest `effective_from` on or before it. If two share a date, the higher `rev` wins.

## The weight trend
The app works it out (`WeightTrend.kt`) and the relay passes it on. `make_fixture.py` does the same sums separately, and a test compares the two.

- On a day with a weigh-in, it is the average of every weigh-in so far, where each one counts 10% less for every day that has passed: the sum of weight × 0.9^days ago, divided by the sum of 0.9^days ago. Rounded to whole grams at the end.
- With several weigh-ins on a day, only the first by time counts.
- Skipped days between two weigh-ins at most 14 days apart lie on a straight line between the two trends. They still have no weigh-in, and must be shown that way. In a longer gap there is no trend.
- There is no trend after the last weigh-in or before the first.
- It only looks back, so it runs about 9 days behind a steady gain or loss. The change per week is right once that pace has lasted a few weeks.

## Calories burned
The app works it out (`Burned.kt`) and the relay passes it on. `make_fixture.py` does the same sums separately with exact fractions, and a test compares the two.

- The estimate for a day is from that morning: it uses finished days only, so food logged that day doesn't count yet.
- It looks at the 4 weeks (4 times 7 days) before that day. A week is good with food on at least 5 days and a weigh-in on at least 3. A day of food counts when it is logged or fasted, not marked `partial`, and every entry has calories.
- There is an estimate only if the latest week and at least 2 of the other 3 are good. It covers the days from the start of the oldest good week through the day before. Days without a full food log in between count as the average of the others.
- For each weigh-in (the first of its day), take the weight at 7,700 kcal per kg and subtract everything eaten before that day. Through these points goes a straight line, by least squares. How much it falls per day is the calories burned.
- If a different phase started in that time (the last one, if several), the line may make one step on the day after, because a switch moves water weight. The square of that step, times 0.56, is added to what least squares keeps small, so it can't explain away a real change.
- Rounded to whole small calories. An answer outside 800 to 10,000 kcal is not an estimate and is left out.
- It is off by about 80 kcal on average with ordinary scale readings, so screens call it an estimate.

A weekly pace shows with two decimals on the app's own screens. The relay's answers give it with one.

## Lifting
These are the app's own records from `WorkoutKinds.kt`, **without the owner's notes**. The app has a `note` on exercise settings, routines, planned exercises and workouts; `Outgoing.kt` leaves out all of them, at every level. `workouts.json` in the fixtures has each record as saved and as sent.

- The fields inside are in `format.ts`, and the limits are those of `WorkoutKinds.kt`. A field with its usual value must still be sent.
- A workout and a program carry a copy of each exercise. The relay prefers the newest name: the owner's `exercise`, then the app's list, then the copy.
- The relay reads the app's exercise list from `feature/workouts/src/main/assets/exercises.txt`, so the list isn't sent.
- `easier` is true for a workout that was made easier for a day. It is missing in workouts saved before version 17 of the saved data, which means no. The relay shows it as `made_easier`, so that Claude doesn't take the day for a step back.
- `cardio` on an exercise is false or missing in workouts saved before version 24. Then the exercise's id says it (`CARDIO_IDS` in `exercises.ts`, `CARDIO_BEFORE` in `Workouts.kt`). `incline_tenths` is tenths of a percent, and `level_tenths` tenths of what the machine shows. Both are null when nothing was written down.
- A program changes by adding a version. The newest one per `program_id` counts, and the newest `active_program` says which is followed.
- A program holds its place during a `life_pause`: one with fixed weekdays plans nothing on those days, and a cycle of weeks stands still for each week with at least 4 of them. See On hold in `docs/WORKOUTS.md`.
- What is next goes on from before a `lighter_week` once it is over, and a cycle of weeks stands still for each whole one. See Lighter weeks in `docs/WORKOUTS.md`.
- A `planned_workout` is a workout for one day, beside the program. It counts as started once a workout has its id as `planned_id`, or an exercise whose `plan_id` is one of its exercises' `id`s, and nothing about it changes then. With `moved_from`, its routine isn't next up on that day: it was moved from there. The app also saves `plan_id` in its exercises, which stays on the phone. One that wasn't started is offered until 7 days after its day.
- Records, estimated maxes and weekly sets are worked out on both sides (`LiftRecords.kt` and `records.ts`) by the rules in `docs/WORKOUTS.md`. `make_fixture.py` does the same sums separately, and tests compare all three.

## Habits
A missed day or a lower strength score comes from the calendar, not from a save, and a workout that ticks a habit isn't in the copy. So the phone works out every habit and sends the result whole, instead of its records. `docs/HABITS.md` has the rules, `outgoingHabits` in `Outgoing.kt` builds it, and `habits.json` has an example.

`day` is the phone's today. Each habit has:
- `id`, and `version`: the `rev` of the newest version, for proposals.
- `name`, `since` (the day it was made), `effective_from` (of the newest version), `weekdays`? or `times_a_week`?, `auto`?, `paused`.
- `goal`?: `amount` a day, `unit`? and `step` (what one tap adds), for a habit the owner counts. Left out by older apps.
- `needs_target`: true while it waits for a target the owner hasn't set.
- `weeks`: up to 26, oldest first, ending with this one. Each has `from`, `days`, `done`, `planned`, `extra` and `strength` (0 to 100). `days` has one letter per day up to today: `d` done, `e` done without a plan, `m` missed, `-` nothing. `amounts`? has one number per day for a habit with a goal, or null for a day that wasn't counted in its unit.

The relay keeps one row per habit, of kind `habit`. That kind is refused in the records envelope.

## Made-up data
`relay/fixtures/records.json` is made-up data in this format and `expected.json` holds the right answers. Test the app's own sums against them too. `more.json` has water, planned food, own foods, recipes, set goals and coming back after time off, each as `saved` and as `sent`. It and `proposals.json` were written by hand, so `make_fixture.py` doesn't touch them. Its change numbers follow those of `workouts.json`.

## Sending it
All requests and answers are JSON. All but the first need `Authorization: Bearer <phone key>`. Errors look like `{"error": "code", "message": "..."}` and never repeat data.

| Request | Body | What it does |
|---|---|---|
| `POST /sync/v1/pair` | `setup_code`, `phone_key` | Connects the phone. The phone makes the key: 32 random bytes in base64url without padding, 43 characters. Starts empty, with every switch off |
| `PUT /sync/v1/sections` | `nutrition`, `weight`, `goals`, `habits`, `workouts`: true or false. The last two may be left out, which means false | Sets the switches. Off deletes those rows at once. On needs a full sync next |
| `POST /sync/v1/start` | `format`: 1, `sync_id`, `mode`, `from_rev`, `to_rev`, `phone_time` | Starts a sync, or resumes it if `sync_id` is the one running. Answers with `parts_received` and `received_through` |
| `POST /sync/v1/records` | `sync_id`, `part`, `records` | Sends part 1, 2, 3 and so on, up to 200 records and 512 KB each. Records go in order of `rev`, then `kind`, then `id`, across the whole sync |
| `PUT /sync/v1/habits` | `sync_id`, `day`, `habits` | Replaces everything known about habits. Only while that sync runs and `habits` is on. Safe to repeat. Every sync sends it, after the records |
| `POST /sync/v1/finish` | `sync_id`, `parts`, `current_rev` | Checks that every part arrived. `current_rev` is the app's counter at this moment. The copy counts as complete only if nothing changed since `start`; if `complete` comes back false, run a normal sync straight away |
| `GET /sync/v1/status` | | Switches, `synced_rev`, `complete`, `data_as_of`, the running sync and how many records of each kind are held |
| `GET /sync/v1/proposals` | | What Claude suggested and the phone hasn't answered. See "Proposals" |
| `POST /sync/v1/proposals` | `answers` | What became of them. Answers with how many were `saved` |
| `POST /sync/v1/sign-in-code` | | Makes the code the owner types when connecting Claude |
| `DELETE /sync/v1/copy` | | Disconnects: deletes everything and ends Claude's access |

**A normal sync** uses mode `changes`. `from_rev` is the `synced_rev` from the last finished sync. `to_rev` is the counter now. Send every record whose `rev` is above `from_rev` and up to `to_rev`, only for kinds that are switched on, plus `preferences`.

**A full sync** uses mode `full` with `from_rev` 0. It empties the copy, then sends every record that isn't deleted. It is needed the first time, after turning a switch on, and whenever `start` answers `full_sync_needed`.

**When something goes wrong**
- No answer: send the same request again. Every request is safe to repeat.
- The app was closed halfway: call `start` with the same `sync_id` and revs, then send the records that come after `received_through` (its `rev`, `kind` and `id`) as part `parts_received` + 1. A record that changed meanwhile has a `rev` above `to_rev`, so leave it for the next sync.
- `sync_not_running`: a newer sync or a switch replaced this one. Start again with a new `sync_id`.
- `not_connected` (401): the key was cancelled by changing or removing the setup code, or by a disconnect. Deleting the copy still works after the code changed. Set the phone up again.

## Proposals
Changes Claude suggested travel the other way, outside the sync. The code is `relay/src/proposals.ts` and `Proposals.kt`, and `relay/fixtures/proposals.json` shows one of each type.

1. The phone fetches them with `GET`. The relay keeps sending a proposal until the phone has answered it, even past its 14 days.
2. `LabStore.receiveProposals` saves new ones as waiting and returns the answers to `POST`. It skips any it can't read.
3. An answer is `{"id", "status", "decided_at"}`, with status `approved`, `rejected` or `expired`. The first answer stands. Up to 200 at a time.

- `propose_change` waits until the first sync has finished, and for targets, habits and programs until the copy is complete.
- Do this at the start of every sync, and before switching a kind off or disconnecting, because both delete proposals. So does setting the phone up again. A full sync leaves them alone.
- `type` is the kind of record it would add, or `meal`, and the switch in `SECTION_OF_CHANGE` must be on.
- For `food_entry`, `change` is the whole record, with source `claude`, or `claude_estimate` when Claude guessed the portion or the numbers. The app shows that one as an estimate everywhere. It is saved under the id `proposal-` plus the proposal's id.
- For `meal`, `change` has `foods`: 2 to 20 `food_entry` records with the same `day` and `at`. The app saves them all at once, under the id `proposal-` plus the proposal's id, `-` and the place in the list, counted from 0.
- For `recipe`, `change` is the app's whole `Recipe` record from `Kinds.kt`, with source `claude` on every ingredient. `amount` times `unit_size` is the `per` that the nutrients are for, except for rounding. It is saved under the id `proposal-` plus the proposal's id, and logs nothing as eaten. If the shape of a saved recipe changes, waiting proposals and `relay/src/recipes.ts` must change with it.
- For `planned_meal`, `change` has `foods` like a `meal`, from 1 to 20, for one time today or later. The app saves them as `planned_food` under the same kind of ids, and refuses them once their day is over.
- For `water_entry`, `change` is the whole record. It is saved under the id `proposal-` plus the proposal's id.
- For `water_goal`, `change` has only `volume_ul`, or null to stop having one. It starts on the day of approval. `base_rev` is the `rev` of the goal in force, or null.
- For `targets`, `change` has `every_day`, `training_day` and `rest_day`. The app adds `effective_from`, the day of approval. `base_rev` is the `rev` of the targets it was based on, and the app refuses it if others are in force by then.

- For `habit`, `change` has `habit_id` (null for a new one), `name`, `weekdays`, `times_a_week`, `auto`, `paused` and `goal`. It starts on the day of approval. `base_rev` is the habit's `version`, or null for a new one. The app refuses it if the habit changed since, or if another habit has the name by then.

- For `program`, `change` is the whole program as it should be: `program_id` (null for a new one), `name`, `order`, `cycle_weeks`, `week_now`, `follow` and `routines`. A routine or planned exercise with an `id` is one that was there, and keeps the owner's note. One without is new. An exercise that isn't in the list has `exercise_id` null and only its `exercise`: the app adds it to the owner's exercises when the change is approved, once per name. `week_now` is the week of the cycle on the day of approval, or null to go on counting. `follow` also makes it the program the owner follows. `base_rev` is the program's `version`, or null for a new one, and the app refuses it if the program changed since. Approving adds a version from that day on, and never touches a workout.
- For `planned_workout`, `change` is one workout: `planned_workout_id` (null for a new one), `day`, `name`, `program_id` and `routine_id` of the routine it takes the place of (both null for an extra one), and `exercises` like in a program, without `id` and `progression`. A new one is saved under the id `proposal-` plus the proposal's id. `base_rev` is the `rev` of the one it replaces. The app refuses it once its day is over, or once the one it replaces was started.
- For `active_program`, `change` has the `program_id` to follow, or null for none. `base_rev` is the `rev` of the choice in force.
- For `exercise_settings`, `change` has `exercises`, each with `exercise_id`, `exercise`, and `was` and `now` with every field but the note. The app compares `was` with what is saved, so `base_rev` is always null. The owner's note stays. A strength goal of another weight counts from the day of approval.
- For `goal`, `change` has `phase`, `weekly_change_g`, `goal_weight_g` and `targets` like in a proposal of `targets`. Both start on the day of approval. `base_rev` is the `rev` of the goal in force.

## Changing the format
Adding a kind or a field needs both sides updated, relay first. Then raise `SENT_KINDS` in `Outgoing.kt`: a phone that is connected already sends everything once more, because a normal sync would never send what was saved before the update. Anything that changes the meaning of what is already there needs a new `format` number, and the relay must keep accepting the old one until the phone has updated.
