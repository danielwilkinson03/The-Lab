# The Lab
Wellness and self-improvement app for diet and macro tracking, weightlifting, and habit-building. Native Android app; the test device is a Pixel 9 Pro. No other platform for now.

Five tabs so far. Food can be logged: search (USDA foods, kept on the phone), barcode scanning, reading a nutrition label with the camera, a photo that Claude estimates, usual foods and meals, custom foods, menus of the owner's restaurants, recipes (which can be changed for one time only), quick add, copying and undo. A timeline shows the day hour by hour; a tap on an empty hour adds food there, and foods held down can be moved, copied or deleted together. A meal eaten on most days comes up in a notification at its usual time, and one tap logs it. Meals can be planned up to a week ahead and logged with one tap. Today leads with the most likely next step, learned from the times things are usually done, and shows what's left to eat, as a Home Screen widget does. The owner chooses which cards, charts and tools are on Today, and drags them into order. Holding the app's icon offers Scan food, Weigh in and Start workout, and a Scan button can go in Quick Settings. When logging a food, one tap fills in the amount that reaches the day's protein, carbs or calories. Finish my day suggests dinners and snacks from the owner's own foods, sized to what's left. Bulk, cut and maintain phases set targets that update themselves each week, and training and rest days can have their own, typed by hand or suggested by Claude. Calories can be saved up for a big day, with the total of the week unchanged. A planner shows the whole cycle with the weight to expect and a lifting program for each block. Weight works: weigh-ins, trend and chart. The Workouts tab has the exercise library, cardio with its time, distance, incline and level, programs (any split, order and set scheme), the workout screen, where one tap logs a set and the rest timer runs on the lock screen, a mode for a phone propped up by the rack that shows the next set in huge type and logs it with a tap anywhere, next weights suggested by the owner's own rule, rest times that learn from the sets, a lighter week suggested when several lifts are stuck, other reps or a variation when one is, lighter weights that build back up after time off, plates and warm-ups for the owner's gyms, workouts planned for one day, one tap to go around a taken machine, a different gym that swaps everything it can't do, a shorter version of a workout when time is tight, a new weight for the sets left when one is well off the plan, an easier one on a rough day, a new place in the week for a missed workout, the history, records and weekly sets of finished workouts, with goals per muscle that the program editor also checks, weekly sets that go up or down by one with progress, and strength goals with a forecast. Habits work: check-off, daily amounts such as 8 glasses, schedules, a strength score, and habits that tick themselves. They can remind you, at a time that follows when you really do them, and be ticked from the reminder or a Home Screen widget. Calendars show by month or year when food was logged, weigh-ins, workouts and each habit, with streaks, and a tap on a day opens it. On the first morning of each week a notification says that the weekly review is ready, and one button asks Claude to go through it. The review asks about days that look low, which the calorie update waits for, and suggests what to change for the week ahead, often with one tap. "What works for me" finds what the better workouts and on-target days have in common. One page in Settings holds a choice for everything automatic, and lists what it changed, with Undo. One switch on Today for being sick, traveling or swamped puts habits, targets and the program on hold until the owner is back. Past food, weigh-ins and workouts can be imported from MacroFactor's export files. Storage, backup, restore and the sync to Claude's relay are built, but the relay is not online.

Kotlin and Jetpack Compose. Needs JDK 21 and the Android SDK (platform 37.2).

## Commands
- Test: `./gradlew testDebugUnitTest lintDebug` (run before every commit)
- One module only: `./gradlew :feature:food:testDebugUnitTest`
- Build: `./gradlew :app:assembleDebug`. The debug app installs beside the real one as "The Lab (test)", so it can't touch real data.
- See it working: the tests save pictures of the screens at Pixel 9 Pro size in each module's `build/screenshots/`. Open them after any visual change.
- After adding or updating a package: `./gradlew lockDependencies --write-locks`, and commit the changed `gradle.lockfile`s.
- No Android SDK, or Google's downloads are blocked? Push the branch. GitHub runs all of the above, then taps through the release app and uses it for several made-up days on a simulated Pixel 9 Pro. Results land in the `ci-screenshots` branch in a folder named after yours: `pictures/`, and `reports/` with test results, lint and any lock files that need committing.
- Sync between the app and the real relay code (needs Node 22 or newer): `scripts/test_sync.sh`. Run it after changing `claude/`, `relay/` or `core/data/`. Without it, `RealRelayTest` is skipped.
- Putting the relay online: the Relay workflow does it on `main` with `scripts/deploy_relay.py`, once the owner has added its secrets. `docs/CLAUDE_CONNECTOR.md` has the details.
- Relay (needs Node 22 or newer), from `relay/`: `npm ci`, then `npm run check` and `npm test`. Run both before committing a change there.

