# Habits

How habits are saved, scored and ticked. Read this before any habit work. The code is in `core/data`: `HabitKinds.kt` has what is saved, `Habits.kt` has every sum. The screens are in `feature/habits`.

## What is saved
- `HABIT` is a `VersionedKind`: name, schedule, what ticks it, and whether it is paused. A change adds a version from today with the same `habit_id`, so past days keep the schedule they had. Save through `saveHabit`. Nothing is planned ahead: a version with a later date comes from a clock that was wrong, and applies at once.
- `HABIT_CHECK` is one tick by the owner, for one habit on one day. Save through `setHabitDone`, from any screen, widget or notification. It is safe to repeat.
- `HABIT_COUNT` is how much of a habit with a goal was done on one day. Save through `addToHabit` for a tap, which counts every one however fast they come, or `setHabitAmount` for a typed number. A day with nothing has no record.
- `HABIT_REMINDER` is the time to remind of one habit. Save through `setHabitReminder`. It isn't history, so it has no versions.
- Nothing else. The strength score, the missed days and automatic ticks are worked out each time by `habits(today)`, or `habit(id, today)` for one with its whole history. So correcting a food entry also corrects the tick.
- Habits can't be deleted, only paused, because they are history.
- The sync sends what came of each habit, never these records. See Habits in `docs/SYNC_FORMAT.md`.

## Amounts
A habit the owner ticks can have a `goal`: an amount a day, a unit such as "glasses", and what one tap adds. Without one, a single tick makes a day done.

- A day is done once its amount reaches the goal the habit had that day. A part of it is not done, for the schedule and the strength score alike, but it is saved and shown.
- Tapping adds past the goal too. Only the minus button and typing lower it.
- Old ticks keep their meaning: a tick makes its day done, whatever the habit became later. On the day a goal is dropped, an amount that was enough still counts as done.
- Ask `goalOn(day)` and `amountOn(day)`. In a new place that ticks habits, use `addToHabit` when `goalOn` gives a goal, and `setHabitDone` only when it doesn't.
- The Amounts switch in Settings hides the choice for habits without a goal. Those with one keep counting.
- `HabitWeek.amounts` has each day of a week, in the unit the habit had at the end of it.

## Schedules
- **Weekdays**, all seven for every day. Each planned day that passes without a tick is missed.
- **Times a week**, on any days. No single day is ever missed. Only a full week can fall short, and only once it is over. A week with a pause or a new kind of schedule in it is let go.
- Weeks start on the day the owner chose in Settings.

## On hold
While the owner is sick, traveling or swamped (`LIFE_PAUSE`), every habit rests as if it were paused: nothing is planned or missed, the strength score stands still, reminders stay quiet, and a tick is extra. A week with such a day in it is let go for a habit with a number of times a week. No habit is changed for this. No reminder moves to another time then, and ticks on those days say nothing about the usual time. `HabitNow.isOnHold` says so for today, and `HabitWeek.daysOnHold` counts the days in a week.

## Ticking itself
| `auto` | A day is done when |
|---|---|
| `protein` | The food logged reaches that day's protein target, on a partial day too |
| `calories` | The calories are within 10% of that day's target, above or below, with nothing unknown and the day not marked partial |
| `food_logged` | Something is logged or the day is marked fasted, and it isn't marked partial |
| `weigh_in` | There is a weigh-in |
| `workout` | A finished workout has at least one set done |

- Protein and calories use the target the food screens show for that day, from `dayTargets`.
- A day without the target it needs is never missed.
- Days from before the habit was made don't count. The owner's earlier ticks stay when a habit becomes automatic.

## Weeks
`habitWeeks` gives each habit week by week, for the weekly review and for Claude.

- Each day is done, extra (done without a plan, such as on a pause), missed, or nothing. A habit for a number of times a week has no extra days: each one counts toward the number.
- A week goes by the schedule it had at its end, and its strength is the score of the next morning. For the week that is still going on, it is today's score.
- Weeks look back with what is known now, so a tick filled in later counts.

## Calendars
`Calendars.kt` in `core/data` works out which days something was done, and `Calendars.kt` and `CalendarCard.kt` in `feature/habits` show it by month or by year, with streaks. Nothing is saved for it. A card on the Habits tab has the last five weeks of food, weigh-ins and workouts. The page behind it has every habit too, and each habit's own page has the same calendar as its history.

| Calendar | A day is done when | A tap on a day |
|---|---|---|
| Food | Something is logged or it is marked fasted. Marked partial, it is faded | Opens that day in the food log |
| Weigh-ins | There is a weigh-in | Adds or corrects it |
| Workouts | A finished workout has at least one set done | Opens the workout |
| A habit | It is ticked, by the owner or by itself. A part of an amount is faded | Ticks it, or types the amount |

- **Streaks are for looking at, never for scolding.** Nothing reminds the owner of one, and none is ever "lost" in words.
- Today, or this week, never ends a streak before it is over.
- Food and weigh-ins count days in a row. A partial day or a day on hold neither adds nor ends. Workouts count weeks with at least one, because nobody trains every day.
- A habit counts days, and only a missed planned day ends its streak. For a number of times a week it counts full weeks, and lets go of weeks with a pause, a hold or a new schedule in them.
- Hiding a tab hides its calendar. A habit that only repeats one of the first three isn't listed beside it.
- A day opens in its own feature through `Navigator.openLink`, because features never depend on each other. The links are in `AppLinks.kt` in `core/`.

