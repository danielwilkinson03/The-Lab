"""Writes made-up app data (records.json, workouts.json, habits.json) and the answers it must give (expected.json).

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
# A dinner out later this week, which four days before it save for.
shifts = [add("target_shift", {"day": f"2031-04-{n:02d}", "energy_cal": 600000 if n == 12 else -150000}) for n in (7, 8, 9, 10, 12)]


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
            "big_day_shifts": [{"date": s["day"], "energy_kcal_added": show("energy_cal", s["energy_cal"])} for s in shifts],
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


# ---- Lifting. docs/WORKOUTS.md has the rules in words. workouts.json holds what the app has saved, and what it must send:
# the same without the owner's notes.
lifter = random.Random(20310408)  # its own, so that the data above stays the same
saved_lifting, sent_lifting = [], []


def without_notes(value):
    if isinstance(value, dict):
        return {k: without_notes(v) for k, v in value.items() if k != "note"}
    return [without_notes(v) for v in value] if isinstance(value, list) else value


def save_lifting(kind, record_id, data):
    global rev
    rev += 1
    saved_lifting.append({"kind": kind, "id": record_id, "rev": rev, "data": data})
    sent_lifting.append({"kind": kind, "id": record_id, "rev": rev, "deleted": False, "data": without_notes(data)})
    return rev


def exercise(name, main, others, equipment, tracking="weight_reps", cardio=False):
    return {"name": name, "main_muscle": main, "other_muscles": others, "equipment": equipment, "tracking": tracking, "cardio": cardio}


EXERCISES = {
    "std-barbell-bench-press": exercise("Barbell bench press", "chest", ["front_delts", "triceps"], "barbell"),
    "std-barbell-squat": exercise("Barbell squat", "quads", ["glutes", "adductors", "lower_back"], "barbell"),
    "std-pull-up": exercise("Pull-up", "lats", ["upper_back", "biceps", "forearms"], "bodyweight", "bodyweight_reps"),
    "std-plank": exercise("Plank", "abs", ["obliques", "glutes"], "bodyweight", "time"),
    "std-farmers-carry": exercise("Farmer's carry", "forearms", ["traps", "abs", "glutes"], "dumbbell", "distance_time"),
    "made-up-ring-fly": exercise("Made-up ring fly", "chest", [], "other"),
}
BENCH, SQUAT, PULL_UP, PLANK, CARRY, FLY = EXERCISES  # as in the app's own list, except for the last one
LB45, LB5 = 20412, 2268


def aim(least=None, most=None, kind="working", weight=None, percent=None, rir=None, secs=None, cm=None):
    return {"type": kind, "reps_min": least, "reps_max": most, "weight_g": weight, "percent_tenths": percent, "rir_tenths": rir, "seconds": secs, "distance_cm": cm, "incline_tenths": None, "level_tenths": None}


def planned(plan_id, exercise_id, sets, superset=None, rest=None, note=None, rule=None):
    return {"id": plan_id, "exercise_id": exercise_id, "exercise": EXERCISES[exercise_id], "sets": sets, "superset": superset, "rest_s": rest,
            "note": note, "progression": rule}


def routine(routine_id, name, exercises, weekdays=(), week=None, note=None):
    return {"id": routine_id, "name": name, "exercises": exercises, "weekdays": list(weekdays), "week": week, "note": note}


def program(start, program_id, name, order, routines, cycle=1, cycle_start=None, archived=False):
    data = {"effective_from": start, "program_id": program_id, "name": name, "order": order, "routines": routines,
            "cycle_weeks": cycle, "cycle_start": cycle_start, "archived": archived}
    return save_lifting("program", f"made-up-program-version-{len(saved_lifting):03d}", data), data


save_lifting("exercise", FLY, EXERCISES[FLY])
EXERCISES[PLANK] = exercise("Long plank", "abs", ["obliques", "glutes"], "bodyweight", "time")  # renamed by the owner
save_lifting("exercise", PLANK, EXERCISES[PLANK])
save_lifting("exercise_settings", SQUAT, {"note": "Made-up note: belt on the heavy ones", "rest_s": 180, "max_g": 142882, "suggest": True, "progression": None, "goal": {"weight_g": 163293, "since": "2031-03-01"}})
save_lifting("exercise_settings", PLANK, {"note": None, "rest_s": None, "max_g": None, "suggest": False, "progression": None, "goal": None})
save_lifting("gym", "made-up-gym", {
    "name": "Made-up gym", "weight_unit": "lb", "bars": [{"name": "Bar", "equipment": "barbell", "weight_g": LB45}],
    "plates": [{"weight_g": LB45, "pairs": None}, {"weight_g": 11340, "pairs": 2}, {"weight_g": LB5, "pairs": 1}],
    "dumbbells_g": [22680, 11340], "machines": [{"exercise_id": FLY, "weights_g": None, "empty_g": 0, "one_end": True}]})
RULE = {"method": "weight", "step_g": LB5, "good_workouts": 2, "bad_workouts": None, "back_off_tenths": 100}
squat_sets = [aim(5, 5, percent=750), aim(3, 3, percent=850), aim(1, None, percent=950)]
fixed_version, FIXED = program("2031-02-20", "made-up-program-fixed", "Two-week block", "weekdays", [
    routine("made-up-fixed-heavy", "Heavy", [planned("made-up-fixed-squat", SQUAT, squat_sets)], ["monday", "thursday"], 1),
    routine("made-up-fixed-light", "Light", [planned("made-up-fixed-light-squat", SQUAT, [aim(8, 8, percent=600)] * 3)], ["sunday"], 2),
], cycle=2, cycle_start="2031-02-24")
away_version, AWAY = program("2031-02-20", "made-up-program-away", "Old plan", "next_in_line", [], archived=True)


def upper(sets):
    return routine("made-up-upper", "Upper", [
        planned("made-up-plan-bench", BENCH, [aim(10, 10, "warm_up")] + [aim(8, 12, rir=20)] * sets, rest=150, note="Made-up note: pause", rule=RULE),
        planned("made-up-plan-pull-up", PULL_UP, [aim(5, None)] * 3, superset=1),
        planned("made-up-plan-fly", FLY, [aim(12, 15), aim(kind="drop")] * 2, superset=1),
    ], note="Made-up note: slow")


LOWER = routine("made-up-lower", "Lower", [
    planned("made-up-plan-squat", SQUAT, squat_sets), planned("made-up-plan-plank", PLANK, [aim(secs=60, weight=None)] * 2),
    planned("made-up-plan-carry", CARRY, [aim(cm=4000)])])
program("2031-03-10", "made-up-program", "Upper lower", "next_in_line", [upper(3), LOWER])
line_version, LINE = program("2031-03-24", "made-up-program", "Upper lower", "next_in_line", [upper(4), LOWER])
save_lifting("active_program", "made-up-follow-1", {"effective_from": "2031-02-20", "program_id": "made-up-program-fixed"})
save_lifting("active_program", "made-up-follow-2", {"effective_from": "2031-03-10", "program_id": "made-up-program"})

workouts = []


def did(plan, exercise_id, number, day, minute, done):
    """One set as it was done, or as it was left open."""
    drop = plan["type"] == "drop"
    result = {"weight_g": None, "reps": None, "rir_tenths": None, "seconds": None, "distance_cm": None, "incline_tenths": None, "level_tenths": None}
    if exercise_id in (BENCH, SQUAT, FLY):
        start = {BENCH: 61235, SQUAT: 102058, FLY: 9072}[exercise_id]
        result["weight_g"] = LB45 if plan["type"] == "warm_up" else start + 1134 * lifter.randint(0, 8) - (4536 if drop else 0)
        result["reps"] = lifter.randint(1, 14)
        result["rir_tenths"] = lifter.choice([None, 0, 10, 25]) if plan["rir_tenths"] is not None else None
    elif exercise_id == PULL_UP:
        result["weight_g"] = lifter.choice([None, None, 4536, -9072])
        result["reps"] = lifter.randint(0, 11)  # 0 is a failed one
    elif exercise_id == PLANK:
        result["seconds"] = lifter.randint(30, 95)
    else:
        result.update(weight_g=22680, distance_cm=lifter.choice([2000, 4050]), seconds=lifter.choice([None, 41]))
    return {"id": f"made-up-set-{number:05d}", "type": plan["type"], "plan": plan, "done_at": at(day, 17, minute) if done else None, **result}


def workout(day, plan, program_id, finished=True, skip=0.08, name=None, easier=False):
    exercises, minute = [], 1
    for place, wanted in enumerate(plan["exercises"]):
        sets = []
        for aimed in wanted["sets"]:
            done = lifter.random() >= skip
            sets.append(did(aimed, wanted["exercise_id"], len(workouts) * 100 + minute, day, minute, done))
            minute += 1
        exercises.append({"id": f"made-up-done-{len(workouts):03d}-{place}", "plan_id": wanted["id"], "exercise_id": wanted["exercise_id"],
                          "exercise": wanted["exercise"], "superset": wanted["superset"], "rest_s": wanted["rest_s"], "note": wanted["note"], "sets": sets})
    data = {"day": str(day), "at": at(day, 17, 0), "ended_at": at(day, 17, 59) if finished else None, "name": name or plan["name"],
            "program_id": program_id, "routine_id": plan["id"], "gym_id": "made-up-gym" if len(workouts) % 2 else None, "note": "Made-up note: tired", "exercises": exercises, "easier": easier, "planned_id": None}
    workout_id = f"made-up-workout-{len(workouts):03d}"
    save_lifting("workout", workout_id, data)
    workouts.append((workout_id, data))


for days_ago in (41, 38, 34, 31, 28):
    workout(TODAY - timedelta(days=days_ago), FIXED["routines"][0], "made-up-program-fixed")
for turn, days_ago in enumerate((26, 23, 20, 18, 16, 6, 4, 2)):  # with more than a week off
    workout(TODAY - timedelta(days=days_ago), [upper(3 if days_ago > 13 else 4), LOWER][turn % 2], "made-up-program", easier=days_ago == 4)
workout(TODAY - timedelta(days=1), upper(4), "made-up-program", skip=1, name="Opened by mistake")  # finished with nothing done
workout(TODAY, upper(4), "made-up-program", finished=False, skip=0.5)
# A whole lighter week, which the cycle of a program stands still for, and one that was ended a day early.
LIGHTER = [("2031-03-10", "2031-03-16"), ("2031-03-31", "2031-04-05")]
for first_day, last_day in LIGHTER:
    save_lifting("lighter_week", f"made-up-lighter-{first_day}", {"day": first_day, "last_day": last_day})


def plan_once(record_id, day, name, exercises, program_id=None, routine_id=None):
    data = {"day": str(day), "name": name, "program_id": program_id, "routine_id": routine_id, "exercises": exercises,
            "moved_from": None, "note": None}
    return save_lifting("planned_workout", record_id, data)


plan_once("made-up-once-old", TODAY - timedelta(days=8), "Never done", [planned("made-up-once-old-1", PLANK, [aim(secs=60)])])
plan_once("made-up-once-trip", TODAY + timedelta(days=1), "Hotel gym", [
    planned("made-up-once-trip-1", PULL_UP, [aim(5, 8)] * 3, superset=1, rest=60), planned("made-up-once-trip-2", PLANK, [aim(secs=45)] * 3, superset=1),
], "made-up-program", "made-up-lower")


def cardio(days_ago, exercise_id, about, **numbers):
    """Only cardio, without a program. Its sets are never sets for a muscle."""
    day = TODAY - timedelta(days=days_ago)
    done = {"id": f"made-up-cardio-set-{days_ago}", "type": "working", "plan": None, "done_at": at(day, 7, 30), "weight_g": None, "reps": None, "rir_tenths": None,
            "seconds": None, "distance_cm": None, "incline_tenths": None, "level_tenths": None, **numbers}
    data = {"day": str(day), "at": at(day, 7, 0), "ended_at": at(day, 7, 30), "name": about["name"], "program_id": None, "routine_id": None, "gym_id": None, "note": None,
            "exercises": [{"id": f"made-up-cardio-{days_ago}", "plan_id": None, "exercise_id": exercise_id, "exercise": about, "superset": None, "rest_s": None, "note": None, "sets": [done]}],
            "easier": False, "planned_id": None}
    workouts.append((save_lifting("workout", f"made-up-cardio-workout-{days_ago}", data) and f"made-up-cardio-workout-{days_ago}", data))


# The second one is from before the app saved with an exercise that it is cardio.
cardio(12, "std-treadmill-run", exercise("Treadmill run", "quads", ["hamstrings", "glutes", "calves"], "machine", "distance_time", cardio=True), seconds=1800, distance_cm=482803, incline_tenths=25)
cardio(5, "std-stair-climber", exercise("Stair climber", "glutes", ["quads", "calves"], "machine", "time"), seconds=1200, level_tenths=80)
cardio(3, "made-up-dance-class", exercise("Made-up dance class", "calves", [], "bodyweight", "time", cardio=True), seconds=2700)
workouts.sort(key=lambda w: (w[1]["day"], instant(w[1])), reverse=True)
finished_workouts = [w for w in workouts if w[1]["ended_at"]]


def load_lb(g):
    return None if g is None else rounded(Fraction(g) * 100000 / 45359237, 2)


def told(**values):
    return {k: v for k, v in values.items() if v is not None}


def shown_machine(s):
    return {"incline_percent": s["incline_tenths"] and s["incline_tenths"] / 10, "level": s["level_tenths"] and s["level_tenths"] / 10}


def shown_target(p):
    return {**({} if p["type"] == "working" else {"type": p["type"]}), **told(
        reps_min=p["reps_min"], reps_max=p["reps_max"], weight=load_lb(p["weight_g"]), percent_of_max=p["percent_tenths"] and p["percent_tenths"] / 10,
        reps_in_reserve=p["rir_tenths"] if p["rir_tenths"] is None else p["rir_tenths"] / 10, seconds=p["seconds"],
        distance_m=p["distance_cm"] and p["distance_cm"] / 100, **shown_machine(p))}


def shown_plan(sets):
    result = []
    for target in map(shown_target, sets):
        if result and {k: v for k, v in result[-1].items() if k != "count"} == target:
            result[-1]["count"] += 1
        else:
            result.append({"count": 1, **target})
    return result


def shown_set(s):
    return {**({} if s["type"] == "working" else {"type": s["type"]}), **told(
        weight=load_lb(s["weight_g"]), reps=s["reps"], reps_in_reserve=s["rir_tenths"] if s["rir_tenths"] is None else s["rir_tenths"] / 10,
        seconds=s["seconds"], distance_m=s["distance_cm"] and s["distance_cm"] / 100, **shown_machine(s))}


def in_lighter_week(key):
    return any(first_day <= key <= last_day for first_day, last_day in LIGHTER)


def shown_workout(workout_id, w):
    result = {"id": workout_id, "date": w["day"], "name": w["name"], "started_at": w["at"], **told(program_id=w["program_id"], routine_id=w["routine_id"]), "exercises": []}
    if in_lighter_week(w["day"]):
        result["in_lighter_week"] = True
    result.update({"ended_at": w["ended_at"]} if w["ended_at"] else {"still_going_on": True})
    result.update({"made_easier": True} if w["easier"] else {})
    for e in w["exercises"]:
        left = sum(s["done_at"] is None for s in e["sets"])
        result["exercises"].append({"exercise_id": e["exercise_id"], "name": e["exercise"]["name"], **told(superset=e["superset"]),
                                    **({"planned": shown_plan([s["plan"] for s in e["sets"]])} if e["sets"][0]["plan"] else {}), "done": [shown_set(s) for s in e["sets"] if s["done_at"]],
                                    **({"sets_not_done": left} if left else {})})
    return result


def estimate(s):
    """The estimated max in exact grams, before rounding to whole ones."""
    effort = Fraction((s["reps"] or 0) * 10 + (s["rir_tenths"] or 0), 10)
    if s["type"] != "working" or not s["reps"] or (s["weight_g"] or 0) <= 0 or effort > 12:
        return None
    return rounded(Fraction(s["weight_g"] * 36) / (37 - effort), 0)


def history(exercise_id):
    sessions = []  # newest first
    for workout_id, w in finished_workouts:
        done = [s for e in w["exercises"] if e["exercise_id"] == exercise_id for s in e["sets"] if s["done_at"]]
        if done:
            sessions.append((workout_id, w["day"], done))
    tracking = EXERCISES[exercise_id]["tracking"]
    working = [(s, workout_id, day) for workout_id, day, done in reversed(sessions) for s in done if s["type"] == "working"]
    carried = ("weight", lambda s: s["weight_g"], lambda v: (load_lb(v), "lb"))
    kinds = {
        "weight_reps": [("estimated_max", estimate, lambda v: (lb(v), "lb")), ("weight", lambda s: s["weight_g"] if s["reps"] else None, lambda v: (load_lb(v), "lb"))],
        "bodyweight_reps": [("weight", lambda s: (s["weight_g"] or 0) if s["reps"] else None, lambda v: (load_lb(v), "lb")),
                            ("reps", lambda s: s["reps"] if s["reps"] and (s["weight_g"] or 0) >= 0 else None, lambda v: (v, "reps"))],
        "time": [carried, ("time", lambda s: s["seconds"], lambda v: (v, "seconds"))],
        "distance_time": [carried, ("distance", lambda s: s["distance_cm"], lambda v: (v / 100, "m"))],
    }[tracking]
    bests = []
    for record, value, shown in kinds:
        counted = [x for x in working if value(x[0]) is not None]
        most = max((value(s) for s, _, _ in counted), default=0)
        if most:
            s, workout_id, day = next(x for x in counted if value(x[0]) == most)
            bests.append({"record": record, "value": shown(most)[0], "unit": shown(most)[1], "date": day, "workout_id": workout_id, "set": shown_set(s)})
    result = []
    made_easier = {workout_id for workout_id, w in finished_workouts if w["easier"]}
    for workout_id, day, done in sessions:
        guesses = [estimate(s) for s in done if tracking == "weight_reps" and estimate(s)]
        result.append({"workout_id": workout_id, "date": day, **({"made_easier": True} if workout_id in made_easier else {}), **({"estimated_max": lb(max(guesses))} if guesses else {}), "sets": [shown_set(s) for s in done]})
    return {"unit": "lb", "exercise": {"id": exercise_id, **EXERCISES[exercise_id]}, "records": bests, "times_done": len(sessions), "sessions": result}


def muscle_sets(keys):
    muscles = {}
    for _, w in finished_workouts:
        for e in w["exercises"] if w["day"] in keys else []:
            n = sum(s["done_at"] is not None and s["type"] == "working" for s in e["sets"])
            is_cardio = e["exercise"]["cardio"] or e["exercise_id"] == "std-stair-climber"
            if n and e["exercise"]["tracking"] != "distance_time" and not is_cardio:
                muscles.setdefault(e["exercise"]["main_muscle"], [0, 0])[0] += n
                for other in e["exercise"]["other_muscles"]:
                    muscles.setdefault(other, [0, 0])[1] += n
    return {"workouts": sum(w["day"] in keys for _, w in finished_workouts), "sets": sum(m[0] for m in muscles.values())}, muscles


def lifting_week(start, keys):
    counts, muscles = muscle_sets(keys)
    return {"week_of": start, "from": keys[0], "to": keys[-1], **counts, "by_muscle": {m: {"sets": a, "more_as_a_helper": b} for m, (a, b) in muscles.items()}}


def lifting_weeks(first, last):
    groups = {}
    for key in days_in(first, last):
        d = date.fromisoformat(key)
        groups.setdefault(str(d - timedelta(days=(d.weekday() + 1) % 7)), []).append(key)
    return [lifting_week(start, keys) for start, keys in groups.items()]


def shown_program(version, p, **cycle):
    return {"program_id": p["program_id"], "version": version, "name": p["name"], "changed_on": p["effective_from"], "order": p["order"], **cycle, "routines": [
        {"id": r["id"], "name": r["name"], **({"weekdays": r["weekdays"], "week": r["week"]} if p["order"] == "weekdays" else {}), "exercises": [
            {"id": e["id"], "exercise_id": e["exercise_id"], "name": e["exercise"]["name"], **told(superset=e["superset"], rest_seconds=e["rest_s"]), "sets": shown_plan(e["sets"]),
             **({"next_weight_rule": {"method": "weight", "add": 5, "good_workouts": 2, "bad_workouts": None, "back_off_percent": 10}} if e["progression"] else {})}
            for e in r["exercises"]]} for r in p["routines"]]}


# Both lighter weeks are over, so the program goes on after the last workout outside of them.
last_done = next(w for _, w in finished_workouts if not in_lighter_week(w["day"]) and w["program_id"] == "made-up-program" and any(s["done_at"] for e in w["exercises"] for s in e["sets"]))
next_up = {"made-up-upper": LOWER, "made-up-lower": LINE["routines"][0]}[last_done["routine_id"]]
expected["last_rev"] = rev
expected["answers"]["get_overview"]["lifting"] = {
    "program": "Upper lower", "next_up": [next_up["name"]], "last_workout": {"date": finished_workouts[0][1]["day"], "name": finished_workouts[0][1]["name"]},
    "last_7_days": {"from": ago(6), "to": ago(0), **muscle_sets(days_in(ago(6), ago(0)))[0]},
    "last_28_days": {"from": ago(27), "to": ago(0), **muscle_sets(days_in(ago(27), ago(0)))[0]}}
expected["answers"]["get_workouts"] = {"found": len(workouts), "unit": "lb", "workouts": [shown_workout(*w) for w in workouts]}
expected["answers"]["get_exercise_history"] = {e: history(e) for e in EXERCISES}
expected["answers"]["get_weekly_sets"] = {"weeks": lifting_weeks("2031-02-20", str(TODAY))}
expected["answers"]["get_programs"] = {
    "unit": "lb", "following": {"program_id": "made-up-program", "name": "Upper lower"}, "next_up": [{"id": next_up["id"], "name": next_up["name"]}],
    "one_time_workouts": [{"id": "made-up-once-trip", "day": str(TODAY + timedelta(days=1)), "name": "Hotel gym", "instead_of_routine": "made-up-lower", "exercises": [
        {"exercise_id": PULL_UP, "name": "Pull-up", "superset": 1, "rest_seconds": 60, "sets": [{"count": 3, "reps_min": 5, "reps_max": 8}]},
        {"exercise_id": PLANK, "name": "Long plank", "superset": 1, "sets": [{"count": 3, "seconds": 45}]}]}],
    "program": shown_program(line_version, LINE),
    "other_programs": [{"program_id": "made-up-program-fixed", "version": fixed_version, "name": "Two-week block"},
                       {"program_id": "made-up-program-away", "version": away_version, "name": "Old plan", "put_away": True}],
    "exercise_settings": [{"exercise_id": SQUAT, "name": "Barbell squat", "max": 315, "rest_seconds": 180},
                          {"exercise_id": PLANK, "name": "Long plank", "suggests_weights": False}],
    "gyms": [{"id": "made-up-gym", "name": "Made-up gym", "unit": "lb", "bars": [{"name": "Bar", "equipment": "barbell", "weight": 45}],
              "plates": [{"weight": 45}, {"weight": 25, "pairs": 2}, {"weight": 5, "pairs": 1}], "dumbbells": [25, 50],
              "machines": [{"exercise_id": FLY, "name": "Made-up ring fly", "empty_weight": 0, "plates_on": "one end"}]}]}
# The Monday that starts the cycle is in the week of Sunday 23 February, six weeks before today's. It stood still for
# the whole lighter week, so five weeks count.
expected["answers"]["get_programs_fixed"] = {"program": shown_program(fixed_version, FIXED, cycle_weeks=2, week_now=2)}



# ---- Habits. docs/HABITS.md has the rules in words. The app works them out and sends the result, so habits.json holds
# both: what the app has saved, and what it must send.
EVERY_DAY = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]
WEEKS_SENT = 26
dice = random.Random(20310407)  # its own, so that the data above stays the same
saved_habits, habits, ticks, counts = [], {}, {}, {}


def save_habit(kind, record_id, data):
    saved_habits.append({"kind": kind, "id": record_id, "rev": rev + len(saved_habits) + 1, "data": data})
    return saved_habits[-1]


def habit(habit_id, name, start, weekdays=None, times=None, auto=None, paused=False, goal=None):
    data = {"effective_from": start, "habit_id": habit_id, "name": name, "weekdays": weekdays, "times_a_week": times, "auto": auto, "paused": paused, "goal": goal}
    habits.setdefault(habit_id, []).append(save_habit("habit", f"made-up-version-{len(saved_habits):03d}", data))


def tick(habit_id, key):
    ticks.setdefault(habit_id, set()).add(key)
    save_habit("habit_check", f"{habit_id}-{key}", {"day": key, "habit_id": habit_id})


def count(habit_id, key, amount):
    counts.setdefault(habit_id, {})[key] = amount
    save_habit("habit_count", f"{habit_id}-{key}", {"day": key, "habit_id": habit_id, "amount": amount})


habit("made-up-weigh-in", "Weigh in", "2031-02-24", ["monday", "thursday", "friday"], auto="weigh_in")
habit("made-up-stretch", "Stretch", "2031-03-01", EVERY_DAY)
habit("made-up-read", "Read 10 pages", "2031-03-03", times=4)
habit("made-up-shower", "Cold shower", "2031-03-05", EVERY_DAY)
habit("made-up-protein", "Hit protein", "2031-03-10", EVERY_DAY, auto="protein")
habit("made-up-log", "Log food", "2031-03-13", times=6, auto="food_logged")
# One that began with a single tick, then counted glasses, then asked for more of them.
habit("made-up-water", "Drink water", "2031-03-17", EVERY_DAY)
habit("made-up-shower", "Cold shower", "2031-03-20", EVERY_DAY, paused=True)
habit("made-up-water", "Drink water", "2031-03-20", EVERY_DAY, goal={"amount": 6, "unit": "glasses", "step": 1})
habit("made-up-read", "Read 10 pages", "2031-03-26", times=3)
habit("made-up-water", "Drink water", "2031-03-31", EVERY_DAY, goal={"amount": 8, "unit": "glasses", "step": 1})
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
tick("made-up-water", "2031-03-18")
for n, key in enumerate(days_in("2031-03-20", str(TODAY))):
    if n % 5 != 4:
        count("made-up-water", key, 5 + n % 5)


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
    counted = counts.get(habit_id, {})
    own = own | {k for k, amount in counted.items() if (goal := version_on(versions, k)["goal"]) and amount >= goal["amount"]}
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

    def amount(key, unit):
        """What was counted that day, or None if it wasn't counted in this unit."""
        v = version_on(versions, key)
        if not v["goal"] or v["goal"]["unit"] != unit:
            return None
        return counted.get(key, 0 if going(key) else None)

    result = []
    for start in [k for k in letters if weekday(k) == "sunday"][-WEEKS_SENT:]:
        week = [k for k in days_in(start, add_days(start, 6)) if k in letters]
        text = "".join(letters[k] for k in week)
        rule = version_on(versions, week[-1])
        times = rule["times_a_week"]
        toward = text.count("d") + (text.count("e") if times else 0)
        result.append({"from": start, "days": text, "done": toward, "planned": times or text.count("d") + text.count("m"),
                       "extra": 0 if times else text.count("e"), "strength": strengths[week[-1]],
                       "amounts": [amount(k, rule["goal"]["unit"]) for k in week] if rule["goal"] else None})
    return result


