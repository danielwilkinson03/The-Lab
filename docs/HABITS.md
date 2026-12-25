# Habits

How habits are saved, scored and ticked. Read this before any habit work. The code is in `core/data`: `HabitKinds.kt` has what is saved, `Habits.kt` has every sum. The screens are in `feature/habits`.

## What is saved
- `HABIT` is a `VersionedKind`: name, schedule, what ticks it, and whether it is paused. A change adds a version from today with the same `habit_id`, so past days keep the schedule they had. Save through `saveHabit`. Nothing is planned ahead: a version with a later date comes from a clock that was wrong, and applies at once.
- `HABIT_CHECK` is one tick by the owner, for one habit on one day. Save through `setHabitDone`, from any screen, widget or notification. It is safe to repeat.
- `HABIT_REMINDER` is the time to remind of one habit. Save through `setHabitReminder`. It isn't history, so it has no versions.
- Nothing else. The strength score, the missed days and automatic ticks are worked out each time by `habits(today)`, or `habit(id, today)` for one with its whole history. So correcting a food entry also corrects the tick.
- Habits can't be deleted, only paused, because they are history.
- The sync sends what came of each habit, never these records. See Habits in `docs/SYNC_FORMAT.md`.

## Schedules
- **Weekdays**, all seven for every day. Each planned day that passes without a tick is missed.
- **Times a week**, on any days. No single day is ever missed. Only a full week can fall short, and only once it is over. A week with a pause or a new kind of schedule in it is let go.
- Weeks start on the day the owner chose in Settings.

## Ticking itself
| `auto` | A day is done when |
|---|---|
| `protein` | The food logged reaches that day's protein target, on a partial day too |
| `calories` | The calories are within 10% of that day's target, above or below, with nothing unknown and the day not marked partial |
| `food_logged` | Something is logged or the day is marked fasted, and it isn't marked partial |
| `weigh_in` | There is a weigh-in |
| `workout` | A finished workout has at least one set done |

- Protein and calories use the target the food screens show for that day, which is `every_day`. When training day targets reach those screens, change `Habits.kt` in the same pull request.
- A day without the target it needs is never missed.
- Days from before the habit was made don't count. The owner's earlier ticks stay when a habit becomes automatic.

## Weeks
`habitWeeks` gives each habit week by week, for the weekly review and for Claude.

- Each day is done, extra (done without a plan, such as on a pause), missed, or nothing. A habit for a number of times a week has no extra days: each one counts toward the number.
- A week goes by the schedule it had at its end, and its strength is the score of the next morning. For the week that is still going on, it is today's score.
- Weeks look back with what is known now, so a tick filled in later counts.

## The weekly review
One page from the Today screen: `WeeklyReview.kt` in `core/data` collects a week, and `WeeklyReviewScreen.kt` in `app` shows it. It never works out a number itself. Each one comes from the function its own screen uses, so the two can't differ. A piece the owner hid elsewhere is hidden there too.

## Reminders and the widget
`HabitsOutside.kt` keeps both up to date after every save, and its `HabitReceiver` gets every tick, alarm and restart. Neither needs the app to be open.

- A reminder comes at its time on days when the habit is on today's list and not done. A habit that waits for a missing target or is paused stays quiet. It goes away once the habit is done anywhere.
- One exact alarm waits for the next time. What is due is worked out from the time that alarm was set for, so a phone that was off catches up, and nothing comes twice.
- "Done" on a reminder and a tap on the widget carry their day and whether to tick or untick. So a tap just after midnight counts for the day on screen, and a double tap can't undo itself. A reminder leaves at 3 AM.
- Habits that tick themselves have no "Done" button and can't be ticked on the widget.
- On a locked screen that hides private notifications, a reminder doesn't say which habit it is for.

## The strength score
From 0 to 100%, and never reset by a miss.

- Each time it is done: `strength × keep + (1 − keep)`. Each planned time missed: `strength × keep`.
- `keep` is 0.5 to the power of 1 / (13 × √(times per week / 7)). A daily habit gets halfway in 13 days. One miss costs it 5% of its score. A weekly habit moves by 13% each time, because otherwise it would take years to build.
- The idea and the 13 come from Loop Habit Tracker. Two things differ: planned times count one by one, and extra times always help.
- Today only counts once it is done. A pause costs nothing.
- It looks back 400 days, not counting pauses. Anything older can't move it by a whole percent.
