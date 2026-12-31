# Lifting

How the lifting pieces fit together, so that they can be built at the same time without clashing. Read this before any of them, together with `docs/SAVED_DATA.md`.

The owner's main complaint about other apps is having to fit the program around the app. So a program can have any split, order and set scheme, nothing is required that a program might not have, and the app only ever suggests.

## Who builds what
Each piece has its own package in `feature/workouts`, with its screens and its card on the Workouts tab already hooked up as empty functions. Fill those in and leave `WorkoutsFeature.kt` alone.

| Piece | Package | Owns |
|---|---|---|
| L1 Exercise library (built) | `library` | Finding, making and changing exercises, and their notes |
| L2 Workout screen (built) | `session` | Every change to a `WORKOUT`, and the Workouts card on Today |
| Prop-up mode (built) | `session` | The next set in huge type, for a phone that stands by the rack |
| Records as they happen (built) | `session` | Saying that a set would be a record, and the stamp, buzz and sound after it |
| Cards for friends (built) | `share` | What a workout or a record says on a picture for friends |
| L3 Lock screen timer (built) | `timer` | The notification, the countdown in the workout screen, and how long to rest |
| Rest times that learn (built) | `timer` | A longer or shorter rest, based on how the last workouts went |
| L4 Programs (built) | `program` | Every change to `PROGRAM` and `ACTIVE_PROGRAM`, except a switch planned with a bulk or cut |
| L5 Next-weight advice (built) | `advice` | Suggested weight and reps, with the reason |
| L6 Plates and warm-ups (built) | `gym` | Every change to a `GYM`, plates per side, warm-up sets |
| Short on time (built) | `timebox` | How long a workout takes, and making it fit in less |
| Weight for the sets left (built) | `adjust` | Changing the sets still to do when one was well off the plan |
| Exercise demos (built) | `demo` | The moving 3D body on an exercise's page, see `docs/DEMOS.md` |
| Cardio (built) | `cardio` | Starting a run or a ride without a program, and the week's total |
| Not feeling it (built) | `easier` | Making a workout easier for one day, and going back |
| How do you feel? (built) | `feeling` | The three questions before training, and what they suggest |
| Missed workouts (built) | `missed` | Finding a new place in the week for a workout that was missed |
| L7 History and records (built) | `history` | Past workouts, records, weekly sets, and `ExerciseHistory` on an exercise's page |
| Strength goals (built) | `goals` | The goal of an exercise, its card and the Strength goals page |
| Plate clubs (built) | `clubs` | How many plates each big lift has reached, and what is new on the finish page |
| Lighter weeks (built) | `lighter` | Every change to `LIGHTER_WEEK`, and the suggestion to take one |
| Stuck lifts (built) | `stuck` | Suggesting other reps or a variation for a lift that hasn't moved for weeks |
| After time off (built) | `easeback` | How much lighter each lift is after a break, and the card that offers it |
| Weekly sets that adjust (built) | `adjust` | Which muscles get a set more or fewer each week, and `extraSets` in `SET_GOALS` |
| Body map (built) | `body` | The body with its muscles in color, for the week's sets and for recovery |
| Weekly set goals (built) | `setgoals` | Every change to `SET_GOALS`, and the program editor's card that compares with them |

Where pieces meet:
- **Pick an exercise** with `ExercisePicker`, and read one with `ExerciseLibrary.find`. Open an exercise's page with the `ExerciseInfo` key.
- **What to do today** comes from `routinesFor(day)` and `oneTimeWorkouts(day)`, which has the workouts that were moved here. `routinesOn` has both for a program with fixed days, by routine. Any other routine can be started too.
- **Change the program from a workout** ("from now on") with `changePlanned`, or with `saveProgram` for a bigger change. Both add a version from today. Never add one yourself: they keep supersets, weeks and dates right.
- **Show a planned set** with `targetText`, so that it reads the same everywhere.
- **The max that percentages are taken of** is set on the exercise's own page (L5). A program's page points there when one is missing.
- **The timer** needs no saved field of its own: rest starts at the `done_at` of the last done set. Its length is `rest_s` of the workout's exercise, then of `EXERCISE_SETTINGS`, then the app's own. See "Rest timer" below.
- **Advice and plates** are plain functions of saved data, without a screen in them, so that the workout screen, the timer and Claude can all call them. `filled` in `session/Fill.kt` puts numbers in the sets still to do: the program's own, then last time's. Then `suggestions` (L5) replaces what it has a better number for.
- **Change a workout** only through `WorkoutLog`: `start`, `tick` or `change`. It saves the taps in order and gives each an Undo. What can be changed is in `session/Changes.kt`.
- **Which set is next** comes from `nextSet`, which knows supersets and skipped sets. `isReady` says whether one tap can log it.
- **Open a workout** with the `DoWorkout` key, also a finished one to correct it.
- The workout screen calls `RestLine` (built), `AdviceLine` (L5), `PlatesLine` and `GymLine` (L6). Fill those in instead of changing the screen.
- **What a gym can load** comes from `loadsFor(gym, exerciseId, exercise, unit)`: the nearest, next heavier and next lighter weight, and the plates for one. It always answers. When `known` is false, the gym doesn't say and it goes by steps of 5 lb or 2.5 kg. `usualGym()` is the gym to start with, and `gyms()` lists them all.
- **Warm-up sets** come from `warmUps(workingG, loads)`. They are only for exercises whose program has none of its own.
- **Changes made during a workout are for that day.** The finish page compares the workout with the program (`session/KeepChanges.kt`) and offers to keep each difference from now on.
- A question that a second screen or Claude also asks goes in `core/data/Workouts.kt`, or in `LiftRecords.kt` when it is about records.
- **Show a finished workout** with the `PastWorkout` key. `newRecords` says which of its sets are records, for a workout that is still going on too.
- Screens that more than one piece opens have their key in `WorkoutScreens.kt`.

