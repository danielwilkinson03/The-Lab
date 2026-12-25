"""Writes made-up app data (records.json, habits.json) and the answers it must give (expected.json).

The sums here are done a second time, in another language with exact fractions, so that a mistake in the
relay can't hide in its own test. The Android app should be tested against the same two files.
Run: python3 fixtures/make_fixture.py
"""
import json
import math
import random
from datetime import date, datetime, timedelta, timezone
from fractions import Fraction
from pathlib import Path

random.seed(20310406)
HERE = Path(__file__).parent
NOW = "2031-04-05T22:30:00Z"  # already 6 April on the made-up phone, two hours ahead
TODAY = date(2031, 4, 6)
FIRST = date(2031, 2, 20)
CLOCK_CHANGE = date(2031, 3, 30)
LAST_TREND = date(2031, 4, 4)  # the last weigh-in, because the trend never runs ahead of one
NUTRIENTS = ["energy_cal", "protein_mg", "carbs_mg", "fat_mg", "fiber_mg"]
SHOWN = {"energy_cal": "energy_kcal", "protein_mg": "protein_g", "carbs_mg": "carbs_g", "fat_mg": "fat_g", "fiber_mg": "fiber_g"}
FOODS = [
    ("Rolled oats", "Example Mills", "usda", 60, "g", 60000, (227400, 7900, 40600, 3900, 6100)),
    ("Crème brûlée yogurt", "Sample Dairy", "open_food_facts", 1, "pot", 150000, (142500, 10050, 17250, 3150, 0)),
    ("Chicken breast, cooked", None, "usda", 180, "g", 180000, (297000, 55800, 0, 6480, 0)),
    ("Jasmine rice, cooked", None, "usda", 1.5, "cup", 237000, (306915, 6399, 66597, 711, 948)),
    ("Protein shake", "Made-up Foods", "custom", 1, "scoop", 31000, (121333, 24333, 2667, 1333, None)),
    ("Dinner out", None, "quick_add", None, None, None, (845000, None, None, None, None)),
]
PARTIAL, FASTED = date(2031, 3, 27), date(2031, 4, 2)
MISSING = {date(2031, 3, 14), date(2031, 3, 25), date(2031, 4, 1)}
ALL_UNKNOWN_FIBER = date(2031, 3, 31)

records, rev = [], 0


def add(kind, data):
    global rev
    rev += 1
    records.append({"kind": kind, "id": f"made-up-{rev:05d}", "rev": rev, "deleted": False, "data": data})
    return data


def at(day, hour, minute):
    return f"{day}T{hour:02d}:{minute:02d}:00+0{2 if day >= CLOCK_CHANGE else 1}:00"


def nutrients(values):
    return dict(zip(NUTRIENTS, values))


def rounded(value, places):
    """Exact halves go away from zero. The inputs are fractions, so nothing is lost before rounding."""
    value = Fraction(value) * 10**places
    whole = math.floor(abs(value) + Fraction(1, 2))
    whole = -whole if value < 0 else whole
    return whole if places == 0 else whole / 10**places


def show(name, value):
    return None if value is None else rounded(Fraction(value) / 1000, 0 if name == "energy_cal" else 1)


def lb(g):
    return rounded(Fraction(g) * 100000 / 45359237, 1)


def trend_by_day():
    """The app's weight trend, worked out separately. docs/SYNC_FORMAT.md has it in words."""
    result, total, count, before = {}, 0.0, 0.0, None
    for key in sorted(weigh_ins):
        day = date.fromisoformat(key)
        gap = (day - before[0]).days if before else 0
        kept = 1.0
        for _ in range(gap):
            kept *= 0.9
        total = total * kept + min(weigh_ins[key], key=lambda w: datetime.fromisoformat(w["at"]))["weight_g"]
        count = count * kept + 1
        now = total / count
        if before and gap <= 14:
            for n in range(1, gap):
                result[str(before[0] + timedelta(days=n))] = math.floor(before[1] + (now - before[1]) * n / gap + 0.5)
        result[key] = math.floor(now + 0.5)
        before = (day, now)
    return result


