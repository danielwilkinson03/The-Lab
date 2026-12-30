#!/usr/bin/env python3
"""Lives through several made-up days on a running simulated phone, starting from over a year of made-up history.

Usage: week_check.py <app.apk> <folder for pictures>
phone_check.py looks at each feature on an empty phone. This looks at what only shows with time and a full history:
restoring a big backup, how fast screens open, midnight, targets that differ by day and update themselves, a whole workout, the weekly
review, automatic backups, and the app being closed right after a tap. At the end it compares every restored record with the phone's.
This erases The Lab from that phone first, so it refuses real ones.
"""
import datetime
import gzip
import hashlib
import json
import pathlib
import re
import sqlite3
import sys
import tempfile
import time

from phone_check import (PACKAGE, ScreenReader, adb, become_root, highest, highest_is, lowest, save_picture, screen, scroll_down_to, scroll_to,
                         tap, wait_for)
from update_check import DATA, ESTIMATES, compare, saved_on_phone

COPIES = f"{DATA}/files/backups"
THURSDAY = datetime.date(2031, 4, 3)
HISTORY_DAYS = 420
# On GitHub's machines, which are much slower than a Pixel. This only catches pages that get stuck on a long history.
SLOWEST_PAGE = 8

EXERCISES = {
    "std-barbell-squat": ("Barbell squat", "quads", ["glutes"], "barbell", 100_000),
    "std-barbell-bench-press": ("Barbell bench press", "chest", ["front_delts", "triceps"], "barbell", 80_000),
    "std-lat-pulldown": ("Lat pulldown", "lats", ["biceps"], "cable", 60_000),
}
FOODS = [(8, "Overnight oats with berries", 520, 32, 74, 11), (12, "Chicken, rice and vegetables", 760, 58, 88, 17),
         (16, "Greek yogurt and a banana", 310, 24, 46, 4), (19, "Salmon, potatoes and a very long made-up side dish name", 820, 49, 81, 32)]


def moment(day, hour, minute=0):
    return f"{day}T{hour:02}:{minute:02}:00Z"


def utc(day, hour, minute=0):
    return datetime.datetime.combine(day, datetime.time(hour, minute), datetime.timezone.utc)


def nutrients(kcal, protein, carbs, fat):
    return {"energy_cal": kcal * 1000, "protein_mg": protein * 1000, "carbs_mg": carbs * 1000, "fat_mg": fat * 1000, "fiber_mg": None}


def exercise(exercise_id):
    name, muscle, others, equipment, _ = EXERCISES[exercise_id]
    return {"name": name, "main_muscle": muscle, "other_muscles": others, "equipment": equipment, "tracking": "weight_reps"}


def planned_set():
    return {"type": "working", "reps_min": 8, "reps_max": 12, "weight_g": None, "percent_tenths": None, "rir_tenths": None,
            "seconds": None, "distance_cm": None}