Version 4 of the saved data already has nearly every kind and field these pieces should need. Version 6 added `one_end` (L6), and version 7 the owner's rule for the next weight, `progression` (L5), version 14 the strength `goal`, version 15 `LIGHTER_WEEK`, version 16 what a gym doesn't have, version 17 `easier` on a workout, version 20 `extra_sets` in `SET_GOALS`, version 21 `EASE_BACK`, and version 24 `cardio` on an exercise with `incline_tenths` and `level_tenths` on a set, and version 26 `FEELING`. Whoever needs another follows the steps in `docs/SAVED_DATA.md`.

**Before merging a piece that saves something**, log a made-up one in `exercise_steps` of `scripts/phone_check.py`, or in new steps beside it. Every build updates the last release on a simulated phone and compares every saved record, but only of the kinds that script logged. So far those are a note, a rule for the next weight and a strength goal (`EXERCISE_SETTINGS`), a changed exercise (`EXERCISE`), a gym with a machine (`GYM`), a program that is followed (`PROGRAM`, `ACTIVE_PROGRAM`), a goal for weekly sets (`SET_GOALS`), workouts (`WORKOUT`), one of them made easier and one with only a run, a planned lighter week (`LIGHTER_WEEK`), and how the owner felt (`FEELING`). `EASE_BACK` is missing, because it takes two weeks off: `scripts/week_check.py` tries it, but updates aren't tested with one.

## What is saved
The classes and their comments are in `WorkoutKinds.kt`.

- **`WORKOUT`** holds its exercises and sets. It is saved when it starts and after every tap, so closing the app loses nothing. `ended_at` is empty while it is going on, and `workoutInProgress()` finds it. Change it inside one `store.edit`: read it again there first, because the timer's notification may have changed it since the screen drew it.
- **A set counts only once `done_at` is filled in.** Use `doneSets`. Before that, its numbers are suggestions. Sets that were skipped stay that way in a finished workout.
- **A workout never looks anything up to show what happened.** It has its own copy of each exercise (name and muscles) and of each set's plan. Changing a program or an exercise, or deleting one, can't change history.
- **`PROGRAM`** is one version of one program. A change adds a version with the same `program_id`, so save once when the owner is done, not on every tap. `programs(day)` gives the current ones. Ids of routines and planned exercises stay the same between versions, because workouts point to them. To delete a program, set `archived`.
- **`ACTIVE_PROGRAM`** says which program is followed from a day on, so switching for a bulk or a cut is one tap and leaves the programs alone. A block in the bulk and cut planner can bring its own program: that is a version from the block's first day, saved by `startPhase`. So the newest version may not have started yet. Ask `activeProgram(day)`, change it with `follow`, which leaves planned switches alone, and find those with `plannedSwitches`.
- **`PLANNED_WORKOUT`** is one workout for one day, beside the program. An approved suggestion from Claude makes one, and so does moving a workout after a missed one. `moved_from` is the day it left, which `routinesFor` then leaves empty. `oneTimeWorkouts(day)` gives those still to do, up to a week late. `WorkoutLog.startPlanned` makes a normal workout of it, which remembers it as `planned_id`. If it takes the place of a routine, the workout has that routine's id, so the program goes on after it. The finish page offers changes to keep only when it is an exact copy of the routine. Its exercises have ids of their own, and `plan_id` says which ones of the program they are copies of, so that next weights go on as usual.
- **`EXERCISE`** has the owner's own exercises, and changed ones of the app under their usual id. Clearing one of those brings the original back.
- **`EXERCISE_SETTINGS`** is what holds for an exercise everywhere: note, rest, the max that percentages are taken of, whether to suggest weights, the rule for them, and the goal. Read it again and use `copy` when changing one of them.
- **`GYM`** lists bars, plates, dumbbells and what each machine can be set to. A machine goes before the gym's bars, so it is also how one exercise gets a bar of its own. Until the owner gives a plate-loaded machine a weight, only its plates count. A workout remembers its gym.
- **`LIGHTER_WEEK`** has the first and last day of a lighter week. Every workout on those days counts as a lighter one, so nothing is marked on the workout itself.
- **`EASE_BACK`** has the days on which the owner comes back from a break, and how many steps lighter it starts. With 0 steps they chose their usual weights. Which lift is how far isn't saved: it is worked out from the workouts.
- **`SET_GOALS`** has all goals for weekly sets at once, from a day on. Save with `saveSetGoals`, and read with `setGoals(day)`, where the day is the last one of the week, so that past weeks keep the goals they had.

A program fits in like this:

| The program says | Saved as |
|---|---|
| 3 × 8 to 12 at 2 reps in reserve | Three sets with `reps_min` 8, `reps_max` 12, `rir_tenths` 20 |
| 5/3/1: 85% × 5 or more | `percent_tenths` 850, `reps_min` 5, no `reps_max` |
| Top set and back-off sets | Sets with different numbers |
| Drop set, rest-pause, myo-reps | A set of type `drop` or `rest_pause` after the working set |
| Superset or circuit | Neighbors with the same `superset` number |
| Push, pull, legs, whenever I get there | `next_in_line` |
| Monday, Wednesday, Friday | `weekdays` |
| Week A and week B | `weekdays` with `cycle_weeks` 2 and a `week` on each routine |
| A block with a deload | `next_in_line` with every week's routines in the list, or `weekdays` with a cycle |

The editor (`program/EditProgram.kt`) is one screen with pages inside, so that nothing is saved before the owner is done. It shows equal sets as one line (`blocks()`), but saves every set. For a block in line, the week is part of each routine's name ("Upper · week 2"), and "Add week" copies the last week by that.

## Numbers
- Weights are whole grams, as read off the equipment: one dumbbell, the bar with its plates, or the stack. Show them with `shownLoad`, which keeps 61.25 kg.
- On a bodyweight exercise the weight is what was added, and negative when a machine or band helped.
- Sums convert once at the end, as in `docs/SYNC_FORMAT.md`. A plate calculator adds up in the gym's own unit, because 45 lb is not a whole number of grams.
- Warm-up sets never count toward records or weekly sets. `drop` and `rest_pause` go on from the set before, so they add reps but are not another set.

## Cardio
An exercise is cardio when `cardio` is saved with it. Workouts from before version 24 don't have that, so always ask `isCardio`, which also knows the app's exercises from then by id.

- **What a set asks for** comes from `cardioFields` and `fieldsOf` in `session/SetEditor.kt`: always the time, then the distance where there is one. A treadmill adds its incline, any other machine a level and an incline, and a ruck its weight. Either time or distance is enough. Speed and pace are worked out (`speedText`), never saved.
- **Started from the Cardio card** or "Do cardio", it is a workout of its own without a gym. During a workout, it is added to that one. When a workout with only cardio is finished, its start moves back so that it is at least as long as its sets, because cardio is often written down afterwards (`startedInTime`).
- **It takes no lifting's place.** Its sets never count for a muscle (`countsForMuscles`), and a workout with only cardio (`hasLifting` is false) makes no training day, ends no time off, makes up for no missed lifting day, and leaves today's workout still to do.
- **In a program** it is an exercise like any other, planned in minutes and in miles or kilometers. A routine with only cardio in it is planned, but its day is no training day for the food targets.
- **Taken?** offers any other cardio. Only the planned time goes along.
- Heart rate and calories burned are left out: the app learns the calories from food and weight, and adding them would count them twice.

## The next weight
`suggestions(exercise, workout)` in `advice/Advice.kt` gives a weight, reps and a reason for each set, or nothing where it has nothing to say. `filled` puts them in the sets still to do. It saves nothing and never changes a program.

- **Which rule:** the planned exercise's `progression`, then the one in `EXERCISE_SETTINGS`, then `Progression()`. `suggest` turns it all off for an exercise.
- **The program wins.** A weight or percentage in the plan is used as it is, rounded to what the gym has.
- **What it compares with:** past sets with the same least and most reps, wherever they are in the program. When one place is clearly lighter than another, such as a heavy and a light day, each looks only at itself. A new number of reps starts from the estimated max, which counts the planned reps in reserve when none were written down.
- **Up:** when every set reached the reps, in as many workouts in a row as the rule says. Reps in reserve count: 10 reps with 5 left is as good as 13 with 2 left.
- **Down:** after so many workouts in a row with a set below the least reps.
- **Not up or down:** after more than 4 weeks without the exercise, unless the owner is easing back in (see below). One workout that was more than 10% lighter is looked past.
- **After a weight was changed halfway** to fit the day, all sets go on from one weight (`goOnFrom`): the one that was too heavy that day, or the heaviest that went well. One bad day is no reason to go down.
- **What the gym has** decides the last step, through `loadsIn`. Moving to another gym during a workout works out again what the owner didn't change.

## On hold
While the owner is sick, traveling or swamped (`LIFE_PAUSE`, `core/data/LifePauses.kt`), the program holds its place. The switch is on Today, not in this module.

- **Fixed weekdays:** nothing is planned on those days, so nothing is missed.
- **Next in line:** the next workout stays the next one, and can still be started.
- **A cycle of weeks** stands still for each calendar week with at least 4 days on hold, so that week is taken again. A week that was also a whole lighter week counts once.
- **How lifts are going** starts over after a pause, so coming back weaker doesn't look like being stuck.
- **What the app does by itself waits too:** a missed workout isn't asked about and those days don't count as missed, weekly sets don't change when this week or the last has a day on hold, and Next on Today doesn't bring up the program.
- Easing back in goes by days without a workout, on hold or not: strength fades either way.
- Workouts done anyway count as usual. Pass `standstill()`, which holds lighter weeks and pauses, to anything that asks which week a program is on.

## Lighter weeks
The app only suggests one. The owner starts it, from the suggestion or from the program's page, and can end it any day. The code is in `core/data/LighterWeeks.kt` and `feature/workouts/lighter`.