def solve(rows, answers):
    """Solves a few linear equations exactly, by elimination."""
    rows = [list(map(Fraction, row)) + [Fraction(answer)] for row, answer in zip(rows, answers)]
    for i in range(len(rows)):
        pivot = next(r for r in range(i, len(rows)) if rows[r][i])
        rows[i], rows[pivot] = rows[pivot], rows[i]
        rows[i] = [v / rows[i][i] for v in rows[i]]
        for r in range(len(rows)):
            if r != i:
                rows[r] = [v - rows[r][i] * w for v, w in zip(rows[r], rows[i])]
    return [row[-1] for row in rows]


def burned_on(day):
    """The app's estimate of calories burned, worked out separately. docs/SYNC_FORMAT.md has it in words."""
    def eaten(d):
        entries = foods.get(str(d), [])
        if status.get(str(d)) == "partial" or any(e["energy_cal"] is None for e in entries):
            return None
        return sum(e["energy_cal"] for e in entries) if entries else 0 if status.get(str(d)) == "fasted" else None

    def good(week):
        days = [day - timedelta(days=7 * week + n) for n in range(1, 8)]
        return sum(eaten(d) is not None for d in days) >= 5 and sum(str(d) in weigh_ins for d in days) >= 3

    weeks_used = [w for w in range(4) if good(w)]
    if 0 not in weeks_used or len(weeks_used) < 3:
        return None
    days = [day - timedelta(days=n) for n in range(7 * weeks_used[-1] + 7, 0, -1)]
    known = [eaten(d) for d in days if eaten(d) is not None]
    average = Fraction(sum(known), len(known))
    switches = [date.fromisoformat(b["effective_from"]) for a, b in zip(goals, goals[1:]) if a["phase"] != b["phase"]]
    switches = [s for s in switches if days[0] < s <= days[-1]]
    # Weight in calories = start + eaten so far - burned * days + step after a switch. Least squares, with the step held back.
    rows, results, so_far = [], [], Fraction(0)
    for n, d in enumerate(days):
        if str(d) in weigh_ins:
            grams = min(weigh_ins[str(d)], key=lambda w: datetime.fromisoformat(w["at"]))["weight_g"]
            rows.append([1, -n, 1 if switches and d > switches[-1] else 0])
            results.append(7700 * grams - so_far)
        so_far += average if eaten(d) is None else eaten(d)
    normal = [[sum(r[i] * r[j] for r in rows) for j in range(3)] for i in range(3)]
    normal[2][2] += Fraction(56, 100)
    answer = solve(normal, [sum(r[i] * y for r, y in zip(rows, results)) for i in range(3)])[1]
    return rounded(answer, 0) if 800000 <= answer <= 10000000 else None


add("preferences", {"weight_unit": "lb", "week_starts_on": "sunday"})
goals = [
    add("goal", {"effective_from": "2031-01-05", "phase": "cut", "weekly_change_g": -350, "goal_weight_g": 78000}),
    add("goal", {"effective_from": "2031-03-10", "phase": "bulk", "weekly_change_g": 225, "goal_weight_g": None}),
    add("goal", {"effective_from": "2031-05-01", "phase": "maintain", "weekly_change_g": None, "goal_weight_g": None}),
]
targets = [
    add("targets", {"effective_from": "2031-01-05", "every_day": nutrients((2100000, 170000, 200000, 65000, 30000)), "training_day": None, "rest_day": None}),
    add("targets", {"effective_from": "2031-03-10", "every_day": nutrients((2750000, 175000, 330000, 80000, None)), "training_day": None, "rest_day": None}),
    add("targets", {"effective_from": "2031-03-24", "every_day": nutrients((2800000, 175000, 340000, 80000, 35000)),
                    "training_day": nutrients((2950000, 175000, 377500, 80000, 35000)), "rest_day": nutrients((2600000, 175000, 290000, 80000, 35000))}),
]