def history():
    """Over a year of eating, weighing, training and habits, up to the day before THURSDAY."""
    first = THURSDAY - datetime.timedelta(days=HISTORY_DAYS)
    records = [
        ("preferences", "the-only-preferences", {"weight_unit": "lb", "week_starts_on": "monday"}),
        ("program", "made-up-program-v1", {
            "effective_from": str(first), "program_id": "made-up-program", "name": "Made-up full body", "order": "next_in_line",
            "routines": [{"id": "made-up-routine", "name": "Full body", "exercises": [
                {"id": f"plan-{key}", "exercise_id": key, "exercise": exercise(key), "sets": [planned_set()] * 3, "superset": None,
                 "rest_s": 60, "note": None, "progression": None} for key in EXERCISES], "weekdays": [], "week": None, "note": None}],
            "cycle_weeks": 1, "cycle_start": None, "archived": False}),
        ("active_program", "made-up-active", {"effective_from": str(first), "program_id": "made-up-program"}),
        ("set_goals", "made-up-goals", {"effective_from": str(first), "goals": [{"muscles": ["chest"], "sets": 3}], "workouts_a_week": None}),
        # Only an approved suggestion from Claude makes one, and there is no relay here.
        ("planned_workout", "made-up-once", {
            "day": str(THURSDAY + datetime.timedelta(days=20)), "name": "Made-up hotel gym", "program_id": None, "routine_id": None,
            "exercises": [{"id": "made-up-once-0", "exercise_id": "std-lat-pulldown", "exercise": exercise("std-lat-pulldown"),
                           "sets": [planned_set()] * 2, "superset": None, "rest_s": 60, "note": None, "progression": None}]}),
        # A workout that the app moved. Only programs with fixed days have those, and this one isn't followed.
        ("planned_workout", "made-up-moved", {
            "day": str(THURSDAY + datetime.timedelta(days=21)), "name": "Made-up moved workout", "program_id": "made-up-other",
            "routine_id": "made-up-other-routine", "moved_from": str(THURSDAY + datetime.timedelta(days=20)), "note": "Made-up note",
            "exercises": [{"id": "made-up-moved-0", "plan_id": "made-up-other-0", "exercise_id": "std-lat-pulldown",
                           "exercise": exercise("std-lat-pulldown"), "sets": [planned_set()] * 2, "superset": None, "rest_s": 60,
                           "note": None, "progression": None}]}),
        # Over since February, so that there is an answer to look at.
        ("experiment", "made-up-experiment", {
            "day": str(THURSDAY - datetime.timedelta(days=120)), "what": "caffeine", "name": None, "day_before": False, "carbs_mg": None,
            "bed_by": None, "weeks": [True, False, False, True, False, True, True, False], "left_out": [], "waited": [], "last_day": None}),
    ]
    for habit_id, name, auto in [("made-up-stretch", "Stretch", None), ("made-up-calories", "Hit my calories", "calories"),
                                 ("made-up-weighing", "Weigh in", "weigh_in")]:
        records.append(("habit", f"{habit_id}-v1", {
            "effective_from": str(first), "habit_id": habit_id, "name": name,
            "weekdays": ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"], "times_a_week": None,
            "auto": auto, "paused": False}))
    records.append(("habit_reminder", "made-up-stretch", {"habit_id": "made-up-stretch", "time": "21:00"}, utc(first, 12)))
    for n in range(HISTORY_DAYS):
        day = first + datetime.timedelta(days=n)
        # Slowly up, with the usual jumps from day to day.
        grams = 76_000 + n * 12 + (n * 37 % 11 - 5) * 90
        records.append(("weigh_in", f"weigh-{n}", {"day": str(day), "at": moment(day, 7, 10), "weight_g": grams}))
        for hour, name, *numbers in FOODS:
            records.append(("food_entry", f"food-{n}-{hour}", {
                "day": str(day), "at": moment(day, hour, n % 40), "name": name, "brand": None, "source": "custom", "amount": 1.0,
                "unit": "1 serving", "weight_mg": None, **nutrients(*numbers), "food_id": None}))
        if n % 7 != 6:
            # Ticked at ten past seven, which the app only knows from when it was saved.
            records.append(("habit_check", f"made-up-stretch-{day}", {"day": str(day), "habit_id": "made-up-stretch"}, utc(day, 7, 10)))
        if n % 2 == 0:
            done = []
            for key, (*_, start) in EXERCISES.items():
                sets = [{"id": f"set-{n}-{key}-{i}", "type": "working", "plan": planned_set(), "done_at": moment(day, 17, 5 * i),
                         "weight_g": start + n // 28 * 1250, "reps": 8 + (n // 2 + 3) % 4, "rir_tenths": None, "seconds": None,
                         "distance_cm": None} for i in range(3)]
                done.append({"id": f"done-{n}-{key}", "plan_id": f"plan-{key}", "exercise_id": key, "exercise": exercise(key),
                             "superset": None, "rest_s": 60, "note": None, "sets": sets})
            records.append(("workout", f"workout-{n}", {
                "day": str(day), "at": moment(day, 17), "ended_at": moment(day, 18), "name": "Full body",
                "program_id": "made-up-program", "routine_id": "made-up-routine", "gym_id": None, "note": None, "exercises": done}))
    return records


def write_backup(path, records, saved_at):
    """The format is described in Backup.kt. A record can end with the time it was saved, if that isn't [saved_at]."""
    def line(value):
        return json.dumps(value, ensure_ascii=False, separators=(",", ":")) + "\n"

    saved_ms = int(saved_at.timestamp() * 1000)
    text = line({"format": "the-lab-backup", "data_version": 25, "saved_at": saved_at.strftime("%Y-%m-%dT%H:%M:%SZ"),
                 "rev": len(records), "records": len(records)})
    for rev, (kind, record_id, data, *at) in enumerate(records, 1):
        text += line({"kind": kind, "id": record_id, "rev": rev, "saved_at": int(at[0].timestamp() * 1000) if at else saved_ms, "data": data})
    text += line({"sha256": hashlib.sha256(text.encode()).hexdigest()})
    path.write_bytes(gzip.compress(text.encode()))


def has(words):
    return lambda found: next((item for item in found if words in item[0]), None)


def starts(words):
    return lambda found: next((item for item in found if item[0].startswith(words)), None)


def described(label):
    return lambda _: lowest(label)(screen("content-desc"))


def tap_in_notification(description, title, button):
    """Android folds notifications, and puts those of one app in a group that is folded too. This unfolds what it takes."""
    for _ in range(4):
        news = wait_for(f"{description}: the notification is there", has(title))
        if lowest(button)(screen()):
            break
        # Every notification has the same arrow, so this takes the one closest to the right title.
        arrows = [item for item in screen("content-desc") if item[0] == "Expand"]
        if arrows:
            tap(min(arrows, key=lambda item: abs(item[2] - news[2])))
        time.sleep(1.5)
    tap(wait_for(description, lowest(button)))


