# What the app does by itself

Read this before building anything that changes the owner's data, plan or targets without being told to each time. The code is in `core/src/main/kotlin/com/thelab/core/data/Automations.kt`, and the page is `AutomaticScreen.kt` in `app/`, opened from Settings.

For each automatic feature the owner picks **Do it**, **Ask me first** or **Off**. The page also lists every change, with its reason, and Undo where it still can.

## Joining in
1. Describe it once, and list it in the feature's `automations`. That puts it on the page.
   ```kotlin
   val REST_TIMES = Automation("rest-times", "Rest times", "Makes rest longer or shorter, based on your last sets.")
   ```
   - The `id` (8 to 64 letters, digits, `-` or `_`) is saved, so never change it once released.
   - It starts on Ask me first. Pass `usual` only when the owner agreed that it happens by itself.
   - Leave `DO_IT` out of `modes` for what must never happen without a tap, or isn't built yet.
2. Read the choice with `modeOf(REST_TIMES)`, in the same `read` or `watch` as the rest of the screen.
   - `OFF`: suggest nothing and change nothing.
   - `ASK`: show the suggestion where it matters, with its reason and a button to accept it.
   - `DO_IT`: make the change, and show on the feature's own screen that it happened.
3. Make the change inside `store.edit { ... }`, with one of these. Both save the change and its line in the list together.
   ```kotlin
   doItself(REST_TIMES, "Bench press rest from 2:00 to 2:30", "Your reps dropped by 3 between sets.", now) { ... }    // without asking
   doWhenAsked(REST_TIMES, title, why, now) { ... }                                                                    // after a yes
   ```
   - `doItself` does nothing unless the owner chose Do it, so a wrong check elsewhere can't get around the choice.
   - Look inside the block whether the change is still needed. A job can run twice, and a button can be tapped twice.
   - A block that changes nothing isn't listed. Everything saved in the block counts, so put nothing else in it.
   - `title` says what changed, with the old and new value. `why` gives the numbers behind it.

## Undo
Undo needs no code: every record saved in the block is remembered as it was before and after.
- It puts back all of a change or nothing, and only while each record is still as the change left it. What the owner did since is never overwritten.
- For goals, targets, programs and habits, past days keep what applied on them. A version that has started is followed by one like the version before it, from today. The first version ever has nothing to go back to.
- A workout that is going on changes with every set, so Undo in the list soon stops being possible. Give such a feature its own Undo in the workout.
- Don't repeat what was undone: `automaticChanges(today, limit, REST_TIMES)` gives the feature's own changes, and `data.undoneAt` says which.

## Never
- Touch a set that is done, food already logged, or the saved program, unless the owner agreed to exactly that.
- Log food without a tap. That is why usual meals (`usual/` in `feature/food`) have no Do it: they come up in a notification, and `doWhenAsked` logs them.
- Mark a day as partly logged without asking. That is why `LOW_DAYS` has no Do it.

## Saved
`automation_choice` holds one choice per automation, `automatic_change` one line per change. Both are in backups and neither leaves the phone. A change holds copies of other records: when a new data version rewrites the saved JSON of a kind, rewrite the copies in `touched` too.