foods, weigh_ins, trend, burned, status = {}, {}, {}, {}, {}
day, kilos = FIRST, 80200
while day <= TODAY:
    key = str(day)
    if day == ALL_UNKNOWN_FIBER:
        picks = [FOODS[4], FOODS[5]]
    elif day == TODAY:
        picks = [FOODS[1]]  # logged just after midnight
    elif day in MISSING or day == FASTED:
        picks = []
    else:
        picks = random.sample(FOODS, 2 if day == PARTIAL else random.randint(3, 6))
    for index, (name, brand, source, amount, unit, weight_mg, values) in enumerate(picks):
        hour = 0 if day == TODAY else 7 + 3 * index
        foods.setdefault(key, []).append(add("food_entry", {
            "day": key, "at": at(day, hour, 10 + index), "name": name, "brand": brand, "source": source,
            "amount": amount, "unit": unit, "weight_mg": weight_mg, **nutrients(values)}))
    if day == PARTIAL:
        status[key] = add("nutrition_day", {"day": key, "status": "partial"})["status"]
    if day == FASTED:
        status[key] = add("nutrition_day", {"day": key, "status": "fasted"})["status"]
    kilos += random.randint(-10, 45)
    if day.weekday() not in (2, 5) and day < TODAY:
        weigh_ins.setdefault(key, []).append(add("weigh_in", {"day": key, "at": at(day, 6, 45), "weight_g": kilos + random.randint(-600, 600)}))
    if day == date(2031, 3, 29):  # a second one the same day
        weigh_ins.setdefault(key, []).append(add("weigh_in", {"day": key, "at": at(day, 20, 5), "weight_g": kilos + 900}))
    if day <= LAST_TREND:  # filled in below
        trend[key] = add("weight_trend_day", {"day": key, "weight_g": None})
    if burned_on(day):  # filled in below
        burned[key] = add("expenditure_day", {"day": key, "energy_cal": None})
    if date(2031, 3, 6) <= day < TODAY:
        random.randint(-90000, 90000)  # unused, but leaving it out would change all the data after it
    day += timedelta(days=1)
trend_values = trend_by_day()
assert trend_values.keys() == trend.keys()
for key, record in trend.items():
    record["weight_g"] = trend[key] = trend_values[key]
# Written last although it was eaten early: order must come from the time, not the rev.
key = "2031-04-04"
foods[key].append(add("food_entry", {"day": key, "at": at(date(2031, 4, 4), 5, 30), "name": "Rolled oats", "brand": None, "source": "usda",
                                     "amount": 0.5, "unit": "cup", "weight_mg": 40500, **nutrients((153495, 5333, 27405, 2633, 4118))}))
for key, record in burned.items():
    record["energy_cal"] = burned[key] = burned_on(date.fromisoformat(key))


def days_in(first, last):
    first, last = date.fromisoformat(first), date.fromisoformat(last)
    return [str(first + timedelta(days=n)) for n in range((last - first).days + 1)]


def total(key, name):
    if status.get(key) == "fasted":
        return 0
    known = [entry[name] for entry in foods.get(key, []) if entry[name] is not None]
    return sum(known) if known else None


def state_of(key):
    if key in foods:
        return "partial" if status.get(key) == "partial" else "logged"
    return "fasted" if status.get(key) == "fasted" else "missing"


def shown_day(key):
    result = {"date": key, "status": state_of(key)}
    if key == str(TODAY):
        result["in_progress"] = True
    result["entries"] = len(foods.get(key, []))
    result.update({SHOWN[n]: show(n, total(key, n)) for n in NUTRIENTS})
    unknown = {SHOWN[n]: sum(e[n] is None for e in foods.get(key, [])) for n in NUTRIENTS}
    if any(unknown.values()):
        result["entries_without_a_value"] = {n: count for n, count in unknown.items() if count}
    return result


def average(keys):
    past = [k for k in keys if k < str(TODAY)]
    counted = [k for k in past if state_of(k) in ("logged", "fasted")]
    result = {"days_counted": len(counted), "days_missing": sum(state_of(k) == "missing" for k in past),
              "days_partial": sum(state_of(k) == "partial" for k in past), "average_per_day": {}}
    for n in NUTRIENTS:
        known = [total(k, n) for k in counted if total(k, n) is not None]
        result["average_per_day"][SHOWN[n]] = show(n, Fraction(sum(known), len(known))) if known else None
    return result


def shown_macros(values):
    return {SHOWN[n]: show(n, values[n]) for n in NUTRIENTS}


def shown_targets(t):
    result = {"effective_from": t["effective_from"], "every_day": shown_macros(t["every_day"])}
    for kind in ("training_day", "rest_day"):
        if t[kind]:
            result[kind] = shown_macros(t[kind])
    return result


