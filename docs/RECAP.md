# Your year in The Lab

A year or a month as cards to tap through. The sums are in `Recap.kt` in `core/data`, the words in `RecapTexts.kt` and the pages in `RecapScreen.kt`, both in `app`. Nothing is saved: correcting an old entry corrects its year too.

## Where it is
- Today has a card for it from December 26 through January (the year), and in the first 7 days of any other month (the month before). Only when something was logged then.
- On any other day: Weekly review, then "Look back further". That page lists every year and month with anything in it.
- One switch in Settings hides all of it. Tabs and pieces that are hidden have no card.

## How it counts
- **Little data.** When the first entry comes more than 30 days into a year, or 7 into a month, the first card says since when. A card without anything to say is left out.
- **Weeks trained** start with the owner's first workout ever. A week without a workout isn't held against them when it isn't over, belongs partly to another year, or had days on hold.
- **Weight moved** is weight times reps of every set that was done, without warm-ups. It uses the weight as it was logged: the number on one dumbbell, and never the body's own weight. The card says so. What it is compared with are round, well-known weights, and at least two of them.
- **Biggest jump** is the estimated max of one lift: from the best of its first workouts of the year (a third of them, at most 3) to the best after that. It takes 4 workouts. Lighter, easier and ease-back workouts are left out, because they would make the start look low.
- **Records** are the same ones that the workouts show. `RecapTest` compares them with `newRecords`.
- **Foods** with the same name are one food, counted by days. Quick adds have no name and are left out.
- **Weight** compares the first and last trend, at least two weeks apart, and doesn't call either direction good.
- **Lifter type** needs 10 workouts, and only a year has one. The rules are in `LifterType`: the first that fits is the type, and the next one is mentioned.
- **The idea for next year** is the muscle with the least work, where helping in another lift counts half. It needs 100 sets.

## Cards for friends
The share button on a card makes a picture of it (`toShare` in `RecapTexts.kt`, and `ShareCards.kt` in `core/`). Friends read "I" where the card says "you", which only works for words at the start of a line. Words about the app, the average calories and the idea for next year stay off it.

## Adding a card
A card with a weight on it needs `withoutWeights`, or the switch for that would do nothing and still show it. Use `forFriends` when not every line is for others.

Add its sums to `Recap`, and a function that makes a `RecapCard` to `cards()`. Return `null` when there is nothing to say. The page, the marks at the top and the text for Claude follow from that list. Never write about what was missed: it is a look back, not a report.