## Layout
- `app/`: the frame around everything: the tab bar, the Today and Settings screens, the weekly review of all tabs with its notification (`WeekReady.kt`) and its suggestions (`WeekAhead.kt`), the page with patterns across them, the inbox for Claude's suggestions, the backups, the import from MacroFactor (`macrofactor/`), how one screen replaces another (`ScreenMotion.kt`: tabs at once, pages in 120 ms, because the owner dislikes slow fades), and the list of features in `MainActivity.kt`.
- `core/`: what features share. `LabFeature` is the contract for a tab; `OnePerApp` keeps the one of something the whole app shares, and `Background` runs work that outlives a screen (use them, or that work leaks into the next test; one that holds `mutableStateOf` and is also used in the background must be made in `keepUpToDate`, or opening the app can crash); `data/` holds everything the owner logs, and the sums shared by screens and Claude; `ui/` has the theme and the shared page, card, buttons, switch row, choice row, chips, progress bar, chart and number pad, plus `rememberSaved` for reading saved data in a screen, `rememberNotificationPermission` for asking to show notifications, and `confirmLeaving` for forms. Build screens from these; `SampleScreensTest` shows them in use. Macro colors come from `LabTheme.macros`.
- The look is black graph paper with chalk white, big narrow numbers and gym-plate colors. It lives in `LabTheme.kt` and the shared pieces, so a screen built from those gets it by itself. Never set a color, font or corner size in a feature: use `MaterialTheme` and `LabTheme.macros`, `MaterialTheme.shapes.small` for a Material button that isn't one of ours, and `labChipColors(selected)` for a loose chip. Progress is a `LabBar`, or a `LabRing` for the one number a page is about. The fonts are Barlow and Barlow Condensed, with their license in `core/licenses/`, next to that of the icons.
- Every tab has its own color (`LabHue.kt` in `core/`), set by `hue` in its feature: under its page titles, and on its icons, also on Today and in other tabs. Get it with `LabTheme.hue`, for icons and lines only. The app gives it to every screen and Today card, so a test of one screen by itself shows chalk instead. Use `LabHued` where a page shows another tab's things, and `LabHue.PINK` for whatever offers Claude.
- Icons for cards, buttons and menus are in `LabIcons.kt` (in `core/`). Give one to a card that leads somewhere or that a main page is made of, to buttons that add, change or open something, to a `LabTile` (one of several ways to go on, side by side) and to every `LabMenuItem`. Leave them off cards in a long list and off plain answers such as "Not now".
- Motion is in `LabMotion.kt` (in `core/`): short, subtle, and never something to wait for. It never changes the room something takes, so no button moves away from under a finger. The shared pieces move by themselves; in a feature, use `changing` for a color that a tap changes, `popsWhen` for a tick, `comesIn` for what shows up on an open page, `rememberNewRows` for rows added to a list and `LabTurn` for days or months. Don't write other animations or durations.
- What the owner can put on Today is a `TodayCard` (in `core/`), listed in a feature's `todayCards`, or in `cardsOf` (`TodayLayout.kt` in `app/`) when it belongs to no tab. Never change a released card's id. Only cards with `startsOn` are there until the owner adds more, so leave it out for something new unless everyone needs it. What must be seen or done without the card goes in its `whenOff`. Every card's height should hardly change once its data is read.
- The "Next" card on Today (`NextCard.kt` in `app/`) picks one step from the `nextSteps` of every feature. How likely each is comes from `usualTime` in `core/data/UsualTimes.kt`, which learns from what was logged and saves nothing. A new kind of step belongs in its feature's `Next.kt`, with an Undo if one tap saves something.
- What the weekly review suggests comes from the `weekTips` of every feature, and its question about low days from `LowDays.kt` in `core/data/`. `docs/HABITS.md` says what belongs there.
- A screen to read from across a room shows its number with `LabGiant` (in `core/`). When its key is a `WholeScreen`, it also takes the place of the tab bar, and needs its own way back.
- `LifePauses.kt` (in `core/data/`) is the switch for being sick, traveling or swamped. Anything new that plans, reminds or counts a day as missed must ask it. `docs/SAVED_DATA.md` says how.
- `AskClaudeButton` (in `core/`) shares a page's numbers with Claude. Give every new main screen one, and build its text from the same functions as the page. `BuildWithClaudeButton` asks Claude to make something, such as a program.
- `claude/`: the sync to the owner's relay and the Claude connection screen. `ClaudeSync` does the work, `Outgoing.kt` lists every field that may leave the phone, and `SyncJob` runs it in the background.
- `core-testing/`: test helpers, including `saveScreenshot` and the Pixel 9 Pro screen size.
- `feature/food`, `feature/weight`, `feature/workouts`, `feature/habits`: one module per tab. In `feature/food`, `library/` finds foods, `custom/` holds the owner's own foods and recipes (`RecipeOnce` is a recipe changed for one time: only its log entry is saved, without a `food_id`, so logging it again keeps its numbers), `restaurants/` holds menus added from a file, `log/` saves and shows what was eaten (`Timeline.kt` is the day hour by hour, with what is planned in it), `label/` reads nutrition labels, `photo/` shares a photo of a meal with Claude, `today/` works out what's left for the Today screen, the widget, the amounts that fill it (`Fill.kt`) and the meals that finish the day (`Finish.kt`), `targets/` has the phases, the daily targets and the page that saves for a big day (sums in `BigDay.kt` in `core/`), `plan/` holds food planned ahead (read it with `plannedMeals` and `upToDate`, log it with `FoodLog.log`), and `usual/` brings up regular meals in a notification; open its screens with the keys in `FoodScreens.kt` and `MyFoods.kt`, and make every change to the log through `FoodLog`, which gives each one an Undo. In `feature/workouts` each piece has its own package. Features never depend on each other, so each can be built in its own branch. To open another feature's screen, use `Navigator.openLink` with a link from `AppLinks.kt`.
- `food-data/`: the script and word lists that make the food database in `feature/food/src/main/assets/`, and the script that makes a restaurant menu file.
- `label-reader/`: the script that makes the label reader's two models in `feature/food/src/main/assets/label-reader/`.
- `build-logic/`: build settings shared by all modules. Package versions are in `gradle/libs.versions.toml`.
- `docs/PRODUCT.md`: what this is for and how to settle a product question. Read before adding or changing a feature.
- `docs/SECURITY.md`: what must stay safe. Read before touching saved data, permissions, sign-in, network code or build automation.
- `docs/CLAUDE_CONNECTOR.md`: how Claude reads the app's data and proposes changes (the relay and the sync are built). Read before building saved data, sync or anything that uses Claude.
- `docs/SAVED_DATA.md`: how to save and read data, and the steps for changing what is saved. Read before any feature that logs or shows something.
- `docs/FOOD_DATA.md`: where food numbers come from and how to refresh them. Read before changing food search, barcode lookup or the food database.
- `docs/LABELS.md`: how nutrition labels are read, how well, and why its package must not simply be updated. Read before changing label reading or updating `onnxruntime`.
- `docs/WORKOUTS.md`: how the lifting pieces fit together, what they save, and the exercise list. Read before any lifting work.
- `docs/AUTOMATIONS.md`: how a feature that changes things by itself follows the owner's choice (Do it, Ask me first, Off), and how changes are listed and undone. Read before building one.
- `docs/HABITS.md`: how habits are saved, scored and ticked automatically. Read before any habit work.
- `docs/PATTERNS.md`: how "What works for me" compares workouts and days, and what keeps chance out of it. Read before adding something to compare.
- `docs/SYNC_FORMAT.md`: the exact records, units and rounding shared by the app and the relay. Read before building saved data or sync, or changing how a number is worked out.
- `relay/`: the small private server Claude reads from. `fixtures/` holds made-up data with its right answers, for the app's tests too. After changing `make_fixture.py`, run `python3 fixtures/make_fixture.py`.