def shown_entry(e):
    return {"date": e["day"], "at": e["at"], "name": e["name"], "brand": e["brand"], "source": e["source"], "amount": e["amount"], "unit": e["unit"],
            "weight_g": None if e["weight_mg"] is None else rounded(Fraction(e["weight_mg"], 1000), 1), **shown_macros(e)}


def weeks(first, last):
    groups = {}
    for key in days_in(first, last):
        d = date.fromisoformat(key)
        groups.setdefault(str(d - timedelta(days=(d.weekday() + 1) % 7)), []).append(key)
    return [{"week_of": start, "from": keys[0], "to": keys[-1], **average(keys)} for start, keys in groups.items()]


def instant(e):
    return datetime.fromisoformat(e["at"]).astimezone(timezone.utc)


def ago(n):
    return str(TODAY - timedelta(days=n))


everything = sorted((e for day_foods in foods.values() for e in day_foods), key=lambda e: (e["day"], instant(e)), reverse=True)
oats = [e for e in everything if e["name"] == "Rolled oats"]
custard = [e for e in everything if e["name"].startswith("Crème")]
latest = ago(1)
last_trend = {n: str(LAST_TREND - timedelta(days=n)) for n in (0, 7, 28)}
last_weigh_in = max((w for day_list in weigh_ins.values() for w in day_list), key=instant)
two_weeks = ("2031-03-24", "2031-04-06")

expected = {
    "now": NOW,
    "phone_time": at(TODAY, 0, 30),
    "last_rev": rev,
    "answers": {
        "get_overview": {
            "today": str(TODAY),
            "goal": {"phase": "bulk", "since": "2031-03-10", "weekly_change": {"value": lb(225), "unit": "lb"}, "goal_weight": None},
            "targets": shown_targets(targets[2]),
            "preferences": {"weight_unit": "lb", "week_starts_on": "sunday"},
            "food": {"latest_day": shown_day(str(TODAY)),
                     "last_7_days": {"from": ago(7), "to": latest, **average(days_in(ago(7), latest))},
                     "last_28_days": {"from": ago(28), "to": latest, **average(days_in(ago(28), latest))}},
            "estimated_calories_burned": {"date": max(burned), "energy_kcal": show("energy_cal", burned[max(burned)])},
            "weight": {"unit": "lb", "last_weigh_in": {"at": last_weigh_in["at"], "weight": lb(last_weigh_in["weight_g"])},
                       "trend": {"date": last_trend[0], "weight": lb(trend[last_trend[0]]),
                                 "change_7_days": lb(trend[last_trend[0]] - trend[last_trend[7]]),
                                 "change_28_days": lb(trend[last_trend[0]] - trend[last_trend[28]])}},
        },
        "get_nutrition_by_day": {"days": [shown_day(k) for k in days_in(*two_weeks)], "whole_range": average(days_in(*two_weeks)),
                                 "targets_in_force": [shown_targets(targets[2])]},
        "get_nutrition_by_week": {"weeks": weeks("2031-03-05", "2031-04-06"), "whole_range": average(days_in("2031-03-05", "2031-04-06")),
                                  "targets_in_force": [shown_targets(t) for t in targets]},
        "search_oats": {"found": len(oats), "entries": [shown_entry(e) for e in oats]},
        "search_creme_brulee": {"found": len(custard), "entries": [shown_entry(e) for e in custard]},
        "search_one_day": {"found": len(foods["2031-04-04"]), "entries": [shown_entry(e) for e in everything if e["day"] == "2031-04-04"]},
        "get_weight_trend": {
            "unit": "lb", "days_without_a_weigh_in": sum(k not in weigh_ins for k in days_in("2031-03-01", str(TODAY))),
            "days": [{"date": k, "weigh_ins": [{"at": w["at"], "weight": lb(w["weight_g"])} for w in weigh_ins.get(k, [])],
                      "trend": lb(trend[k]) if k in trend else None,
                      "estimated_kcal_burned": show("energy_cal", burned.get(k))} for k in days_in("2031-03-01", str(TODAY))]},
    },
}


