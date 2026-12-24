# Security principles

## Who uses it and where it runs
One person, on their own Android phone.

## What matters most
1. Never losing or changing the history of food, workouts, habits and body measurements. It can't be recreated.
2. Keeping all of that data private.

## What could go wrong, and the rule for each
- **An update wipes or corrupts history.** Test every change to saved data against data from the previous version.
- **The only copy is lost.** The first version that saves data includes a way to export and re-import all of it. <!-- verify --> Built: `docs/SAVED_DATA.md`. Android's habit of deleting a damaged data file is switched off.
- **Personal data ends up in the code.** This repo is public. Never commit real entries, exports, screenshots of real data, names, emails or locations.
- **A key or password leaks.** Keep them in environment variables or GitHub Actions secrets, never in code, in build logs or inside the installable app file.
- **Data goes to an outside service unnoticed.** No analytics, ads or trackers. An outside service, such as a food database, needs the owner's OK first, and then gets only the search text or barcode.
- **The copy Claude reads is exposed or changes history.** Follow the security section of `docs/CLAUDE_CONNECTOR.md`. The owner approved this one copy; each part gets real data only after that part's checks in the design pass. Claude can only propose changes.
- **The app's internet permission gets used for something else.** Only the owner's own relay may be contacted, by `claude/`, and only after the owner connects it. A test lists every permission. Any other address needs the owner's OK, as above.
- **A bad outside package gets in.** Pin versions with a lockfile, and add a package only when it's needed.

## Accepted risks
- The code and any downloads are public, because public repos avoid GitHub's limits on automated build time.