## The weekly review
One page from the Today screen: `WeeklyReview.kt` in `core/data` collects a week, and `WeeklyReviewScreen.kt` in `app` shows it. It never works out a number itself. Each one comes from the function its own screen uses, so the two can't differ. A piece the owner hid elsewhere is hidden there too.

### What it asks and suggests
`WeekAhead.kt` in `app` puts two cards above the numbers. A week with nothing to say has one line instead.

- **Days that look low** come from `lowDays` in `core/data/LowDays.kt`: a finished day with under 60% of a usual day (the middle one of the 4 weeks before it) and under 60% of that day's target. The owner says "I missed some", which marks the day partial, or "That was all", which marks it complete. Either way it isn't asked again. Days on hold, with unknown calories or older than 4 weeks are left alone.
- **The weekly calorie update waits** up to three days for that answer (`Waits.LOW_DAYS`), and the Targets page asks the same question. The choice Off is `LOW_DAYS` on the page for automatic changes.
- **For the week ahead** collects the `weekTips` of every feature that isn't hidden, only on the newest week and never while everything is on hold. What the app already offers elsewhere (weekly calories, a lighter week, stuck lifts, weekly sets, reminder times) can be accepted here with one tap and undone. The rest is advice from the week's own numbers: protein or calories well off target, a big day to save up for, a reached goal weight, too few logged days or weigh-ins, a habit or program that asked too much for three weeks.
- A new suggestion belongs in its feature's `WeekTips.kt`, or in `weekTips` itself. Give the owner's numbers as the reason, use the same check as the feature's own card, and stay quiet about a week that says too little. Averages wait until low days are answered.
- Claude gets the questions and suggestions along with the numbers.

`WeekReady.kt` tells the owner at 9 on the first morning of a week that the last one is ready, whether or not Claude is connected.
- It comes once a week, up to three days late if the phone was off, and never for a week with nothing in it or one that was already looked at.
- It says what stood out: the best of the week and, if protein was well short, by how much. `WeekWords.kt` picks and words it, also for the top of the review. It gives no advice about a week with a day on hold, a low day that is still asked about, or fewer than four full days of food.
- Which week was told is kept in the app's settings, not in the saved data, so it is not in backups.

## What's next on Today
`habitTimes` gives the time of day of each tick, from when its record was last saved. A day that was filled in later has no time. Until there are ticks to learn from, a habit is suggested around its reminder, or 8 PM without one. Missed days never make it less likely.

## Reminders and the widget
`HabitsOutside.kt` keeps both up to date after every save, and its `HabitReceiver` gets every tick, alarm and restart. Neither needs the app to be open.

- A reminder comes at its time on days when the habit is on today's list and not done. A habit that waits for a missing target or is paused stays quiet. It goes away once the habit is done anywhere.
- One exact alarm waits for the next time. What is due is worked out from the time that alarm was set for, so a phone that was off catches up, and nothing comes twice.
- "Done" on a reminder and a tap on the widget carry their day and whether to tick or untick. So a tap just after midnight counts for the day on screen, and a double tap can't undo itself. A reminder leaves at 3 AM.
- For a habit with an amount, the reminder's button and the widget add one step, and each tap counts. The reminder stays, silently updated, until the amount is reached. A button from before the habit began or stopped counting does nothing.
- Habits that tick themselves have no "Done" button and can't be ticked on the widget.
- On a locked screen that hides private notifications, a reminder doesn't say which habit it is for.

## Reminders that find the right time
`HabitTimes.kt` in `core/data` compares each reminder with the times the habit was really done, and `ReminderTimes.kt` in `feature/habits` offers a better time or, with Do it, moves the reminder. It starts on Ask me first. See `docs/AUTOMATIONS.md`.

- **When it was done** is when the tick was saved, on the same day. Days filled in later don't count. A habit with an amount goes by the last thing counted, and a workout by its start. Weigh-ins and food go by the day's first one. Protein and calorie habits keep the time the owner set, because reaching a target is no moment of its own.
- **The usual time** is the middle one of the last 10 times in 60 days, to 5 minutes. It takes at least 5 times, with 70% of them within 45 minutes of it. Without a clear pattern nothing happens.
- **Close enough:** a reminder up to 14 minutes after the usual time, or up to 30 minutes before it, stays.
- **What the owner set stays** until there is a new pattern: only days after the reminder got its time count. An undone time isn't offered again, nor one within 30 minutes of it, and "Keep" is remembered for 4 weeks on this phone.
- **It never runs away.** After a move to a later time the next can only be to an earlier one, until the owner sets the time. Otherwise someone who acts an hour after each reminder would push it on and on.
- **Today's reminder is safe.** With Do it, a move that would skip today's reminder or bring it twice waits until it can't.
- After the phone changes time zone, earlier days don't count, because the time of a tick is saved without its zone.

## The strength score
From 0 to 100%, and never reset by a miss.

- Each time it is done: `strength × keep + (1 − keep)`. Each planned time missed: `strength × keep`.
- `keep` is 0.5 to the power of 1 / (13 × √(times per week / 7)). A daily habit gets halfway in 13 days. One miss costs it 5% of its score. A weekly habit moves by 13% each time, because otherwise it would take years to build.
- The idea and the 13 come from Loop Habit Tracker. Two things differ: planned times count one by one, and extra times always help.
- Today only counts once it is done. A pause costs nothing.
- It looks back 400 days, not counting pauses. Anything older can't move it by a whole percent.