sent_habits = [{
    "id": habit_id, "version": versions[-1]["rev"], "name": versions[-1]["data"]["name"], "since": versions[0]["data"]["effective_from"],
    **{field: versions[-1]["data"][field] for field in ("effective_from", "weekdays", "times_a_week", "auto", "paused", "goal")},
    "needs_target": False, "weeks": habit_weeks(versions),
} for habit_id, versions in habits.items()]


def shown_goal(h):
    goal = h["goal"]
    return {"daily_goal": {"amount": goal["amount"], "unit": goal["unit"], "each_tap_adds": goal["step"]}} if goal else {}


def shown_habit(h, count):
    def dates(week, letters):
        return [add_days(week["from"], n) for n, letter in enumerate(week["days"]) if letter in letters]
    earliest = add_days(sunday_before(str(TODAY)), -7 * (count - 1))
    return {
        "id": h["id"], "version": h["version"], "name": h["name"], "schedule": {"weekdays": h["weekdays"], "times_a_week": h["times_a_week"]},
        "ticks_itself_by": h["auto"], **shown_goal(h), "paused": h["paused"], "since": h["since"], "schedule_since": h["effective_from"], "strength": h["weeks"][-1]["strength"],
        "weeks": [{"week_of": w["from"], "done": w["done"], "planned": w["planned"], "extra": w["extra"], "strength": w["strength"],
                   "done_on": dates(w, "de"), "missed_on": dates(w, "m"),
                   **({"amounts_by_day": w["amounts"]} if w["amounts"] else {})} for w in h["weeks"] if w["from"] >= earliest]}