- **When it is suggested:** at least 3 lifts are stuck, and at least half of those that can be compared. `checkLifts` says which. "Not now" keeps it quiet for two weeks, and so does undoing one. It is on the page for automatic changes as `LIGHTER_WEEKS`, with Ask me first and Off. A yes to the suggestion is listed there. Undo works until the first workout in it.
- **A stuck lift** went down over 3 workouts in a row, or got no better over 4. More weight counts as better, then more reps. Holding on to all the reps the program asks for is not being stuck.
- **What is compared:** the same place in the program, the same reps to aim for and the same gym, without a pause of more than 2 weeks, in the last 8 weeks and since the last lighter week. Timed exercises and distances are left out.
- **What a lighter week does:** `newWorkout` gives each exercise the first half of its working sets, rounded up, and no drop sets or rest-pauses. A workout planned for one day keeps all its sets. Suggested weights stay the same, with at least 2 reps fewer than last time. A weight or percentage in the program is used as it is.
- **The program never changes.** The finish page doesn't offer to keep the lower number of sets.
- **Afterwards** everything goes on from before it: `lastTime` and `suggestions` look past its workouts, the next in line follows the last workout before it, and a cycle of weeks stands still for each whole one (`weekOn`). Use `withoutLighter` in anything new that looks at how a lift is going.
- Records and weekly sets still count its sets, because they were really done.
- `relay/src/lifting.ts` has the same rules for what is next.

## Stuck lifts
When a lift hasn't moved for weeks, the app offers one specific change to the program. The code is in `stuck/Stuck.kt`, and `stalledLifts` in `core/data/LighterWeeks.kt` finds the lifts. It is on the page for automatic changes as `STUCK_LIFTS`, with Ask me first and Off. It saves nothing new: a yes adds a version of the program, which Undo takes back.

- **When:** at least 3 workouts and 14 days without beating the best one before them. It compares like a lighter week does, but with the best time and not with the last few steps. So it also finds a lift that goes a little up and down, or fails again at the weight it was built back up to.
- **Not** right after a step down in weight or while building up from it, while holding on to all the reps, or when another place in the program goes up. In a cut, only a lift that got worse counts. Easier days, the way back after time off and lighter weeks are looked past.
- **A lighter week comes first.** While one is suggested, going on or planned, nothing is offered here. The same goes for days on hold and easing back in.
- **Other reps:** 8–12 becomes 5–8, for example, and low reps become 8–12. Exercises without a large helping muscle never go below 8. Only where every set has the same range, and the exercise is done with a weight.
- **A close variation:** the first of `swapsFor` that isn't in the program yet. It comes first when other reps were tried in the last 12 weeks, unless the lift has a strength goal.
- **Left alone:** exercises where the program names a weight or percentage, and those added on the spot.
- The same exercise with the same goal in two workouts changes in both. "Not now" and undoing keep that lift quiet for two weeks.

## After time off
After two weeks or more without a workout, weights can start lighter and build back up. `core/data/EaseBack.kt` says when and how much, and `easeback/Easing.kt` what that means for one lift. It is on the page for automatic changes as `EASE_BACK_IN`, and asks first unless the owner chose otherwise.

- **How much lighter:** in steps of 5% of the usual weight. 2 steps after 2 weeks off, 3 after 4 weeks, 4 after 8 weeks and 6 after 16 weeks. A break while still easing back in counts together with the one before.
- **Back up:** one step each time a lift is done, so a lift that starts 15% lighter is at its usual weight the fourth time. After as many weeks as there were steps, everything is back to usual anyway.
- **It follows what was done.** More weight than suggested skips steps. The usual weight ends it for that lift. Too few reps keeps the weight for one more workout, and after a second time that weight is the one to go on from.
- **What changes:** every set still to do, with weights and percentages from the program, warm-ups and drop sets too. A weight chosen for a one-day workout stays. Without a lighter weight close enough, such as for pull-ups, it is fewer reps. Lifts with suggestions turned off, timed ones and distances stay as they are. The program never changes.
- **When it is offered:** on the Workouts tab, and in a workout until its first set is done. With Do it, it starts together with the next workout. Either way "Use my usual weights" ends it, and that is remembered for this break.
- **Afterwards** the first time back at the usual weight isn't heavier than before the break, and then the owner's rule goes on. `wayBack` leaves out the workouts on the way there, so `lastTime` and `suggestions` look past them. The check for stuck lifts, the pace of strength goals and "What works for me" look past those days.
- **Together with the others:** "Not feeling it" takes its share off as well, and such a day is no step back up. A set with many reps is no reason for more weight in the sets left, because it was light on purpose. Weekly sets don't adjust until the way back is over.
- Records and weekly sets still count the sets. Claude sees the days and steps of the way back, so that it doesn't take them for lost strength.

## Body map
A body from the front and the back (`body/`), colored by this week's sets or by how recovered each muscle is. It saves nothing; what was looked at last is a setting of the phone.

- **Sets** are the rows of the Weekly sets page. Full color is a reached goal. A goal for a whole area colors all its muscles, unless a muscle has its own. Muscles without a goal are compared with each other.
- **Recovery** (`core/data/Recovery.kt`) is a rough guess, and must always be called one. A workout takes 1/8 of a muscle per set, half as much when it only helped, and gives it back evenly over 24 hours plus 5 for each set, counting at most 12. Workouts add up. From 95% on, a muscle is fresh. Only finished lifting counts. It changes no plan and no suggestion.
- **The figure** is two pictures without colors, drawn from the 3D model of human-muscle-rig by `body-map/make_pictures.mjs`. Each pixel says how light it is and which muscle it is, by the place in `Muscle`. So after adding or moving a muscle there, draw them again; `BodyMapTest` fails until then. The middle and lower trapezius count as upper back, because rows train them.
- Its license (CC BY 4.0) asks for the credit at the bottom of the page. Keep it, also wherever else the figure goes.

