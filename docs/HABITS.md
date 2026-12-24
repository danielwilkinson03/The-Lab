# Habits

How habits are saved, scored and ticked. Read this before any habit work. The code is in `core/data`: `HabitKinds.kt` has what is saved, `Habits.kt` has every sum. The screens are in `feature/habits`.

## What is saved
- `HABIT` is a `VersionedKind`: name, schedule, what ticks it, and whether it is paused. A change adds a version from today with the same `habit_id`, so past days keep the schedule they had. Save through `saveHabit`. Nothing is planned ahead: a version with a later date comes from a clock that was wrong, and applies at once.
- `HABIT_CHECK` is one tick by the owner, for one habit on one day. Save through `setHabitDone`, from any screen, widget or notification. It is safe to repeat.
- Nothing else. The strength score, the missed days and automatic ticks are worked out each time by `habits(today)`, or `habit(id, today)` for one with its whole history. So correcting a food entry also corrects the tick.
- Habits can't be deleted, only paused, because they are history.
- They stay on the phone. The sync doesn't send them until piece H3 adds them to `docs/SYNC_FORMAT.md` and the relay.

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

## The strength score
From 0 to 100%, and never reset by a miss.

- Each time it is done: `strength × keep + (1 − keep)`. Each planned time missed: `strength × keep`.
- `keep` is 0.5 to the power of 1 / (13 × √(times per week / 7)). A daily habit gets halfway in 13 days. One miss costs it 5% of its score. A weekly habit moves by 13% each time, because otherwise it would take years to build.
- The idea and the 13 come from Loop Habit Tracker. Two things differ: planned times count one by one, and extra times always help.
- Today only counts once it is done. A pause costs nothing.
- It looks back 400 days, not counting pauses. Anything older can't move it by a whole percent.