## Hiding features
- The owner can hide any tab in Settings. Give each optional piece of a feature its own switch: list it in the feature's `parts`, and draw it only when `isShown(part)`.
- Hiding only changes what is on screen. It never deletes or stops saving anything.

## Widgets
- Use Android's own `RemoteViews`, not Glance: Glance brings in packages and permissions the app doesn't need.
- Never rename or move a released widget class. Android would remove the widget from the owner's Home Screen.
- Colors and the background for every widget are in `core/src/main/res`. Keep them the same as in `LabTheme.kt`. Widgets can't use the app's fonts, so their numbers and titles use Android's own `sans-serif-condensed`. Put the button that adds it in Settings with `AddWidgetCard`.
- To open a screen from a widget, use `openAppAt` and answer its link in the feature's `screenAt`.

## Shortcuts
- A feature lists what holding the app's icon offers in `shortcuts`, and answers each link in `screenAt`. Never change a released shortcut's id: the owner may have put it on the Home Screen.
- Their look is decided in one place, `shortcutIcon` in `core/`. Android keeps the old look until the app is opened.
- Never rename or move `ScanTile`, for the same reason as a widget.

## Merging
Finished pull requests line up and are checked at the same time, instead of each waiting for the one before.
- Keep a pull request a draft while you work on it. When it's finished and reviewed, run `python3 scripts/merge_line.py join`. It merges main and every pull request already in the line into your branch. Run the tests, push, and mark yours ready, so that the next one lines up behind it.
- When its checks pass, run `python3 scripts/merge_line.py merge <PR>`. It merges only if exactly what main would become has passed every check, so when a pull request ahead of yours lands first, yours needs no second run.
- Never merge another way, and never squash: that hides which changes your branch already includes, and everyone behind has to start over.
- Yours may pass before the ones ahead of it. Merge it anyway: they land with it.
- If a pull request in the line needs a fix, push the fix, and tell the threads behind it to run `join` again. If it can't be fixed quickly, make it a draft again; those behind it must then rebuild their branch without it. The script refuses a branch that includes an outdated or withdrawn one.
- Push to a branch only when there is something to check. GitHub runs a limited number of jobs at once, and every push takes five.

