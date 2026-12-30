# Experiments

The owner tests one thing on themselves, such as caffeine before lifting. The app draws an order of weeks with and without it, says each morning which kind it is, and answers at the end. The plan and the sums are in `Experiments.kt` in `core/data`. The words (`ExperimentTexts.kt`), the pages (`ExperimentScreens.kt`, `NewExperimentScreen.kt`) and the morning message (`ExperimentMornings.kt`) are in `app`.

## The plan
- One at a time. Two at once would get in each other's way.
- **Only what wears off within about a day.** Otherwise the weeks without it still have it. That is why creatine isn't offered, and why `wearsOffTooSlowly` refuses such names.
- 6, 8, 10 or 12 weeks, half with it, in an order drawn by chance with at most 3 of the same in a row. Never fewer than 6: see below.
- A week is seven days that aren't on hold, counted from the start (`ExperimentPlan`). A `LIFE_PAUSE` moves everything after it.
- What is done the day before a workout (`dayBefore`) counts for the workout of the next day, so the first day of a new week can still have one from the old week.
- After today's workout it starts tomorrow.
- The kind of later weeks isn't shown, and neither is how it is going. Both would change how the owner trains.
- For the same reason, the morning message is equally cheerful on both kinds of days, in every voice of the app.

## What is left out
Unfinished workouts and those with only cardio, easier ones ("Not feeling it"), lighter weeks, easing back in, and days the owner marked as different. For carbs, days when the food log says otherwise too. A day that isn't fully logged counts as planned.

A new feature that makes workouts lighter on purpose must be left out in `sided` as well as in `Patterns.kt`.

## The answer
"What works for me" compares a workout with those around it. That doesn't work here, because the workouts around it are mostly in the same week, so the difference would cancel out. Instead every lift gets a straight line through its own workouts in the experiment, for getting stronger, and what counts is how far each workout is from that line. What a lift is, and what is too light or too far off, are the same as in `docs/PATTERNS.md`.

Two tests must agree, and the more careful one decides:
- **The other orders of the weeks.** How many of all the orders that could have been drawn explain the workouts at least as well? A good week lifts all of its workouts together. A test over workouts alone takes that for a result: with made-up workouts that differ only by chance, it called up to 3 in 10 experiments of 4 weeks real.
- **The rank-sum test** over the workouts, as in the patterns, so that one extraordinary workout can't decide.

| Verdict | When |
|---|---|
| Too early to say | Fewer than 8 workouts on a side |
| No clear difference | Neither of the below, or under 1% |
| Maybe | Chance gives this in at most 1 of 5 |
| Looks real | Chance gives this in at most 1 of 20 |

- With 6 weeks there are 20 orders, so the best there can be is 1 in 10: a maybe. With 8 there are 62.
- `ExperimentsTest` runs hundreds of experiments in which nothing helps, and in which something does. Run it after changing a rule, and keep it like that.
- Two weeks can be added only when there were too few workouts for any answer. Adding them until the answer is a nice one would make chance win.
- One that is stopped early gives no answer. It can go on for the rest of that day.

## Saved
One `experiment` record: what is tested, the order of the weeks and the days that went differently. It is in backups and never leaves the phone. The answer isn't saved: it is worked out again each time, so correcting a workout corrects it too.
