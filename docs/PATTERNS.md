# What works for me

A page that looks for what the owner's better workouts and on-target days have in common. The sums are in `Patterns.kt` in `core/data`, the words in `PatternTexts.kt` and the page in `PatternsScreen.kt`, both in `app`. Nothing is saved: everything is worked out again from the last half year each time, so correcting an old entry corrects the patterns too.

## What is compared
**Better workouts.** Each lift's best set (its estimated max) is compared with the same lift in the one or two workouts before and as many after. The workout's score is the average over its lifts.

- Both sides are needed because the owner gets stronger. Looking only back would make everything that is different lately look good. So the newest workout has no score until its lifts are done again.
- A lift is the same only in the same routine, for the same planned reps and percentage. Otherwise a light day would count as a bad one.
- More than 10% less weight than around it was light on purpose, and is left out. So is anything more than a quarter off, or further than 6 weeks away.
- Workouts from a lighter week, and those made easier with "Not feeling it", are left out too. They still count as a workout the day before.
- Bodyweight exercises count by reps, when nothing was added. Timed and distance ones don't count.
- Compared by: carbs, protein and calories the day before, a rest day before, how the owner slept, the time it started, and each habit the owner ticks, the day before.

**Days on the calorie target.** The same rule as the habit that ticks itself: within 10%, everything logged. Each day is compared with the two weeks around it, so that a good month doesn't make everything in it look good. Compared by: a workout that day, weekends, and a weigh-in that day.

- Amounts and times are split at the owner's own middle one, rounded. The split is never chosen to make a pattern look better.
- Sleep is the answer to "How do you feel?" on the day of the workout. Many answers are the same number, so it is split where the two sides are most equal. It is left out until there is one, and only asked before training: afterwards, a good workout could be what makes a night look good.
- A day that is missing, marked partial or has unknown values is left out, never counted as low.
- A habit is only looked at the day before. On the day itself, a good workout could be what led to the habit.
- What belongs to a tab or piece the owner hid is left out.

## When something is a pattern
With enough comparisons, chance always finds something. So:

- Both sides need at least 8 workouts or days.
- A rank-sum test (Mann and Whitney) says how likely chance is, and Benjamini and Hochberg's method makes it stricter for each extra comparison on the page. Early patterns are those where at most 20% are expected to be wrong. "Holds up well" is 2%, with at least 12 on both sides.
- The difference must be worth something: 1% for lifts, 10 points for days on target.
- The averages, the order and the counts on the page must point the same way.
- Two patterns that are often there at the same times say so, because nobody can tell which one matters.
- `PatternsTest` runs all of it on pure noise: about 1 in 6 made-up owners get an early pattern, and fewer than 1 in 100 one that holds up. Run it after changing a rule, and keep it like that.

The page also lists what made no clear difference, because that is an answer too. It never says that one thing causes another. To find that out, its last card leads to a real experiment: see `docs/EXPERIMENTS.md`.

## Adding a comparison
Add a `Factor`, its test in `Patterns.kt` and its words in `PatternTexts.kt`. Each one makes every other pattern harder to find, so add only what the owner would act on, and only what is known before the workout. Of "How do you feel?" only sleep is compared: sore muscles and energy are how the owner is, not something to do.