## When a machine is taken
`session/Taken.kt`. "Taken?" next to the next set goes around that exercise in one tap, with Undo. It saves nothing new: only the order or the exercises of this workout change. The program and the sets that were done stay as they are.

- **First a new order:** a later exercise goes ahead when the taken one wasn't started and doesn't need the muscle the other one trains. In a superset, only the taken exercise is swapped.
- **Then a swap**, also for an exercise that is taken again: the first of `swapsFor`, which is also the list on top of the swap page. The sets that are left get their numbers from `filled`, and worked-out warm-ups are worked out again.
- **What fits:** for cardio, any other cardio. Otherwise the same main muscle, the same large helping muscles (a fly is no press), and counted the same way. What the gym surely doesn't have is left out. Most machines aren't listed at a gym, so those count as possible, and as there once they were done there.
- **Best first:** other equipment than what is taken, then what was done most in the last 90 days, then common ones.
- What was taken is remembered for this workout in the app's settings, not in the history.

## At another gym
`session/GymSwaps.kt`. Picking a gym in a workout, or starting one there, swaps every exercise that gym can't do at once, with one Undo. It is the automation `GYM_SWAPS`, on Do it until the owner changes that. On Ask me first, the workout shows the swaps with a button. The program never changes.

- **What a gym can do** comes from `equipmentAt(gymId, today).has(...)`: first what the owner said (`machines`, `lacks`, `missing_exercises`), then what was done there before, then its bars, plates and dumbbells. `null` means that nothing says so. Such an exercise stays.
- **The swap** comes from `swapsFor`, like for a taken machine, but with what is surely there first. Nothing that needs a stand counts as sure at a gym without bars (`NEED_A_STAND`).
- **Back at a gym that has it**, the original returns with its own plan, unless sets of the swap were done.
- **"Not at this gym"** in the menu of an exercise swaps that one and remembers it for the gym, on any setting.
- **The finish page** looks at the workout through `withoutGymSwaps`, so it never asks to keep a swap that was only for the gym. Pass `GymSwapMemory` to `programChanges` for that.
- What was swapped is remembered for the latest workout in the app's settings, not in the history.
- `lacks` and `missing_exercises` stay on the phone for now: the relay doesn't know them yet.

## When a set is well off the plan
`adjustment` in `adjust/Adjust.kt` gives the sets still to do of that exercise a weight that fits today. `WorkoutLog` calls it in the same save as the set, also one logged from the lock screen. It is the automation `SETS_LEFT`: it happens by itself, unless the owner picks "Ask me first" or "Off" (`docs/AUTOMATIONS.md`). It never touches a set that was done, nor the program.

- **Well off** is 2 reps or more below the least or above the most, or a fifth of the reps for long sets. Reps in reserve count: 8 with none left is like 6 with 2 left. Only a set with a plan can be off.
- **The new weight** comes from the formula for the estimated max, for reps inside the plan, at what the gym has. At most 10% up or 20% down at once, because the next set can change it again. Added weight or help on a bodyweight exercise moves one usual step.
- **Which sets:** those with the same plan. Drop sets and rest-pauses follow their set. A weight or percentage named by the program only goes down, and "5 or more" is never too many.
- **"Keep 80 kg"** puts the weight back, and leaves that exercise alone for the rest of the workout. Undoing it on the page in Settings does the same.
- **Correcting or taking back a set**, or typing its reps in reserve afterwards, takes back what it had changed and looks again.
- **On an easier day or in a lighter week** the weight only goes down, and stopping 2 reps early is as planned.
- Exercises for which the owner turned suggestions off are left alone.
- What was changed is remembered for this workout in the app's settings (`Adjustments.kt`), not in the history.

## After a missed workout
`rearranged` in `missed/Rearrange.kt` finds a new place in what is left of the week. Only for programs with fixed days, because one in line waits by itself. It is the automation `missed-workouts`, and starts on Ask me first. The program never changes, and nothing that was done does either.

- **Missed** is a planned day that is over without that workout, unless it was done later in the week, or another workout was done that day. Only cardio makes up for no lifting. It has to be in the program still.
- **First it moves:** every missed workout gets a free day. That is a good week only if no large muscle is trained on two days in a row more often than the program does itself, and no more days in a row are trained than in the program, or 3. If that takes moving the coming workouts too, they stay in order, and as few move as possible.
- **Otherwise it adds sets:** what finds no day gives its sets to the workouts that are left, big lifts first, until each muscle has 80% of the sets the program has for the week. At most 6 sets more in a workout, and 3 of one exercise.
- A week with a lighter week in it is left alone, because that one is for resting. A workout that was moved before the lighter week was planned has half its sets, like the rest of the program.
- When another program takes over in the middle of the week, its days are left alone too.
- **The answer holds** for everything missed before that day: yes, "Leave it as it is" and Undo are not followed by the same question. "Leave it as it is" is kept in the app's settings.
- With Do it, it happens when Today or the Workouts tab is opened, not at midnight.
- Changing the program doesn't change workouts that were already moved. They can be removed under "Do something else".
- A training day for the food targets moves along. The day that was missed stays one, also when the workout is moved again or a move is undone later: `plannedDays` looks up in the list of automatic changes where each workout was planned on that day.

