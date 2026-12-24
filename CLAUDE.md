# The Lab
Wellness and self-improvement app for diet and macro tracking, weightlifting, and habit-building. Native Android app; the test device is a Pixel 9 Pro. No other platform for now.

This is a starter file. No Android code exists yet; expand it in the same PR as the first real build.

## Commands
- Install: not set up yet
- Build: not set up yet
- Test: not set up yet (once it exists, run before every commit)
- Run: not set up yet
- See it working: no way yet. The first build must add a command that renders the app's screens at Pixel 9 Pro size and saves pictures, so Claude can check them without the owner's phone.
- Relay (needs Node 22 or newer), from `relay/`: `npm ci`, then `npm run check` and `npm test`. Run both before committing a change there.

## Layout
- `docs/PRODUCT.md`: what this is for and how to settle a product question. Read before adding or changing a feature.
- `docs/SECURITY.md`: what must stay safe. Read before touching saved data, permissions, sign-in, network code or build automation.
- `docs/CLAUDE_CONNECTOR.md`: how Claude reads the app's data and proposes changes (the relay is built, the app side is not). Read before building saved data, sync or anything that uses Claude.
- `docs/SYNC_FORMAT.md`: the exact records, units and rounding shared by the app and the relay. Read before building saved data or sync, or changing how a number is worked out.
- `relay/`: the small private server Claude reads from. `fixtures/` holds made-up data with its right answers, for the app's tests too. After changing `make_fixture.py`, run `python3 fixtures/make_fixture.py`.

## Rules
- Never ship a change that loses or silently alters logged food, workouts, habits or body measurements.
- Any change to how data is saved needs a migration and a test that loads data saved by the previous version.
- Keep all of the user's data private: store it on the phone, and never send it to an outside service without the owner's OK. No analytics, ads or trackers.
- This repo is public. Never commit anything personal: names, emails, locations, or real food, workout, habit or body data. Tests and screenshots use made-up data.
- Never commit secrets, API keys, or passwords. Use environment variables or GitHub Actions secrets.

## Keeping this file current
- When a change alters commands, layout, or rules, update this file in the same commit/PR.
- Delete lines that reference files or commands that no longer exist.

## Owner
- The owner is not a developer. After any build or test, summarize in plain English: what ran, whether it passed, and anything the owner must check on the real phone.