expected["last_habit_rev"] = rev + len(saved_habits)
expected["answers"]["get_habits"] = {"as_of": str(TODAY), "habits": [shown_habit(h, 4) for h in sent_habits]}
expected["answers"]["get_overview"]["habits"] = {"as_of": str(TODAY), "active": [
    {"name": h["name"], **shown_goal(h), **({"amount_that_day": h["weeks"][-1]["amounts"][-1]} if h["goal"] else {}), "schedule": {"weekdays": h["weekdays"], "times_a_week": h["times_a_week"]}, "strength": h["weeks"][-1]["strength"],
     "done_that_day": h["weeks"][-1]["days"][-1] in "de", "done_that_week": h["weeks"][-1]["done"]} for h in sent_habits if not h["paused"]]}
(HERE / "habits.json").write_text(json.dumps({"saved": saved_habits, "sent": {"day": str(TODAY), "habits": sent_habits}}, indent=1) + "\n")
(HERE / "workouts.json").write_text(json.dumps({"saved": saved_lifting, "sent": sent_lifting}, indent=1) + "\n")
(HERE / "records.json").write_text(json.dumps(records, indent=1, ensure_ascii=False) + "\n")
(HERE / "expected.json").write_text(json.dumps(expected, indent=1, ensure_ascii=False) + "\n")
print(len(records), "records")