# ---- Habits. docs/HABITS.md has the rules in words. The app works them out and sends the result, so habits.json holds
# both: what the app has saved, and what it must send.
EVERY_DAY = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]
WEEKS_SENT = 26
dice = random.Random(20310407)  # its own, so that the data above stays the same
saved_habits, habits, ticks = [], {}, {}


def save_habit(kind, record_id, data):
    saved_habits.append({"kind": kind, "id": record_id, "rev": rev + len(saved_habits) + 1, "data": data})
    return saved_habits[-1]


def habit(habit_id, name, start, weekdays=None, times=None, auto=None, paused=False):
    data = {"effective_from": start, "habit_id": habit_id, "name": name, "weekdays": weekdays, "times_a_week": times, "auto": auto, "paused": paused}
    habits.setdefault(habit_id, []).append(save_habit("habit", f"made-up-version-{len(saved_habits):03d}", data))


def tick(habit_id, key):
    ticks.setdefault(habit_id, set()).add(key)
    save_habit("habit_check", f"{habit_id}-{key}", {"day": key, "habit_id": habit_id})


habit("made-up-weigh-in", "Weigh in", "2031-02-24", ["monday", "thursday", "friday"], auto="weigh_in")
habit("made-up-stretch", "Stretch", "2031-03-01", EVERY_DAY)
habit("made-up-read", "Read 10 pages", "2031-03-03", times=4)
habit("made-up-shower", "Cold shower", "2031-03-05", EVERY_DAY)
habit("made-up-protein", "Hit protein", "2031-03-10", EVERY_DAY, auto="protein")
habit("made-up-log", "Log food", "2031-03-13", times=6, auto="food_logged")
habit("made-up-shower", "Cold shower", "2031-03-20", EVERY_DAY, paused=True)
habit("made-up-read", "Read 10 pages", "2031-03-26", times=3)
habit("made-up-prep", "Meal prep", "2031-04-03", ["sunday"])
for key in days_in("2031-03-01", str(TODAY)):
    if dice.random() < 0.8:
        tick("made-up-stretch", key)
    if key >= "2031-03-03" and dice.random() < 0.5:
        tick("made-up-read", key)
    if "2031-03-05" <= key < "2031-03-20" and dice.random() < 0.6:
        tick("made-up-shower", key)
tick("made-up-shower", "2031-03-29")  # once during the pause
tick("made-up-prep", "2031-04-01")  # from before it was made


# None of the made-up days reach the protein target by themselves. Only the app has these shakes, not records.json.
shakes = {}
for key in ("2031-03-12", "2031-03-16", "2031-03-24", "2031-03-29", "2031-03-31", "2031-04-05"):
    shakes[key] = max(1, 175_000 - (total(key, "protein_mg") or 0) - (1000 if key == "2031-03-29" else 0))
    data = {"day": key, "at": at(date.fromisoformat(key), 21, 0), "name": "Protein shake", "brand": None, "source": "usda", "amount": 1, "unit": "shake",
            "weight_mg": 400000, **nutrients((700000, shakes[key], 10000, 5000, 0))}
    save_habit("food_entry", f"made-up-shake-{key}", data)


def version_on(versions, key):
    return ([v["data"] for v in versions if v["data"]["effective_from"] <= key] or [versions[0]["data"]])[-1]


def ticks_itself(rule, key):
    if rule == "weigh_in":
        return key in weigh_ins
    if rule == "food_logged":
        return state_of(key) in ("logged", "fasted")
    goal = [t for t in targets if t["effective_from"] <= key][-1]["every_day"]
    eaten = (total(key, "protein_mg") or 0) + shakes.get(key, 0)
    return show("protein_mg", eaten) >= show("protein_mg", goal["protein_mg"])


def weekday(key):
    return EVERY_DAY[date.fromisoformat(key).weekday()]


def sunday_before(key):
    d = date.fromisoformat(key)
    return str(d - timedelta(days=(d.weekday() + 1) % 7))


def add_days(key, n):
    return str(date.fromisoformat(key) + timedelta(days=n))