## Everything at once
Two tests do random things in random order, to find what goes wrong between features. `TogetherTest` does a whole workout with every button, and `PastDaysTest` lives through weeks of changing targets, plans and programs. Add a new button or a new automatic change to them, and run them with more than the usual few: `SEEDS=300 ./gradlew :feature:workouts:testDebugUnitTest --tests '*TogetherTest*' --tests '*PastDaysTest*'`.

## Records
All in `LiftRecords.kt`. Nothing is saved: records are worked out from finished workouts each time, so correcting an old set corrects them too.

- Only working sets that were done count, each for its own numbers. A set of 0 reps is a failed lift and sets no record.
- **Estimated max** is `estimatedMaxG`, everywhere: Brzycki's weight × 36 / (37 − reps), with reps in reserve counted as reps. There is none after more than 12 reps in total, or on bodyweight exercises, because the body is part of the weight there.
- **Heaviest weight** is what was added on a bodyweight exercise. **Most reps** is for sets without weight and without help. Timed exercises have the longest, and distances the farthest.
- The first time an exercise is done sets no new record, and neither does doing the same again.
- **Weekly sets**: each working set counts once, for the main muscle, so the muscles add up to the sets that were logged. Sets that also work a muscle are shown apart as "more as a helper". Failed sets count. Cardio and exercises tracked by distance don't.

## Records as they happen
`session/Records.kt`, in the workout and in prop-up mode. It saves nothing and uses the rules above.

- **Before the set** it says when the next set would be a record with the numbers it has now, and what there is to beat. Today's earlier sets count for that too. Never for a set that still needs a number.
- **After the set** there is a stamp until the next one, with a buzz at the moment it was logged. A set from the lock screen gets both if the app is opened within a minute. `Moments` remembers what was celebrated, so another page or a turned phone doesn't do it again.
- When a set is several records, it shows the first of `Best`. Without "Estimated one-rep max", estimates are left out.
- What there is to beat is read once for each exercise (`PastBests`), because the past doesn't change during a workout.
- All the news about the last set together takes at most a part of the page and scrolls (`NextUp`), because with large text it once pushed the "Log" button off the screen. Put anything new there inside that part, by how much it matters for the next set. `RecordsTest` tries it with everything at once.
- The part "Sound for a record" starts off. The clunk is worked out in `Clunk.kt`, has the volume of music, and doesn't stop music that is playing.
- A phone on its side has room for the stamp or for the next record, so it shows the stamp during the rest.

## Cards for friends
`share/ShareWorkout.kt` says what is on the picture of a workout or a record, and `ShareCardScreen` in `core/` draws and sends it. It saves nothing in the history. The way in is on the stamp of a record, the finish page and a past workout. Not in prop-up mode, where a tap anywhere logs a set.

- **The whole workout** has its number of sets, the best set of each exercise, the records and the time. With only one exercise, such as a run, that one is the large number.
- **A record** is the one on the stamp, with what it beat. An exercise can have two sets that are one, and each has its own.
- **Without weights**, an exercise shows its number of sets, and a record how many percent it went up. On a bodyweight exercise the reps stay, and what was added goes. Every card with a weight needs such a version.
- Notes, easier days and lighter weeks are never on it.

## Strength goals
In `LiftGoals.kt`. Only the goal and the day it was set are saved. `progress` works out the rest from finished workouts, and `Outlook` lists everything it can say.

- Only for exercises with an estimated max, so not for bodyweight ones.
- **Reached** means the weight itself was lifted, on or after the day the goal was set. An estimated max that high is only "within reach".
- **Pace** is a straight line through the best estimate of each of the last 12 weeks. It takes 4 weeks with an estimate, leaves out lighter weeks, and starts over after more than 4 weeks off.
- **No date** when it isn't rising, when chance could explain the rise (less than twice its standard error), or when it is more than a year away. Say why instead of guessing.
- Show weeks or months, never a day: it isn't that exact.
- The goal is in the copy for Claude's relay, and Claude can suggest one. The forecast isn't: "Ask Claude" on the Strength goals page shares it.

## Plate clubs
In `clubs/Clubs.kt`. One plate is the bar with one 45 lb plate on each side (135 lb), or one of 20 kg (60 kg), and each club after that is one more on each side. Nothing is saved, so correcting an old set corrects the clubs too.

- **Which lifts** are in `ClubLift`. Versions that aren't easier count for the same lift, such as a paused bench press. The four big ones are named on the page before they were ever done, the others only show up afterwards.
- **The highest ever counts**, so a lighter week or time off never takes a club away.
- **An estimated max is enough**, but then the page says that the weight itself wasn't lifted yet. A strength goal is stricter: that one needs the weight itself. With the estimated max hidden, only real weights count here too.
- It goes by the weight in all, whatever bar or plates it was, in the owner's unit.
- **New on the finish page** is a club that no earlier workout reached (`newClubs`).
- No comparing with other people: the owner chose only plates.