## Releases
- Every merge to `main` that passes is signed and published as a GitHub release. The phone installs it over the old version and keeps its data.
- Before publishing, GitHub installs the new version over the last published one on a simulated phone and compares every saved record (`scripts/update_check.py`). It fails if anything logged is lost or changed; new fields and kinds are fine. Fix the app when it fails, not the check.
- `scripts/phone_check.py` taps through the app and logs the data that the next version is tested with. When a feature saves something new, log one there.
- `scripts/week_check.py` restores over a year of made-up history and uses the app for several days: midnight, automatic backups, a whole workout, targets by day, the weekly review, being stopped mid-use and coming back after two weeks off. When something depends on time or a long history, check it there.
- Never change the `applicationId` or the signing key. Either one would force an uninstall, which erases everything logged.
- The key is the `SIGNING_KEY` GitHub Actions secret. `scripts/sign_release.sh` checks it before anything is published.

## Rules
- Never ship a change that loses or silently alters logged food, workouts, habits or body measurements.
- Any change to how data is saved needs a migration and a test that loads data saved by the previous version. Follow the steps in `docs/SAVED_DATA.md`.
- Keep all of the user's data private: store it on the phone, and never send it to an outside service without the owner's OK. No analytics, ads or trackers.
- This repo is public. Never commit anything personal: names, emails, locations, or real food, workout, habit or body data. Tests and screenshots use made-up data.
- Never commit secrets, API keys, or passwords. Use environment variables or GitHub Actions secrets.

## Keeping this file current
- When a change alters commands, layout, or rules, update this file in the same commit/PR.
- Delete lines that reference files or commands that no longer exist.

## Owner
- The owner is not a developer. After any build or test, summarize in plain English: what ran, whether it passed, and anything the owner must check on the real phone.