def habit_weeks(versions):
    habit_id, since = versions[0]["data"]["habit_id"], versions[0]["data"]["effective_from"]
    own = ticks.get(habit_id, set())
    done = own | {k for k in days_in(since, str(TODAY)) if (rule := version_on(versions, k)["auto"]) and ticks_itself(rule, k)}
    first = min([since, *done])
    going = lambda k: k >= since and not version_on(versions, k)["paused"]
    planned = lambda k: going(k) and weekday(k) in (version_on(versions, k)["weekdays"] or [])

    letters, strengths, strength = {}, {}, 0.0
    for key in days_in(sunday_before(first), str(TODAY)):
        v = version_on(versions, key)
        is_done, over = key in done, key < str(TODAY)
        keep = 0.5 ** (1 / (13 * math.sqrt((v["times_a_week"] or len(v["weekdays"])) / 7)))
        if is_done:
            strength = 1 - (1 - strength) * keep
            letters[key] = "d" if planned(key) or going(key) and v["times_a_week"] else "e"
        elif planned(key) and over:
            strength *= keep
            letters[key] = "m"
        else:
            letters[key] = "-"
        if over and weekday(key) == "saturday":
            week = days_in(add_days(key, -6), key)
            goals_then = [version_on(versions, k)["times_a_week"] for k in week]
            if week[0] >= first and all(going(k) for k in week) and all(goals_then):
                strength *= keep ** max(0, min(goals_then) - sum(k in done for k in week))
        strengths[key] = math.floor(strength * 100 + 0.5)

    result = []
    for start in [k for k in letters if weekday(k) == "sunday"][-WEEKS_SENT:]:
        week = [k for k in days_in(start, add_days(start, 6)) if k in letters]
        text = "".join(letters[k] for k in week)
        times = version_on(versions, week[-1])["times_a_week"]
        counted = text.count("d") + (text.count("e") if times else 0)
        result.append({"from": start, "days": text, "done": counted, "planned": times or text.count("d") + text.count("m"),
                       "extra": 0 if times else text.count("e"), "strength": strengths[week[-1]]})
    return result


sent_habits = [{
    "id": habit_id, "version": versions[-1]["rev"], "name": versions[-1]["data"]["name"], "since": versions[0]["data"]["effective_from"],
    **{field: versions[-1]["data"][field] for field in ("effective_from", "weekdays", "times_a_week", "auto", "paused")},
    "needs_target": False, "weeks": habit_weeks(versions),
} for habit_id, versions in habits.items()]


def shown_habit(h, count):
    def dates(week, letters):
        return [add_days(week["from"], n) for n, letter in enumerate(week["days"]) if letter in letters]
    earliest = add_days(sunday_before(str(TODAY)), -7 * (count - 1))
    return {
        "id": h["id"], "version": h["version"], "name": h["name"], "schedule": {"weekdays": h["weekdays"], "times_a_week": h["times_a_week"]},
        "ticks_itself_by": h["auto"], "paused": h["paused"], "since": h["since"], "schedule_since": h["effective_from"], "strength": h["weeks"][-1]["strength"],
        "weeks": [{"week_of": w["from"], "done": w["done"], "planned": w["planned"], "extra": w["extra"], "strength": w["strength"],
                   "done_on": dates(w, "de"), "missed_on": dates(w, "m")} for w in h["weeks"] if w["from"] >= earliest]}


expected["last_habit_rev"] = rev + len(saved_habits)
expected["answers"]["get_habits"] = {"as_of": str(TODAY), "habits": [shown_habit(h, 4) for h in sent_habits]}
expected["answers"]["get_overview"]["habits"] = {"as_of": str(TODAY), "active": [
    {"name": h["name"], "schedule": {"weekdays": h["weekdays"], "times_a_week": h["times_a_week"]}, "strength": h["weeks"][-1]["strength"],
     "done_that_day": h["weeks"][-1]["days"][-1] in "de", "done_that_week": h["weeks"][-1]["done"]} for h in sent_habits if not h["paused"]]}
(HERE / "habits.json").write_text(json.dumps({"saved": saved_habits, "sent": {"day": str(TODAY), "habits": sent_habits}}, indent=1) + "\n")
(HERE / "records.json").write_text(json.dumps(records, indent=1, ensure_ascii=False) + "\n")
(HERE / "expected.json").write_text(json.dumps(expected, indent=1, ensure_ascii=False) + "\n")
print(len(records), "records")