## Weekly set goals
- A goal is one number of sets for one muscle, or for the whole back, shoulders or core. Both can be set: a set for the lats then counts for the lats and for the back.
- They compare with the main muscle's sets only, like "Weekly sets" above. Sets as a helper stay a note beside it.
- `plannedWeek` counts a program's sets in a week. Fixed days count by their days, and a block by its written weeks. Any other program that is next in line has no week, so each workout counts once, or at the "Workouts a week" the owner set with the goals.
- Going over a goal is only said, never warned about. A week that isn't over yet says "to go", not "short".
- The goals are in the copy for Claude's relay, without the sets that the app added or took off.

## Weekly sets that adjust themselves
`checkSets` in `adjust/AdjustSets.kt` decides, and `adjustSets` saves it. It is the automation `weekly-sets`, and starts on Ask me first. Only muscles with a goal change, once a week at most.

- **The program never changes.** What the app adds or leaves out is saved as `extraSets` with the goals, for each planned exercise, and `extraSetsAt` puts it in a workout when it starts, also one that was moved after a missed one. Anything new that starts a routine, or counts what a program has in a week, has to do the same. Once the owner changes the exercise or its number of sets in the program, its extra sets no longer count.
- **Extra sets are per week.** For a routine that comes up more often, the first workouts of the week get them.
- **It looks at the weeks before this one,** so the answer is the same all week. `liftTrends` says how each lift is going, and `Effort` how hard last week's sets were, from reps in reserve and missed reps.
- **One set more:** a lift for the muscle goes up, none is stuck, and the sets weren't too hard. At most 3 muscles in one week, first those furthest from their goal. Up to the goal, or to 20 sets once the goal is reached: then the goal goes along.
- **One set fewer:** a lift is stuck and none goes up, unless the sets were easy. Never below 4 sets a week.
- **No change:** when last week wasn't done as planned, and for two weeks after a change of that muscle, an undo included.
- **It stays out of the way** of a program with several weeks that differ, a program followed for less than a whole week, a lighter week or the suggestion to take one, and a workout that is going on.
- **Which exercise:** first one where the app did the opposite before, then the one with the fewest sets for more, and the stuck one for fewer. Between 2 and 6 sets in a workout, and only where the last two sets are the same, so a top set stays the only one.
- A goal for a larger area follows the goals for its parts.

## Short on time
`shortened` in `timebox/Shorten.kt` makes a workout fit in a number of seconds. It works before the start and on what is left of one that is going on. It saves nothing itself, never touches a set that was done, and never changes a program.

- **What goes first:** small exercises that share no muscle take turns, then they lose sets down to 2, then they are left out, and only then the main lifts lose sets, down to 1. What turns out not to be needed comes back. A main lift is never left out.
- **Main lifts** are the first exercise for each large muscle that works others too. Without any, it is the first exercise.
- **Which sets go:** the lightest, or else the last, together with their drop sets. So the top set of 5/3/1 stays.
- **How long it takes** is worked out in `Pace.kt` from the sets, reps and rests, with `secondsBetween` of the rest timer. That is corrected by the owner's last 5 finished workouts, once there are 3.
- **The time limit** is in the app's settings and not in the history (`TimeLimit.kt`), with what the owner turned down. When a workout runs 3 minutes or more behind, its screen offers to shorten the rest with one tap.
- **The finish page** leaves out differences that only saved time, so that nobody makes a rushed day the plan by accident.
- The next weight goes by the sets that were in the workout, so a shortened one can still lead to more weight.

## Not feeling it
`madeEasier` in `easier/Easier.kt` makes what is left of a workout easier, with one tap: before the start, or on the workout's screen. It never touches a set that was done, and never changes a program.

- **Sets:** two thirds of the working sets stay, rounded up, so 3 become 2 and 4 become 3. The lightest go first, as in `shortened`. Drop sets and rest-pauses go. No exercise is left out.
- **Weight:** about 10% less, at what the gym has, also where the program names the weight. Where there is none like that, such as an empty bar or a pull-up without added weight, it is 2 reps fewer. Worked-out warm-ups are worked out again.
- **`easier` is saved on the workout**, because this must never look like getting weaker. `lastTime`, `suggestions`, the check for lighter weeks (`checkLifts`) and the forecast of strength goals look past these workouts, and the line in an exercise's chart skips their dots. Use `withoutEasier` in anything new that looks at how a lift is going.
- Records and weekly sets still count the sets, because they were really done, and the program moves on to the next workout.
- While `easier` is on, `filled` and `suggestions` give easier numbers, so a swap or another gym fits in by itself.
- **"Back to full"** is there until the first easier set is done. After that, the light set would count as a normal one. What the workout was before is in the app's settings (`Befores.kt`), not in the history.
- **The finish page** doesn't offer to keep the lower number of sets.

## How do you feel?
Three taps before training: sleep, muscles and energy, each from 1 (rough) to 5 (great). `Feelings.kt` in `core/data` saves them and adds them up, `feeling/Advice.kt` has the suggestion.