def set_clock(day, clock):
    """[clock] is hours, minutes and seconds."""
    adb("shell", "date", f"{day:%m%d}{clock[:2]}{clock[3:5]}{day:%Y}.{clock[6:] or '00'}")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.TIME_SET")


def keep_day(day, clock):
    """
    A phone that has just started can still put its clock back to the real time after it was set. All of the made-up
    history would then lie in the future, so look before relying on it, and set it once more.
    """
    shown = adb("shell", "date", "+%F").strip()
    if shown != str(day):
        print(f"The simulated phone's date went to {shown}. Setting it to {day} again")
        set_clock(day, clock)


def open_app():
    took = re.search(r"TotalTime: (\d+)", adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity"))
    print(f"The app opened in {took.group(1)} ms" if took else "The app opened")


def stop_dead():
    """
    Ends the app with no warning, and waits until Android has noticed. Opened before that, Android hands the tap
    to the app that is already gone, and the Home Screen stays.
    """
    process = adb("shell", "pidof", PACKAGE).strip()
    adb("shell", "pkill", "-9", "-f", PACKAGE, check=False)
    deadline = time.time() + 20
    while not re.search(rf"am_proc_died.*\b{process}\b", adb("logcat", "-d", "-b", "events", "-s", "am_proc_died")):
        if time.time() > deadline:
            raise SystemExit("FAILED: Android never noticed that the app was stopped")
        time.sleep(0.2)


def open_tab(name, ready):
    """Goes to a tab's first page and says how long it took until [ready] was on it."""
    started = time.time()
    tap(wait_for(f"the {name} tab is visible", lowest(name)))
    if not highest_is(name)(screen()):  # Another of the tab's pages was open. A second tap goes to its first.
        tap(wait_for(f"the {name} tab is visible", lowest(name)))
    wait_for(f"the {name} tab opens", highest_is(name))
    wait_for(f"{name} shows its numbers", ready)
    took = time.time() - started
    print(f"OK: {name} was ready within {took:.1f} seconds")
    if took > SLOWEST_PAGE:
        raise SystemExit(f"FAILED: {name} took {took:.1f} seconds with a long history")


def type_keys(keys):
    for key in keys:
        tap(wait_for(f"the {key} key is visible", described(key)))


def restore(name, records, saved_at):
    """Brings back a made-up backup file through Android's own file screen."""
    with tempfile.TemporaryDirectory() as folder:
        path = pathlib.Path(folder) / name
        write_backup(path, records, saved_at)
        adb("push", str(path), f"/sdcard/Download/{name}")
    # Android's file screen starts with recent files, and this phone thinks it is another year.
    adb("shell", "touch", f"/sdcard/Download/{name}")
    adb("shell", "content", "call", "--uri", "content://media/", "--method", "scan_file", "--arg", f"/sdcard/Download/{name}")
    tap(wait_for("the Today tab is visible", lowest("Today")))
    wait_for("Today opens", highest_is("Today"))
    # Right after its first start the app can miss that a finger moves, and take a swipe for a tap on a card.
    time.sleep(3)
    scroll_to("top")
    tap(wait_for("the settings button is visible", described("Settings")))
    wait_for("Settings opens", highest_is("Settings"))
    tap(scroll_down_to("the restore button is visible", lowest("Restore a backup")))
    tap(wait_for("the app asks which backup", lowest("Choose a file")))
    wait_for("Android's file screen opens", lowest("Recent files"))
    if not has(name)(screen()):
        tap(wait_for("its list of places can be opened", described("Show roots")))
        tap(wait_for("the downloads folder is listed", lowest("Downloads")))
    tap(wait_for("the backup file is listed", has(name)))
    wait_for("the app says what is in it", has(f"{len(records):,} record"))
    started = time.time()
    tap(wait_for("the app asks before restoring", lowest("Restore")))
    scroll_down_to("the restore finishes", has("Restored. "))
    print(f"OK: {len(records):,} records were restored within {time.time() - started:.0f} seconds")
    scroll_to("top")
    tap(wait_for("the back button is visible", described("Back")))
    wait_for("Today opens again", highest_is("Today"))


def copies():
    """The automatic backups on the phone, oldest first."""
    names = adb("shell", f"ls {COPIES} 2>/dev/null || true").split()
    return sorted((name for name in names if name.startswith("copy-")), key=lambda name: int(name.split("-")[1]))


def all_backed_up():
    """Asks the app's own database, the way AutoBackup does, whether anything was logged after the newest automatic backup."""
    with tempfile.TemporaryDirectory() as folder:
        for name in adb("shell", f"ls {DATA}/databases").split():
            if name.startswith("the-lab.db"):
                adb("pull", f"{DATA}/databases/{name}", f"{folder}/{name}", check=False)
        connection = sqlite3.connect(f"{folder}/the-lab.db")
        try:
            newest = connection.execute("SELECT CAST(value AS INTEGER) FROM state WHERE name = 'auto_backup_rev'").fetchone()
            # The list of automatic changes doesn't make the app save a backup either.
            left_out = ", ".join(f"'{kind}'" for kind in (*ESTIMATES, "automatic_change"))
            changed = connection.execute(f"SELECT COUNT(*) FROM records WHERE rev > ? AND kind NOT IN ({left_out})", newest or (0,))
            return changed.fetchone() == (0,)
        except sqlite3.DatabaseError:
            return False  # Copied in the middle of a save. The next look gets a whole one.
        finally:
            connection.close()


def back_up():
    """
    Has Android run the automatic backup now, and waits until everything logged so far is in it. The app may have saved a
    copy by itself moments ago, because it does when the last one is a day old. Then there is nothing left to save.
    """
    adb("shell", "cmd", "jobscheduler", "run", "-f", PACKAGE, "4201")
    deadline = time.time() + 60
    while not all_backed_up():
        if time.time() > deadline:
            raise SystemExit(f"FAILED: the automatic backup didn't run. On the phone: {copies()}")
        time.sleep(0.5)


def check_copies(saved):
    """One copy is kept for each day, and the newest must hold exactly what is on the phone."""
    names = copies()
    if len(names) != 3:
        raise SystemExit(f"FAILED: there should be a backup from each of three days, not {names}")
    with tempfile.TemporaryDirectory() as folder:
        adb("pull", f"{COPIES}/{names[-1]}", f"{folder}/copy.gz")
        lines = gzip.decompress(pathlib.Path(folder, "copy.gz").read_bytes()).decode().split("\n")
    in_copy = {(line["kind"], line["id"]): line["data"] for line in map(json.loads, lines[1:-2]) if line["data"] and line["kind"] not in ESTIMATES}
    on_phone = {key: fields["json"] for key, fields in saved.items() if fields["json"]}
    if in_copy != on_phone:
        raise SystemExit("FAILED: the newest automatic backup differs from what is on the phone")
    print(f"OK: automatic backups from {len(names)} days are kept, and the newest has all {len(in_copy):,} records")


def check_history(past):
    """Everything that was restored must still be there, exactly as it was. Closes the app, and answers with all that is saved."""
    saved, _ = saved_on_phone(with_settings=False)
    problems = []
    for kind, record_id, data, *_ in past:
        if kind == "habit_reminder":
            data = data | {"time": "07:10"}  # the better time that was accepted
        now = saved.get((kind, record_id))
        problems += compare({(kind, record_id): {"json": data}}, {(kind, record_id): now} if now else {})
    if problems:
        raise SystemExit(f"FAILED: {len(problems)} records were lost or changed:\n" + "\n".join(problems[:20]))
    print(f"OK: all {len(past):,} restored records are as they were, but for the reminder that was moved")
    return saved


def quick_add(kcal):
    tap(wait_for("food can be added", lowest("Add food")))
    tap(wait_for("quick add is offered", lowest("Quick add")))
    type_keys(kcal)


def main(apk, folder):
    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise SystemExit("This is not a simulated phone. Stopping before anything is erased.")
    pictures = pathlib.Path(folder)
    pictures.mkdir(parents=True, exist_ok=True)

    def picture(name):
        save_picture(pictures / f"days-{name}.png")

    become_root()
    adb("shell", "settings", "put", "global", "auto_time", "0")
    adb("shell", "settings", "put", "global", "auto_time_zone", "0")
    adb("shell", "cmd", "alarm", "set-timezone", "UTC")
    set_clock(THURSDAY, "07:30")
    adb("uninstall", PACKAGE, check=False)
    adb("install", apk)
    adb("logcat", "-c")
    open_app()

    # Day 1: a new phone gets a long history back.
    past = history()
    restore("the-lab-backup-made-up.gz", past, datetime.datetime(2031, 4, 3, 6, tzinfo=datetime.timezone.utc))
    adb("shell", "am", "force-stop", PACKAGE)
    keep_day(THURSDAY, "07:35")
    open_app()
    # It is 7:30. The made-up history has a weigh-in and a stretch at 7:10, and breakfast after 8.
    wait_for("Today suggests to weigh in", has("Usually around 7:15 AM"))
    picture("today-after-restore")
    time.sleep(1)  # A suggestion that just appeared ignores taps for a moment.
    tap(wait_for("a suggestion can be put off", lowest("Not now")))
    wait_for("the habit that is usually done now is next", has("Check off"))
    time.sleep(1)
    tap(wait_for("it can be put off too", lowest("Not now")))
    wait_for("the usual breakfast is next", has("Your usual breakfast"))
    picture("today-next-breakfast")
    print("OK: Today suggests what is usually done at this time")
    scroll_down_to("Today shows the workout that is next", has("Full body"))
    scroll_to("top")
    open_tab("Weight", has("Estimated from your weigh-ins"))
    picture("weight")
    # This card comes with the last things the page reads.
    open_tab("Workouts", has("is stuck"))
    picture("workouts")
    # Last week's sets were all done and went up, so the chest can have one more. Undone again, because the rest counts on 9 sets.
    scroll_down_to("a set more is suggested for the chest", has("4 sets, up 1"))
    tap(scroll_down_to("the suggestion can be used", lowest("Use")))
    wait_for("the chest has a set more", has("Chest from 3 to 4 sets a week"))
    picture("sets-adjusted")
    tap(scroll_down_to("it can be undone", lowest("Undo")))
    scroll_to("top")
    wait_for("nothing is left of it", lambda found: not has("Your sets changed")(found) and highest_is("Workouts")(found))
    print("OK: weekly sets adjust from past workouts, and that can be undone")
    open_tab("Habits", has("strength"))
    picture("habits")
    tap(scroll_down_to("the food calendar is on the Habits tab", has("Weigh-ins")))
    wait_for("over a year of weigh-ins has a calendar", has("Tap a day to add or correct its weigh-in."))
    picture("calendar-month")
    tap(wait_for("the calendar can show a year", lowest("Year")))
    picture("calendar-year")
    scroll_down_to("a month of the year can be opened", has("Tap a month to open it."))
    scroll_to("top")
    tap(wait_for("the page can be left", described("Back")))
    wait_for("the Habits tab is back", has("Weigh-ins"))
    scroll_to("top")
    print("OK: over a year of history shows in the calendars")
    tap(scroll_down_to("a better time for the reminder is offered", lowest("Change to 7:10 AM")))
    wait_for("the offer is gone", lambda found: not has("instead of 9:00 PM")(found))
    scroll_to("top")
    open_tab("Food", lowest("Log this meal"))
    # The usual breakfast is offered above it.
    scroll_down_to("yesterday can be copied", lowest("Copy everything from yesterday"))

    # The history is enough to know the calories burned, so choosing a phase takes no typing.
    tap(scroll_down_to("the targets card is visible", lowest("Targets")))
    wait_for("the calories burned are known", has("kcal a day"))
    picture("targets-before")
    tap(wait_for("a phase can be chosen", lowest("Choose a phase")))
    wait_for("the estimate is used", has("You burn about"))
    picture("phase")
    type_keys(["Next", "Next"])
    wait_for("the targets are worked out", highest_is("Daily targets"))
    picture("phase-targets")
    type_keys(["Start"])
    wait_for("the bulk has started", has("Since today"))
    picture("targets")
    tap(wait_for("the back button is visible", described("Back")))
    wait_for("the Food tab is back, where it was scrolled to", lowest("Add food"))
    scroll_to("top")

    # The usual breakfast, with one tap.
    set_clock(THURSDAY, "08:10")
    tap(wait_for("the usual breakfast is offered", lowest("Log this meal")))
    wait_for("breakfast is logged", has("520"))
    picture("usual-breakfast")

    # A whole workout: three exercises with three sets each.
    set_clock(THURSDAY, "17:00")
    open_tab("Workouts", lowest("Start Full body"))
    # On a great day it looks for a record through the whole history.
    for answer in ["Sleep 5 of 5", "Muscles 4 of 5", "Energy 4 of 5"]:
        tap(wait_for(f"{answer} can be chosen", described(answer)))
    wait_for("a great day is one to push", lowest("Go for it"))
    picture("great-day")
    # Only a look at the shorter one, which knows the pace from the made-up history.
    tap(wait_for("the workout can be made shorter", lowest("Short on time")))
    wait_for("the length comes from past workouts", has("going by your last 5 workouts"))
    picture("short-on-time")
    tap(wait_for("the back button is visible", described("Back")))
    tap(wait_for("the workout can be started", lowest("Start Full body")))
    ScreenReader.never_still = True
    names = [name for name, *_ in EXERCISES.values()]
    started = time.time()
    for done in range(1, 10):
        tap(wait_for(f"set {done} can be logged with one tap", starts("Log ")))
        # The page follows along to the next exercise, so the line above the button is what always shows.
        upcoming = f"{names[done // 3]}, set {done % 3 + 1}" if done < 9 else "Finish workout"
        wait_for(f"set {done} is logged", lowest(upcoming))
        if done == 4:
            picture("workout")
    print(f"OK: nine sets took {time.time() - started:.0f} seconds to log")
    tap(scroll_down_to("the workout can be finished", lowest("Finish workout")))
    ScreenReader.never_still = False
    tap(wait_for("the finish page opens", lowest("Finish")))
    picture("workout-finish")
    wait_for("the workout is finished", has("done today: 9 sets"))

    back_up()

    # Midnight passes with the app open on the food log. Friday must start empty.
    open_tab("Food", has("520"))
    set_clock(THURSDAY, "23:59:40")
    friday = THURSDAY + datetime.timedelta(days=1)
    wait_for("Thursday is still shown", has("520"))
    wait_for("Friday starts with nothing eaten", has("Copy everything from yesterday"), seconds=90)
    picture("after-midnight")
    print("OK: a page left open overnight moves on to the new day")

    # Friday: breakfast comes up in a notification, and one tap logs it. The rest of the day needs an empty log, so it's undone.
    adb("shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    set_clock(friday, "08:45")
    adb("shell", "cmd", "statusbar", "expand-notifications")
    wait_for("the usual breakfast comes up", lowest("Your usual breakfast"))
    picture("usual-meal-notification")
    tap_in_notification("it can be logged", "Your usual breakfast", "Log it")
    wait_for("breakfast is logged from the notification", has("Logged Overnight oats"))
    picture("usual-meal-logged")
    adb("shell", "cmd", "statusbar", "collapse")
    scroll_down_to("the timeline has it", lambda found: has("Overnight oats")(found) and lowest("8:45")(found))
    picture("timeline")
    scroll_to("top")
    adb("shell", "cmd", "statusbar", "expand-notifications")
    tap_in_notification("it can be undone", "Logged Overnight oats", "Undo")
    wait_for("the notification leaves", lambda found: not has("Logged Overnight oats")(found))
    adb("shell", "cmd", "statusbar", "collapse")
    wait_for("Friday is empty again", has("Copy everything from yesterday"))
    print("OK: a usual meal can be logged and undone from its notification")

    # Training and rest days get their own targets, typed by hand.
    set_clock(friday, "09:00")
    tap(scroll_down_to("the targets card is visible", has("Bulk")))
    wait_for("the targets open", highest_is("Targets"))
    tap(scroll_down_to("separate days are offered", lowest("Set training and rest days")))
    wait_for("the page for both kinds of day opens", highest_is("Training and rest days"))
    type_keys("3000")
    tap(scroll_down_to("the rest day's calories are visible", lambda found: lowest("Rest day")(found) and lowest("Calories")(found)))
    type_keys("2600")
    picture("training-and-rest-days")
    # Four training days and three rest days: the history has a workout every other day.
    scroll_down_to("the average day is worked out", has("2,829 kcal"))
    picture("training-and-rest-days-average")
    type_keys(["Save"])
    wait_for("the targets are saved", highest_is("Targets"))
    # The food log is still scrolled down to its targets card, which hides its title and the kind of day.
    tap(lowest("Food")(screen()))
    wait_for("the food log is back", lowest("Add food"))
    scroll_to("top")
    wait_for("the food log says it is a rest day", has("Rest day targets"))
    open_tab("Food", has("2,600"))
    tap(lowest("Today")(screen()))
    wait_for("Friday starts as a rest day", has("2,600 kcal left"))
    picture("rest-day")
    set_clock(friday, "17:00")
    open_tab("Workouts", lowest("Start Full body"))
    tap(wait_for("the workout can be started", lowest("Start Full body")))
    ScreenReader.never_still = True
    tap(wait_for("the first set can be logged", starts("Log ")))
    wait_for("the first set is logged", lowest("1 of 9 sets done"))
    ScreenReader.never_still = False
    tap(lowest("Today")(screen()))
    wait_for("the first set makes it a training day", has("3,000 kcal left"))
    picture("training-day")
    print("OK: rest and training days show their own targets")

    # Closed the hardest way, right after the number shows up in the log.
    open_tab("Food", has("Training day targets"))
    quick_add("640")
    type_keys(["Log"])
    wait_for("the food is logged", lowest("Done"))
    stop_dead()
    open_app()
    open_tab("Food", has("640"))
    print("OK: food stays logged when the app is stopped right after")
    # Over a year of meals to choose from, and nothing may be saved by looking.
    tap(wait_for("the day can be finished", lowest("Finish my day")))
    wait_for("a dinner is suggested", has("kcal left after this"))
    picture("finish-my-day")
    tap(wait_for("the back button is visible", described("Back")))
    wait_for("the Food tab is back", has("640"))
    print("OK: a dinner that fits what's left is suggested")
    # And closed with a number half typed. Nothing may be logged.
    quick_add("99")
    stop_dead()
    open_app()
    open_tab("Food", has("640"))
    if has("739")(screen()) or has("99 kcal")(screen()):
        raise SystemExit("FAILED: a number that was never logged was saved")
    open_tab("Workouts", lowest("1 of 9 sets done"))
    print("OK: a workout stays open when the app is stopped")
    back_up()

    # The Monday after: the open workout is from another day, a new week starts, and last week can be looked back on.
    monday = THURSDAY + datetime.timedelta(days=4)
    set_clock(monday, "07:30")
    adb("shell", "am", "force-stop", PACKAGE)
    open_app()
    wait_for("Today opens", highest_is("Today"))
    # Thursday and Friday have little food, so the first update after the phase started asks about that first. It asks on the
    # Targets page too, not only in the weekly review: opening that would keep its notification away.
    tap(scroll_down_to("the update has a question", has("A question about last week")))
    wait_for("it asks about Friday", lambda found: has("Did you log everything?")(found) and has("640 kcal")(found))
    picture("low-days-question")
    while lowest("That was all")(screen()):
        tap(lowest("That was all")(screen()))
        time.sleep(2)
    wait_for("the answers are in", has("It counts as a full day."))
    picture("low-days-answered")
    print("OK: the app asked about days that looked low")
    tap(wait_for("the page can be left", described("Back")))
    time.sleep(2)
    scroll_to("top")
    wait_for("Today opens again", highest_is("Today"))
    # With the answers in, the update goes ahead. Nobody taps anything for it.
    scroll_down_to("the weekly update was applied by itself", has("Daily calories from 2,829 kcal to"))
    picture("monday-today")
    scroll_to("top")
    open_tab("Workouts", has("Full body"))
    picture("monday-workouts")

    # At nine the app says that the week is ready, even while it is closed. Its button goes straight to the request to Claude.
    adb("shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(2)
    adb("shell", "am", "kill", PACKAGE)
    # Half an hour later than that, it's too late to bring up the usual breakfast, so only a habit's reminder is beside the news.
    set_clock(monday, "09:30")
    adb("shell", "cmd", "statusbar", "expand-notifications")
    wait_for("the week is ready", lowest("Your week is ready"))
    picture("week-ready")
    tap_in_notification("Claude can review it", "Your week is ready", "Review with Claude")
    wait_for("the request shows before anything is shared", has("like a coach"))
    picture("review-with-claude")
    tap(wait_for("it can be left", lowest("Cancel")))
    # By its number, WEEK_READY_ID: Android's own group around several notifications can carry the same channel.
    left = [line.strip() for line in adb("shell", "dumpsys", "notification", "--noredact").splitlines() if "NotificationRecord(" in line and PACKAGE in line]
    if any(" id=30 " in line for line in left):
        raise SystemExit("FAILED: the news stays after the review was opened:\n" + "\n".join(left))
    print("OK: with the app closed, the news that the week is ready came and led to the review")
    wait_for("it shows last week", has("Last week"))
    picture("review")
    # What to change for the week ahead comes first.
    scroll_down_to("it has last week's numbers", has("Calories"))
    scroll_to("bottom")
    picture("review-bottom")
    tap(wait_for("the Today tab is visible", lowest("Today")))
    wait_for("Today opens", highest_is("Today"))
    tap(scroll_down_to("the patterns card is visible", lowest("What works for me")))
    wait_for("the patterns of a long history are worked out", has("Better workouts"))
    picture("patterns")
    tap(scroll_down_to("the way to the experiments is visible", lowest("Be more sure")))
    wait_for("the experiments open", highest_is("Experiments"))
    tap(scroll_down_to("the old experiment is listed", lowest("Caffeine before lifting")))
    wait_for("its answer is worked out", lowest("Every workout"))
    picture("experiment")
    tap(wait_for("the Today tab is visible", lowest("Today")))
    # It comes back where it was scrolled to: at the patterns card, with the month's card above it.
    wait_for("Today opens", has("March in The Lab"))
    scroll_to("top")
    # April 7 is the last day on which Today offers the month before.
    tap(scroll_down_to("the month that just ended is offered", lowest("March in The Lab")))
    wait_for("March opens as cards", has("workouts done"))
    picture("recap-month")
    tap(wait_for("there are other years and months", described("Other years and months")))
    tap(wait_for("last year can be looked back on", lowest("Look back on 2030")))
    # The history starts in February of that year.
    wait_for("the year opens, and says that it isn't all there", lambda found: highest_is("2030")(found) and has("Only the start")(found))
    tap(wait_for("the next card is there", lowest("Next card")))
    wait_for("a tap goes on to it", has("workouts done"))
    picture("recap-year")
    print("OK: a month and a year of the long history can be looked back on")
    tap(wait_for("the Today tab is visible", lowest("Today")))
    # Left at that card, Today would open there again later, too far down to see what's left to eat.
    wait_for("Today is back at the month's card", has("March in The Lab"))
    scroll_to("top")
    open_tab("Weight", has("Estimated from your weigh-ins"))
    picture("monday-weight")
    open_tab("Food", described("Day before"))
    tap(scroll_down_to("the targets card is visible", has("Bulk")))
    wait_for("the targets open", highest_is("Targets"))
    scroll_down_to("the update can be undone", lowest("Undo"))
    picture("monday-targets")
    tap(lowest("Undo")(screen()))
    wait_for("the targets are back", has("Your targets were set this week."))
    scroll_to("top")
    print("OK: the targets update themselves once a week, and that can be undone")
    # A dinner out on Saturday, which the five days before it save for.
    tap(scroll_down_to("a big day can be planned", lowest("Plan a big day")))
    wait_for("the page for a big day opens", highest_is("Save for a big day"))
    picture("big-day")
    scroll_down_to("the week keeps its total", has("No change"))
    picture("big-day-week")
    type_keys(["Save"])
    scroll_down_to("the big day is planned", lowest("Change it"))
    picture("big-day-planned")
    scroll_to("top")
    tap(wait_for("the back button is visible", described("Back")))
    wait_for("the Food tab is back", lowest("Add food"))
    # Back at its targets card. Left there, the tab would open without its title the next time.
    scroll_to("top")
    tap(lowest("Today")(screen()))
    wait_for("Today opens", has("kcal left"))
    scroll_to("top")
    scroll_down_to("Today saves for the big day", has("150 kcal less than usual"))
    scroll_down_to("Today has less to eat", has("2,450 kcal left"))
    picture("big-day-today")
    print("OK: a big day takes a little from the days before it")
    open_tab("Food", lowest("Add food"))
    quick_add("310")
    type_keys(["Log"])
    wait_for("the food is logged", lowest("Done"))
    back_up()

    check_copies(check_history(past))

    # Swamped from Monday, and back on Tuesday. Everything waits, and then goes on as it was.
    open_app()
    wait_for("Today opens", highest_is("Today"))
    tap(scroll_down_to("everything can be put on hold", lowest("Sick, traveling or swamped?")))
    wait_for("the page opens", highest_is("On hold"))
    picture("before-hold")
    tap(wait_for("a reason can be chosen", lowest("I'm swamped")))
    wait_for("everything is on hold", has("Since today"))
    set_clock(monday + datetime.timedelta(days=1), "07:30")
    adb("shell", "am", "force-stop", PACKAGE)
    open_app()
    wait_for("it is still on hold the next day", has("day 2"))
    picture("on-hold")
    open_tab("Habits", has("on hold until you're back"))
    picture("on-hold-habits")
    open_tab("Food", has("On hold"))
    picture("on-hold-food")
    open_tab("Today", lowest("I'm back"))
    tap(lowest("I'm back")(screen()))
    # A rest day, with a little less for the big day on Saturday.
    scroll_down_to("Tuesday has its own targets again", has("2,450 kcal left"))
    picture("back")
    open_tab("Habits", has("strength"))
    if has("on hold")(screen()):
        raise SystemExit("FAILED: the habits are still on hold")
    pauses = [fields["json"] for (kind, _), fields in check_history(past).items() if kind == "life_pause"]
    if [(pause["day"], pause["last_day"]) for pause in pauses] != [(str(monday), str(monday))]:
        raise SystemExit(f"FAILED: Monday should be the one day on hold, not {pauses}")
    print("OK: a day on hold passes, and everything goes on as it was")

    # Over two weeks later: Friday's workout is still open, and the next one can start lighter.
    set_clock(monday + datetime.timedelta(days=17), "17:00")
    adb("shell", "am", "force-stop", PACKAGE)
    open_app()
    open_tab("Workouts", lowest("Continue workout"))
    tap(wait_for("the old workout can be opened", lowest("Continue workout")))
    tap(scroll_down_to("it can be finished", lowest("Finish workout")))
    tap(wait_for("the finish page opens", lowest("Finish")))
    scroll_down_to("the break was noticed", lowest("Welcome back"))
    picture("welcome-back")
    tap(scroll_down_to("lighter weights are offered", lowest("Ease back in")))
    wait_for("the way back has started", lowest("Easing back in"))
    scroll_to("top")
    tap(wait_for("the workout can be started", starts("Start ")))
    wait_for("the first weight is lighter", has("Easing back in after 2 weeks off"))
    picture("easing-back-in")
    print("OK: after time off, a workout starts lighter")

    if adb("logcat", "-d", "-b", "crash").replace("--------- beginning of crash", "").strip():
        raise SystemExit("FAILED: the app crashed.\n" + adb("logcat", "-d", "-b", "crash"))


if __name__ == "__main__":
    try:
        main(*sys.argv[1:])
    except BaseException:
        save_picture(pathlib.Path(sys.argv[2]) / "days-failed.png")
        raise
