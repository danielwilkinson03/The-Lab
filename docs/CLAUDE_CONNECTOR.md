# How Claude connects to The Lab

Status: the relay (`relay/`), the app's sync and connection screen (`claude/`) and proposals are built and tested together on made-up data. Cloudflare publishes the relay from `main`. The owner approved keeping a private copy of the data on it on 2026-12-24 (see "Owner's OK"). Real data goes there only once the owner connects the phone.

## Decision
Build a connector (a private MCP server) that the owner's normal Claude app uses. Do not build a chatbot into The Lab for now.

| | Connector (chosen) | Chatbot inside the app |
|---|---|---|
| Cost | Covered by the Claude plan, plus free hosting | Claude API use, [billed separately](https://support.claude.com/en/articles/9876003-i-have-a-paid-claude-ai-plan-pro-max-team-or-enterprise-plans-why-do-i-have-to-pay-separately-to-use-the-claude-api-and-console). [Max and Ultra include monthly credits](https://claude.com/changelog/monthly-api-credits-max-team) |
| Where it works | Claude on phone, web and computer | Only inside The Lab |
| Chat features | Claude's own: history, voice, photos, web search | Each one has to be built and maintained |
| Data leaving the phone | A synced copy sits on a small private server; Claude gets what it asks for | No server of ours; Claude gets what each question needs |
| Works when the phone is off | Yes, from the last sync | No |

The connector's real drawback is the synced copy. Claude calls connectors [from Anthropic's cloud over the public internet](https://support.claude.com/en/articles/11175166-getting-started-with-custom-connectors), so it can't read the phone directly.

### Other routes checked
- **Health Connect** (Android's shared health store). Claude for Android can [read it](https://support.claude.com/en/articles/11869629-use-claude-with-android-apps), but this is a US-only beta on paid plans, is read-only, and its listed data has no targets, routines or habits.
- **AppFunctions** (Android's on-device version of MCP). [Experimental](https://developer.android.com/ai/appfunctions), and only authorized system assistants may call other apps. Look again if Claude gains access.

## How it works

```
The Lab on the phone  -- copy of chosen data -->  Relay  <-- questions --  Claude
  (the only original)  <-- proposed changes ---            -- proposals -->
```

1. **The phone holds the original.** The relay holds a copy that can be deleted and rebuilt. The one exception is a new proposal, which exists only on the relay until the phone saves it, so the phone fetches those before a rebuild. Nothing in the relay can change the phone's data.
2. **The relay** is a small Cloudflare Worker with a D1 database. Its [free plan](https://developers.cloudflare.com/workers/platform/pricing/) allows 100,000 requests a day. Past the limits, requests [fail](https://developers.cloudflare.com/workers/platform/limits/) until the next day.
3. **Claude proposes; the owner approves in The Lab.** Claude has no tool that changes targets, routines, habits or the log.

## What Claude can do
Read tools, all marked read-only. Each result says when the phone last synced, and missing days are returned as missing, never as zero. The sync time moves only when a whole sync is saved; until then results say the copy is incomplete.

| Tool | Returns |
|---|---|
| `get_overview` | Goals, current targets, weight trend, recent averages, program and what is next in it, preferences. Claude starts here |
| `get_nutrition` | Totals by day or week for a date range |
| `search_food_log` | Logged foods, servings and times |
| `get_water` | Water by day, the daily goal, and the owner's cups |
| `get_meal_plan` | Food planned for today and the days ahead, apart from what was eaten |
| `get_my_foods` | The owner's own foods and recipes, with what one serving has |
| `get_weight_trend` | Weigh-ins, trend, estimated calories burned |
| `get_workouts` | Finished workouts for a date range, planned and done sets, and one that is going on |
| `get_exercise_history` | One exercise over time, with records, estimated max and strength goal |
| `get_weekly_sets` | Working sets per muscle, by week, with the owner's goals for them |
| `get_programs` | Workouts planned for one day, and programs with their routines, sets and next-weight rules, maxes, gym equipment |
| `find_exercises` | The app's exercise list and the owner's own, by name, muscle or equipment |
| `get_habits` | Schedules, check-offs, daily amounts, strength scores |
| `list_proposals` | Earlier proposals and whether they were approved, so Claude learns what gets turned down |

One write tool, `propose_change`:
- Kinds: new targets, a bulk, cut or maintain phase with its targets, a new food entry, a meal of several foods, a meal for the plan, a drink of water, the daily water goal, a new recipe, a new or changed habit, a new or changed program, one workout for one day, which program to follow, and what is set for an exercise (max, rest, strength goal, suggested weights and their rule).
- A program is sent whole, but Claude can write `keep` for a routine or exercise that stays as it is, so it can't change one by accident. A kept routine can move to other days. A program or workout can bring an exercise that isn't in the list yet.
- A workout for one day, such as at a hotel, can take the place of a routine, so that the program goes on after it. The program itself stays the same.
- Claude can't suggest changes to gyms, to exercises that exist, or to anything logged.
- Each carries the exact change, a short reason, and the version it was based on.
- The Lab checks it, shows before and after, and waits for Approve or Reject. If the item changed since, it says so and does not apply it.
- An approved change to targets, routines, meal plans or habits starts from today. Past days and past workouts keep their old values.
- A new food entry adds to the log after approval. It cannot edit or delete an entry. It carries the date and time the food was eaten, shown before approval, so a meal approved the next morning lands on the right day. This also covers logging from a photo or a spoken description: the owner sends it to Claude, and Claude proposes the entry, marked as an estimate. The app labels it that way from then on. "Photo" on the Add food page shares a photo with what is left of the day, through Android's share sheet. The photo goes to the chat, and never to the relay. "Photo of a menu" and "Ask Claude about" a restaurant, on the What should I order? page, work the same way: Claude advises first, and proposes an entry only once the owner says what was ordered.
- A meal is several foods eaten at one time, approved with one tap. Each becomes its own entry, so that one of them can be changed or deleted afterwards, and Undo takes back all of them. "Type it" on the Add food page shares a meal in the owner's own words, with the numbers of the custom foods and recipes that it seems to mention, through Android's share sheet. The search box offers the same when several foods are typed into it. The typed text goes to the chat, and never to the relay.
- A recipe comes from a link, a photo of a page or a pasted list that the owner gives Claude. Claude reads it in the chat; the relay gets only the finished ingredients. Their numbers are marked as Claude's in the app. The relay refuses an ingredient with more protein, carbs and fat than it weighs. Claude can read the recipes that are already there, but not change or delete them.
- A planned meal is for today or up to a week ahead. It goes in the meal plan, and counts as eaten only once the owner logs it.
- Each proposal has a permanent ID, and the app saves the change and the approval together, so a retry or a crash can't log a meal twice.
- Proposals expire after 14 days, and at most 20 can wait at once. Asking twice for the same change gives back the first proposal.

All of these are built. A tool answers only while its kind of data is switched on.

## Inside the app
- An **Ask Claude** button (built, `AskClaude.kt` in `core/`) on the Food, Targets, Weight, Habits, Weekly review, What works for me, workout, records, weekly sets and lighter week screens shows a short text summary of that screen, then opens Android's share sheet with it. It needs no relay. The owner sees the whole text before sharing it, and nothing is sent without that tap. Food names get the same cleaning as on the relay. One switch in Settings hides the button everywhere. New main screens get the button too.
- A **Claude's suggestions** inbox (built), with a count on the Today screen while something waits. The app looks for new suggestions each time it comes to the front, so coming back from a chat with Claude is enough to see them.
- **Build with Claude** buttons (built, `BuildWithClaudeButton`) where a program or a workout is made. They share a request the same way as Ask Claude, with the followed program and without the owner's notes. The same switch hides them.
- **Review with Claude** (built, `askForCoaching`) on the weekly review and on the notification that a week is ready. It shares the week's numbers with a request to go through them like a coach, after showing all of it. Without the relay, Claude writes its advice in the chat. With it, Claude also reads the weeks before and can propose changes to targets, programs and habits. How it should coach is in `INSTRUCTIONS` in `relay/src/tools.ts`. There is no new tool and no new data.
- A **Claude connection** screen: on/off for each kind of data, last sync time, and **Disconnect and delete the copy**. Switching a kind off deletes its rows from the relay and blocks its tools.

## Security
- **Phone to relay.** The app sets itself up once, with a single-use setup code. The owner pastes one line, `address#code`, which fills in both fields. It then uses a random 256-bit key that is encrypted with Android Keystore on the phone. The relay stores only a hash. If the phone can no longer open that key, it says it can't delete the copy, instead of treating it as gone.
- **Claude to relay.** OAuth with PKCE, using Cloudflare's [workers-oauth-provider](https://github.com/cloudflare/workers-oauth-provider). The sign-in page asks for a code shown in The Lab that works once, lasts 10 minutes, and dies after 5 wrong tries. Only Claude's [documented callback address](https://claude.com/docs/connectors/building/authentication.md) is accepted, and only an app that identifies itself from claude.ai. No other app can register. This leaves out Claude Code, which signs in through a different address.
- **Never use "No sign-in".** With it, anyone who has the address could read everything.
- **Only listed fields are copied.** No email, location or photos, and free-text notes stay on the phone. Names the owner types (foods, recipes, cups, programs, routines, exercises, gyms, habits) and time zone offsets are copied, so those can hint at people or places.
- **Lost phone or reinstall.** The phone's key can't be moved. A new setup code, saved as the secret `SETUP_CODE` of the Worker in Cloudflare, cancels the old key and Claude's access at once, and starts a full resync. If the phone is gone, deleting the Worker and its database in the Cloudflare dashboard cuts off all access. Claude can do both through the owner's Cloudflare connector.
- **No data in logs.** The relay logs only the time, tool name and success or failure.
- **Text in the data is not trusted.** Food names from public databases could contain instructions aimed at Claude. Public food names are cleaned, shortened and marked as data. In The Lab the worst case is a bad proposal to reject. But other tools switched on in the same chat, such as web search or email, could be tricked into sending data out, so the setup guide advises keeping other connectors off in these chats. Adding a recipe from a link is the exception: Claude has to open that page. It is told to take only the recipe from it and never to put the owner's data in a web address, but that is a request, not a lock. A photo or pasted text needs no web access.
- **This repo is public.** The relay's address, account IDs and keys stay out of it, and out of GitHub's build logs, which are public too. Tests use made-up data.
- **Leaving.** Disconnect deletes the copy and cancels Claude's access. If the relay can't be reached, the app says it isn't done and keeps retrying. Cloudflare keeps [restorable history for 7 days](https://developers.cloudflare.com/d1/platform/limits) on the free plan, reachable only from the owner's Cloudflare account, and the disconnect screen says so. Anything already in a Claude chat stays there until that chat is deleted.

## What saved data must support (piece F2)
The exact fields, units and rounding are in `docs/SYNC_FORMAT.md`.

1. A permanent unique ID on every record.
2. A change counter on every record, and a marker when one is deleted, so a sync sends only what changed.
3. Targets, routines and habit schedules saved as dated versions, never overwritten.
4. Each log entry keeps its own copy of the nutrition numbers, so later food edits don't change history.
5. Times stored with their time zone offset, and one fixed unit per measurement.
6. One read layer with no screen code in it, used by both the screens and the sync.
7. A proposals table: kind, change, reason, base version, status, dates.

## Build steps
| Step | Done when |
|---|---|
| C1a Ask Claude button (built) | The shared summary matches the numbers on the screen |
| C1b Relay and read tools (built) | On made-up data, every tool's numbers match the app's, and requests without a valid sign-in are refused |
| C1c Sync and connection screen (built) | Going offline loses nothing, syncing twice adds no duplicates, an interrupted sync is reported as incomplete, a reinstall can reconnect, and switching a kind off or disconnecting leaves none of its rows |
| C1d Proposals (built) | Nothing changes without Approve, existing history is identical before and after, and a repeated or interrupted proposal adds one entry |
| C2 Workout tools and proposals | Same checks, for lifting |

C1a needs only F2 and the screen it sits on. C1b can be built and tested on made-up data with no Cloudflare account.

## Putting it online
Cloudflare does it by itself, with Workers Builds. The Worker `the-lab-relay` is connected to this repo with a key of its own. When a merge to `main` changes `relay/`, the exercise list or the script, Cloudflare runs `scripts/deploy_relay.py` from `relay/`. It creates the storage if it isn't there, updates the tables, publishes the relay and checks that it refuses strangers. Nothing for it is saved on GitHub. The build log is in the Cloudflare dashboard, under the Worker's builds, and only the owner can read it.

The setup code is the Worker's secret `SETUP_CODE`: at least 26 random characters, used once. Publishing leaves it alone. Never put it, or the relay's address, in this repo. To connect a phone, set a new one there and give the owner the line `https://<address>#<code>`, in private.

The free plan gives each request 10 ms of computing. On this project's cloud computer, a sync part of 100 records took about 2.5 ms and Claude's questions 1 to 4 ms, with up to 17 ms for the first request after a start. Cloudflare [tolerates](https://developers.cloudflare.com/workers/platform/limits/) going over now and then.

## Owner's OK
Approved on 2026-12-24:
1. A copy of the data is stored in the owner's own free Cloudflare account.
2. The parts Claude looks up are sent to Anthropic as part of the chat.

This covers only the relay described here. Any other service, or any cost, needs a new OK.

Real data goes in only after the checks for C1b and C1c pass. Proposals (C1d) and workout data (C2) are switched on only after their own checks pass. Before the Ask Claude button or the relay is first used, the Claude setting [Help improve our AI models](https://privacy.claude.com/en/articles/12109829-what-are-the-model-improvement-privacy-settings) should be off, so new chats aren't used for training.

Cloudflare says its free plan needs [no credit card](https://www.cloudflare.com/products/workers/) (read on 2026-12-25, not tried). If sign-up asks for one anyway, stop and ask.