- **12 or more is a day to push, 8 to 11 is as planned, and less is a day to take it easier.** Nothing is said until all three are answered.
- **It only suggests.** Nothing about the workout changes without a tap. On a rough day it points at "Not feeling it", which does the rest.
- **On a day to push it names a record to try** (`recordToTry`): the lift that needs the fewest extra reps, at most 2 more than planned. In a lighter week, on the way back after time off and in a pause, it says to stick to the plan instead.
- **It is asked in two places:** above the start button on the Workouts tab, and in a workout that was started in another way, on the line of "Not feeling it". Prop-up mode doesn't ask, because it is about the next set.
- **Never after the first set.** Answers given later would say how the workout went, and "What works for me" would mistake that for a cause.
- **`FEELING` is one per day.** Each answer is saved with its tap, and a second tap takes it back. It never leaves the phone by itself: only "Ask Claude" on the workout's page has it, when the owner shares that.
- Sleep is compared in "What works for me": see `docs/PATTERNS.md`.

## Rest timer
- It follows every save, so nothing has to start or stop it. `Rest.kt` works out the rest, and `RestTimer` makes the notification and the alarm fit it.
- Android draws the countdown and an exact alarm ends it, so no part of the app runs in between. Never replace that with a timer in code: it stops when the screen goes off.
- Only the alarm makes a sound. Everything else posts quietly, so that a save can't cause a second one.
- No rest before a drop set or between the exercises of a superset round, 15 seconds before a rest-pause set, and at most a minute after a warm-up.
- "+30 s" and "Skip" count for one rest, so they are kept in the app's settings and not in the history.
- Never rename the two notification channels: that would undo the sound the owner chose.

## Prop-up mode
`session/PropUp.kt`, opened with "Prop up the phone" in a workout. That button shares a line, because each line above the sets leaves less room beside the number pad. The next weight, reps and plates in huge type, upright or on its side. It saves nothing of its own: a tap is a `tick`, and ends in the same Undo as anywhere else.

- **The large middle is one button.** It logs the set, ends the rest that is going on, or opens the finish page after the last set. When a set has no numbers yet, it goes back to the workout to type them.
- **The strips above and below do nothing** next to their own buttons, so that missing "Undo" can't log another set. The menu button is gone for the same reason (`WholeScreen` in `core/`).
- **A tap counts for what was on screen.** Right after that changed, taps are ignored for a moment, so a double tap can't end the rest too.
- **Undo stays** until the next change, because the owner may only look at the phone again after the rest. A rest that was ended early comes back with Undo as well.
- **The screen stays on**, except after an hour without a set, when the workout was forgotten.
- Workout, rest and plates are read together. Read apart, the next set would show for a moment before its rest.
- What is asked after a set (reps in reserve, a new weight for the sets left) shows here too, above Undo.

## Rest times that learn
`timer/RestTimes.kt`. After a workout, the finish page offers a longer or shorter rest for an exercise, one step in the lengths the owner can pick. With Do it, the switches start on. It changes `rest_s` in `EXERCISE_SETTINGS`, and needs no saved field of its own.

- **What it goes by:** the most sets in a row with the same weight and plan, and the time that really passed between them: `done_at` to `done_at`, less the time a set takes. So a rest that was skipped or stretched counts for what it was.
- **Longer:** in 2 workouts in a row, each rest cost at least 15% of the first set's reps, although the whole rest was taken. Reps in reserve that went up explain a drop, and so does a set that got all its reps.
- **Shorter:** in 3 workouts in a row no rep was lost, either with 2 or more left in the last set, or with every set started well before the rest was over. Never under 1 minute, or 2 minutes for sets of 5 reps or fewer, and never back to a length that was too short in the last 8 workouts.
- **Left out:** easier days, lighter weeks, supersets, sets around a drop set, sets written down afterwards, and imported ones, whose times aren't real.
- **What the owner set stays** until there are enough new workouts: only those saved after the exercise's settings count.
- **A rest the program sets** never changes without a yes, also with Do it. After a yes the program gets a new version.
- What was left off isn't offered again for 4 weeks, and what was undone is never offered again.

## Claude
While the owner has Workouts switched on under Claude connection, everything here is copied to the relay except the notes. `docs/SYNC_FORMAT.md` lists the fields.

- A new field in `WorkoutKinds.kt` stays on the phone until it is added to `Outgoing.kt`, `relay/src/format.ts` and the made-up data, relay first.
- Changing a rule for records, estimated maxes, weekly sets or what is next means changing `relay/src/records.ts` or `lifting.ts` and `make_fixture.py` too. `SameAnswersAsClaudeTest` fails until they agree.
- Claude can suggest a new or changed program, one workout for one day, which program to follow, and settings of exercises. `ProgramPreview.kt` and `SuggestionPreviews.kt` show what would change, and must show every field, because it is all the owner sees before approving. Approving goes through `saveProgram`, like the editor.

## The exercise list
`feature/workouts/src/main/assets/exercises.txt` has one exercise per line; its first lines name the columns. It was written for this app. The free public set in the build plan (free-exercise-db) was used to look for gaps, but not copied: it has one "shoulders" for all three parts, many near-duplicates, and lacks common machines.

- An id is permanent. Never change or reuse one, because workouts and programs point to it. Everything else on a line can be improved, and logged workouts keep what they had.
- Put a new one near its relatives: that order is used where nothing else decides. `*` marks the most common ones.
- The main muscle is the one the exercise is usually picked for. Other muscles are those that clearly work, not every one that helps.
- Use "one-arm" and "single-leg", and put what people also type in the last column. "cardio" in there also makes an exercise cardio.
- `ExerciseListTest` checks the whole list, and that everyday searches give the expected exercise first.
