# Security principles

## Who uses it and where it runs
One person, on their own Android phone. Friends have their own copy of the app on their own phones, and the owner never gets anything from it.

## What matters most
1. Never losing or changing the history of food, workouts, habits and body measurements. It can't be recreated.
2. Keeping all of that data private.

## What could go wrong, and the rule for each
- **An update wipes or corrupts history.** Test every change to saved data against data from the previous version.
- **The only copy is lost.** The first version that saves data includes a way to export and re-import all of it. <!-- verify --> Built: `docs/SAVED_DATA.md`. The app also saves a copy by itself on the phone, which helps with damaged data but not with a lost phone. Android's habit of deleting a damaged data file is switched off.
- **Personal data ends up in the code.** This repo is public. Never commit real entries, exports, screenshots of real data, names, emails or locations.
- **The repo shows where the owner eats.** Restaurant menus are files the owner opens in the app, made outside this repo. Tests use made-up restaurants.
- **An automatic backup ends up somewhere else.** It stays in the app's own storage, out of Google's cloud backup and out of reach of other apps. Sending it anywhere needs the owner's OK.
- **A key or password leaks.** Keep them in environment variables, GitHub Actions secrets or the relay's own secrets in Cloudflare, never in code, in build logs or inside the installable app file. The logs of this public repo are public, so Cloudflare publishes the relay itself: `scripts/deploy_relay.py` refuses to run on GitHub.
- **Data goes to an outside service unnoticed.** No analytics, ads or trackers. An outside service, such as a food database, needs the owner's OK first, and then gets only the search text or barcode.
- **A barcode lookup says too much.** The owner approved Open Food Facts for barcodes that the phone doesn't know. It gets the barcode and nothing else: no search text, name, amount or contact address. `OpenFoodFactsTest` checks the whole request.
- **An export from another app is left lying around.** An import reads the files on the phone and sends nothing. It makes one copy in the app's own storage while reading, and deletes it right after.
- **A typed meal says too much.** The page shows the whole text that gets shared, with any of the owner's foods and the numbers left that day. Nothing is sent without a tap on Share. `TypeMealTest` checks it word by word.
- **A photo of a meal shows or says too much.** The owner takes or picks each one, sees it with the whole text beside it, and shares it from Android's share sheet. Nothing is sent without that tap, and never by the app itself or the relay. The app shares a new, smaller copy, without the place, time and camera that phones write into photos. That copy stays in the app's cache, out of backups, and is deleted when the app or the photo page next opens after an hour. `MealPhotoProvider` lends out that one folder and nothing else. `PhotoMealTest` checks the copy and what is shared.
- **A card for friends says too much.** The owner sees the exact picture first, chooses what is on it, and picks who gets it in Android's share sheet. Nothing is sent without that tap. Notes are never on it, and weights can be left off everywhere at once. A photo behind it is drawn anew, so its place, time and camera stay behind. The picture sits in the app's cache, out of backups, and is deleted when the app opens, or another one is sent, after an hour. `ShareCardProvider` lends out that one folder and nothing else. `ShareCardsTest` checks what is sent.
- **The camera sees something private.** The app's own camera is on only while the barcode scanner or the label reader is open. Pictures are read on the phone and never saved or sent. Google's own barcode reader (ML Kit) was ruled out because it reports usage to Google. The label reader runs on ONNX Runtime, whose newer versions report usage to Microsoft: it stays on a version without that, and `TextReaderTest` checks (`docs/LABELS.md`).
- **The copy Claude reads is exposed or changes history.** Follow the security section of `docs/CLAUDE_CONNECTOR.md`. The owner approved this one copy; each part gets real data only after that part's checks in the design pass. Claude can only propose changes. With Workouts switched on it also has the first and last day of each lighter week and which workouts were made easier for a day, and nothing about why. The same goes for each pause for sickness, travel or busy weeks: its days, never which of the three it was.
- **A suggestion for training changes more than it shows.** The screen lists every value that would change and every exercise that would be added. Workouts planned for one day are copied to the relay like programs, under the same switch and without notes.
- **A web page with a recipe misleads Claude.** Claude opens the page in the chat, not the app or the relay. What comes of it is a suggestion that shows every ingredient and saves nothing until approved.
- **Amounts of habits go to Claude's copy.** What was counted each day, the daily amount and its unit go along with the habits, only while Habits is switched on for Claude.
- **Planned big days go to Claude's copy.** Only the day and the number of calories, only while goals are switched on for Claude. The app never asks what the day is for.
- **Water, planned meals, own foods and recipes go to Claude's copy.** They follow the Food switch. A barcode never goes along. Strength goals, weekly set goals and the lighter days after time off follow the Workouts switch.
- **A reminder shows too much on the lock screen.** It names the habit there only if the phone is set to show private notifications while locked. Its one button ticks that habit or adds to it, and nothing else.
- **A usual meal shows too much on the lock screen.** Its notification says what the meal is there only if the phone is set to show private notifications while locked. Its button logs exactly the food it shows, or takes that back, and nothing else.
- **The news of a week shows too much on the lock screen.** It says there only that a week is ready, unless the phone is set to show private notifications while locked. Its button opens the request to Claude, and nothing is shared before the owner has seen it and tapped Share.
- **The lock screen shows too much.** The rest timer names the next exercise there only if the phone is set to show private notifications while locked. Otherwise it shows just the time. Its buttons can add time, skip a rest, or tick the set it shows, and nothing else.
- **The Scan button in Quick Settings gets around the lock.** On a locked phone it asks to unlock first, because the scanner opens on top of the food log.
- **The app's internet permission gets used for something else.** Two addresses may be contacted: the owner's own relay, by `claude/` and only after the owner connects it, and Open Food Facts, by `OpenFoodFacts.kt` in `feature/food`. A test lists every permission. Any other address needs the owner's OK, as above. The update buttons in Settings only open the phone's browser: the app doesn't look for updates itself.
- **A bad outside package gets in.** Pin versions with a lockfile, and add a package only when it's needed.

## Accepted risks
- The code and any downloads are public, because public repos avoid GitHub's limits on automated build time.
