#!/usr/bin/env python3
"""Installs an app file on a running simulated phone, taps through it like a person, and saves pictures.

Usage: phone_check.py <app.apk> <folder for pictures>
Needs `adb` and one running simulated phone. This erases The Lab from that phone first, so it refuses real ones.
"""
import json
import os
import pathlib
import re
import select
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.thelab.app"
TABS = ["Food", "Weight", "Workouts", "Habits", "Today"]


def adb(*args, check=True, text=True):
    if "screencap" not in args:
        ScreenReader.may_have_changed = True
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=text, timeout=120).stdout


def become_root():
    """The connection can drop at the very moment this asks, so it asks again."""
    for attempt in range(15):
        try:
            adb("root")
            break
        except subprocess.CalledProcessError as error:
            if attempt == 14:
                raise
            print(f"Asking again to be the phone's administrator: {error.stderr.strip()}", flush=True)
            time.sleep(2)
    adb("wait-for-device")


class ScreenReader:
    """Keeps phone/ScreenReader.java running on the phone. Starting Android's own reader for every look takes seconds."""
    running = None
    may_have_changed = True
    # Set while a countdown is on screen, which would otherwise never look finished.
    never_still = False

    @classmethod
    def start(cls):
        sdk = pathlib.Path(os.environ["ANDROID_HOME"])
        newest = lambda folder: max((sdk / folder).iterdir(), key=lambda path: [int(n) for n in re.findall(r"\d+", path.name)])
        with tempfile.TemporaryDirectory() as built:
            platform = newest("platforms") / "android.jar"
            source = pathlib.Path(__file__).with_name("phone") / "ScreenReader.java"
            subprocess.run(["javac", "--release", "17", "-cp", platform, "-d", built, source], check=True)
            subprocess.run([newest("build-tools") / "d8", "--min-api", "34", "--output", f"{built}/reader.jar", f"{built}/ScreenReader.class"], check=True)
            adb("push", f"{built}/reader.jar", "/data/local/tmp/reader.jar")
        command = "CLASSPATH=/system/framework/uiautomator.jar:/data/local/tmp/reader.jar exec app_process /system/bin ScreenReader"
        cls.running = subprocess.Popen(["adb", "shell", "-T", command], stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0)

    @classmethod
    def read(cls):
        if not cls.running:
            cls.start()
        cls.running.stdin.write(b"M" if cls.never_still else b"T" if cls.may_have_changed else b"R")
        cls.may_have_changed = False
        if not select.select([cls.running.stdout], [], [], 60)[0]:
            raise SystemExit("FAILED: the phone's screen can't be read")
        header = cls.running.stdout.readline()
        if not header:
            raise SystemExit("FAILED: the screen reader stopped")
        length, xml = int(header), b""
        while len(xml) < length:
            part = cls.running.stdout.read(length - len(xml))
            if not part:
                raise SystemExit("FAILED: the screen reader stopped")
            xml += part
        return xml


def nodes():
    """Everything on screen, or nothing while the screen is busy."""
    try:
        return list(ET.fromstring(ScreenReader.read()).iter("node"))
    except ET.ParseError:
        return []


def screen(attribute="text"):
    """Every piece of text on screen, as (text, center x, center y). Picture buttons have a "content-desc" instead."""
    found = []
    for node in nodes():
        if node.get(attribute):
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            found.append((node.get(attribute), (left + right) // 2, (top + bottom) // 2))
    return found


def wait_for(description, condition, seconds=60):
    deadline = time.time() + seconds
    while time.time() < deadline:
        found = screen()
        result = condition(found)
        if result:
            return result
        time.sleep(0.2)
    now = adb("shell", "date", "'+%F %T'", check=False).strip()
    raise SystemExit(f"FAILED: {description}. The phone's time: {now}. On screen: {[text for text, _, _ in found]}")


def lowest(label):
    return lambda found: max((item for item in found if item[0] == label), key=lambda item: item[2], default=None)


def highest(label):
    return lambda found: min((item for item in found if item[0] == label), key=lambda item: item[2], default=None)


def below_search_box(name):
    """The box says [name] too, sometimes with a capital from the keyboard. Once both do, the lower one is the result."""
    return lambda found: lowest(name)(found) if sum(text.lower() == name.lower() for text, _, _ in found) == 2 else None


def highest_is(title):
    return lambda found: bool(found) and min(found, key=lambda item: item[2])[0] == title


def tap(item):
    adb("shell", "input", "tap", str(item[1]), str(item[2]))


def described(label):
    """Finds a button that is only a picture, by what it says to a screen reader."""
    return lambda _: lowest(label)(screen("content-desc"))


def open_menu():
    tap(wait_for("the menu button is visible", described("Menu")))
    wait_for("the menu opens", described("Close menu"))


def tap_tab(name):
    """Opens the menu and goes to one of its tabs. They are along the left edge, so the match furthest left is the tab."""
    open_menu()
    tap(wait_for(f"the {name} tab is visible", lambda found: min((item for item in found if item[0] == name), key=lambda item: item[1], default=None)))
    wait_for("the menu closes", lambda _: not described("Close menu")(None))


def tap_until_gone(description, button):
    """For Android's questions. A tap while one is still sliding in does nothing, so this taps until it is gone."""
    def is_gone(found):
        item = button(found)
        if item:
            tap(item)
            time.sleep(1)
        return bool(found) and not item

    wait_for(description, is_gone)


def pick_file(name, result):
    """Taps a file until [result] is on screen. Android's list can still be settling at first, and then it ignores a tap."""
    def is_picked(found):
        if result(found):
            return True
        listed = next((item for item in found if name in item[0]), None)
        if listed:
            tap(listed)
            time.sleep(3)
        return False

    wait_for(f"{name} is picked", is_picked)


def pick(label):
    """Taps a chip until it is picked. A tap while its page is still sliding in does nothing."""
    def is_picked(found):
        chips = [node for node in nodes() if "true" in (node.get("checked"), node.get("selected"))]
        if any(part.get("text") == label for chip in chips for part in chip.iter("node")):
            return True
        chip = highest(label)(found)
        if chip:
            tap(chip)
            time.sleep(1)
        return False

    wait_for(f"{label} is picked", is_picked)


def tap_box(item):
    """Taps a text box and waits until it takes typing. Letters sent earlier than that get lost."""
    tap(item)

    def is_ready(_):
        return any(node.get("focused") == "true" and node.get("class") == "android.widget.EditText" for node in nodes())

    wait_for(f"the box {item[0]} takes typing", is_ready)
    time.sleep(1)


def scroll_to(end):
    """Goes to the "top" or "bottom" of a page, however long it gets as features are added."""
    start, stop = ("700", "2100") if end == "top" else ("2100", "700")
    before = None
    for _ in range(10):
        for _ in range(4):
            adb("shell", "input", "swipe", "500", start, "500", stop, "300")
        time.sleep(1)
        now = screen()
        # Swiping changes nothing once the end is reached.
        if now and now == before:
            return
        before = now
    raise SystemExit(f"FAILED: the {end} of the page is reached. On screen: {[text for text, _, _ in before]}")


def scroll_down_to(description, condition):
    """Scrolls down in small steps until [condition] finds something, and returns it. Goes on until the page ends."""
    before, unmoved = None, 0
    for _ in range(40):
        now = screen()
        found = condition(now)
        if found:
            return found
        # Three times, because a single swipe can get lost.
        unmoved = unmoved + 1 if now and now == before else 0
        if unmoved == 3:
            break
        before = now
        adb("shell", "input", "swipe", "500", "1300", "500", "600", "300")
        time.sleep(1)
    return wait_for(description, condition, seconds=20)


def hide_keyboard():
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)


def save_picture(path):
    time.sleep(1)
    path.write_bytes(adb("exec-out", "screencap", "-p", text=False))


def main(apk, folder):
    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise SystemExit("This is not a simulated phone. Stopping before anything is erased.")
    pictures = pathlib.Path(folder)
    pictures.mkdir(parents=True, exist_ok=True)
    adb("uninstall", PACKAGE, check=False)
    adb("install", apk)
    adb("logcat", "-c")
    print(adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity"))
    wait_for("the app opens on Today", lowest("Today"))
    process = adb("shell", "pidof", PACKAGE).strip()

    for tab in TABS:
        tap_tab(tab)
        wait_for(f"the {tab} tab opens", highest_is(tab))
        save_picture(pictures / f"phone-{tab.lower()}.png")
        print(f"OK: {tab} opens")

    def claude_steps():
        """Tries to connect to an address that can't exist, which uses the phone's real key storage and network code."""
        tap(scroll_down_to("the Claude connection card is visible", has("Let Claude read your numbers")))
        wait_for("the Claude connection opens", highest("What Claude can read"))
        save_picture(pictures / "phone-claude-connection.png")
        tap_box(wait_for("the Address box is visible", highest("Address")))
        # Enter goes to the next box, and from the last one it connects, like the keyboard's own button.
        for text in ["relay.invalid", "made-up-setup-code"]:
            adb("shell", "input", "text", text)
            adb("shell", "input", "keyevent", "KEYCODE_ENTER")
        wait_for("the app says it can't be reached", lambda found: any("couldn't be reached" in text for text, _, _ in found))
        save_picture(pictures / "phone-claude-unreachable.png")
        scroll_to("top")
        tap(wait_for("the back button is visible", lambda _: lowest("Back")(screen("content-desc"))))
        wait_for("Settings opens again", has("Let Claude read your numbers"))
        print("OK: the Claude connection explains an address that can't be reached")

    def has(words):
        return lambda found: next((item for item in found if words in item[0]), None)

    def log_weight():
        """Types a made-up weight on the real number pad, and looks for it on the Today screen."""
        tap(scroll_down_to("the Today card asks for a weight", has("Tap to log it")))
        wait_for("the number pad opens", has("You can change this later"))
        for key in ["1", "8", "0", "Decimal point", "5", "Save"]:
            tap(wait_for(f"the {key} key is visible", lambda _: lowest(key)(screen("content-desc"))))
        scroll_down_to("Today shows the weight", has("Weighed in at 180.5"))
        tap_tab("Weight")
        wait_for("the trend shows", has("Estimated from your weigh-ins"))
        save_picture(pictures / "phone-weight-logged.png")
        tap_tab("Today")
        wait_for("Today opens again", has("Weighed in at 180.5"))
        scroll_to("top")
        wait_for("Today is at its top", highest_is("Today"))
        print("OK: a weight can be logged")

    log_weight()

    def food_steps():
        """Finds a food in the database that comes with the app, logs it, then logs one with only numbers."""
        def button_named(description):
            return lambda _: next((item for item in screen("content-desc") if item[0] == description), None)

        def type_and_log(number, action="Log"):
            for key in [*number, action]:
                tap(wait_for(f"the {key} key is visible", button_named(key)))

        tap_tab("Food")
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("quick add is offered", lowest("Quick add")))
        type_and_log("540")
        wait_for("quick add goes back", lowest("Done"))
        print("OK: numbers can be logged")

        tap_box(wait_for("the search box is visible", has("Food, brand or barcode number")))
        adb("shell", "input", "text", "chicken%sbreast")
        started = time.time()
        food = wait_for("the food is found", has("Chicken breast, skinless, roasted"))
        print(f"OK: the first food search finished within {time.time() - started:.0f} seconds, unpacking included")
        save_picture(pictures / "phone-food-search.png")
        tap(food)
        wait_for("its amount page opens", highest_is("How much?"))
        save_picture(pictures / "phone-food-amount.png")
        type_and_log("2")
        tap(wait_for("the food is logged", lowest("Done")))
        wait_for("the log is back", has("Timeline"))
        # Both are at the same hour of the timeline, below the empty hours before it.
        scroll_down_to("the log shows both", lambda found: has("540 kcal")(found) and has("Chicken breast")(found))
        save_picture(pictures / "phone-food-logged.png")
        scroll_to("top")
        eaten = wait_for("the day's total is at the top", has(" kcal"))[0]
        print("OK: a food can be searched for and logged")

        tap(wait_for("the next day can be opened", button_named("Day after")))
        wait_for("tomorrow is empty", has("Nothing planned yet"))
        tap(wait_for("food can be planned", lowest("Plan food")))
        tap(wait_for("quick add is offered for the plan", lowest("Quick add")))
        type_and_log("321", "Plan")
        tap(wait_for("planning goes back", lowest("Done")))
        wait_for("the plan shows it", lambda found: has(", planned")(found) and has("321 kcal")(found))
        save_picture(pictures / "phone-food-planned.png")
        tap(wait_for("today can be opened again", button_named("Day before")))
        wait_for("today's log is unchanged", lambda found: lowest("Today")(found) and has(" kcal")(found) and has(" kcal")(found)[0] == eaten)
        print("OK: food can be planned for tomorrow without counting as eaten")

        tap(wait_for("Claude can be asked", button_named("Ask Claude")))
        wait_for("the text to share shows first", has("This is everything that gets shared"))
        save_picture(pictures / "phone-ask-claude.png")
        tap(wait_for("the text can be shared", lowest("Share")))
        # Android's own share sheet, which belongs to another app than The Lab.
        wait_for("Android asks which app", lambda found: found and not has("everything that gets shared")(found) and has("From The Lab")(found))
        save_picture(pictures / "phone-ask-claude-share.png")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        wait_for("the Food tab is back", highest_is("Food"))
        print("OK: the numbers on a page can be shared")

    def exercise_steps():
        """Finds an exercise in the list that comes with the app, adds a note to it and changes it."""
        tap_tab("Workouts")
        tap(wait_for("the exercises card is visible", highest("Exercises")))
        tap_box(wait_for("the exercise search box is visible", has("Exercise, muscle or equipment")))
        adb("shell", "input", "text", "rdl")
        tap(wait_for("the exercise is found", highest("Romanian deadlift")))
        wait_for("its demo is drawn", lambda found: has("Swipe sideways to turn it")(found) and not has("One moment")(found))
        if has("can't show the demo")(screen()):
            raise SystemExit("FAILED: the demo can't be drawn")
        time.sleep(2)
        save_picture(pictures / "phone-exercise.png")
        time.sleep(1)
        save_picture(pictures / "phone-exercise-moved.png")
        adb("shell", "input", "swipe", "300", "900", "800", "900", "300")
        tap(wait_for("a mistake can be picked", lowest("Back rounds")))
        time.sleep(3)
        save_picture(pictures / "phone-exercise-mistake.png")
        tap(wait_for("the demo can go back", lowest("The right way")))
        print("OK: an exercise can be found, and its demo plays")

        tap_box(scroll_down_to("the note can be typed", has("Such as: seat on 4")))
        adb("shell", "input", "text", "Testnote")
        wait_for("the note is typed", lowest("Testnote"))
        hide_keyboard()
        tap(wait_for("the note can be saved", lowest("Save note")))
        # The button goes away once the note is saved.
        wait_for("the note is saved", lambda found: has("Testnote")(found) and not has("Save note")(found))
        tap(scroll_down_to("the rule for the next weight can be changed", lowest("Change the rule or your max")))
        tap(wait_for("a rule can be picked", lowest("Weight each time")))
        wait_for("the rule is picked", has("add weight as soon as"))
        save_picture(pictures / "phone-next-weight.png")
        tap(wait_for("the back button is visible", described("Back")))
        scroll_down_to("the rule is saved", has("the least reps"))
        print("OK: an exercise can have its own rule for the next weight")

        tap(scroll_down_to("a goal can be set", lowest("Set a goal")))
        wait_for("the goal form opens", highest_is("Strength goal"))
        for key in ["3", "1", "5", "Save"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        scroll_down_to("the goal is saved", has("Goal: 315 "))
        save_picture(pictures / "phone-strength-goal.png")
        print("OK: an exercise can have a strength goal")

        tap(scroll_down_to("the exercise can be changed", lowest("Change this exercise")))
        wait_for("the form opens", highest_is("Change exercise"))
        pick("Kettlebell")
        tap(wait_for("the change can be saved", lowest("Save")))
        wait_for("its page opens again", lambda found: not has("Change exercise")(found))
        scroll_to("top")
        scroll_down_to("its page shows the change", has("Kettlebell · "))
        save_picture(pictures / "phone-exercise-changed.png")
        print("OK: an exercise can have a note and be changed")

    def gym_steps():
        """Adds a gym with the usual equipment but no bands, gives a machine a weight, and works out plates."""
        tap_tab("Workouts")
        # The first tap goes to the tab, which may still show another of its pages. The second goes to its first page.
        if not highest_is("Workouts")(screen()):
            tap_tab("Workouts")
        wait_for("the Workouts tab opens", highest_is("Workouts"))
        tap(wait_for("the plates card is visible", highest("Plates and gyms")))
        tap(wait_for("a gym can be added", lowest("Add your gym")))
        tap_box(wait_for("the gym's name can be typed", lowest("Name")))
        adb("shell", "input", "text", "Testgym")
        wait_for("the name is typed", lowest("Testgym"))
        hide_keyboard()
        tap(wait_for("the plates can be in pounds", lowest("lb")))
        tap(wait_for("the gym can be saved", lowest("Save")))
        wait_for("the gym's page opens", highest_is("Testgym"))
        save_picture(pictures / "phone-gym.png")

        scroll_to("bottom")
        # Nothing in these steps needs a band, so no workout changes. The update check relies on it being saved.
        tap(wait_for("what the gym doesn't have can be taken off", lowest("Bands")))
        tap(wait_for("a machine can be added", lowest("Add a machine")))
        tap_box(wait_for("the exercise search box is visible", has("Exercise, muscle or equipment")))
        adb("shell", "input", "text", "leg%spress")
        tap(wait_for("the machine is found", below_search_box("Leg press")))
        wait_for("its page opens", has("Weight without plates"))
        for key in ["7", "5", "Save"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        wait_for("the machine is saved", has("Saved: takes plates, 75 lb empty"))

        for title in ["Which exercise?", "Testgym", "Plates and gyms"]:
            tap(wait_for("the back button is visible", described("Back")))
            wait_for(f"{title} opens again", highest_is(title))
        tap(wait_for("plates can be worked out", lowest("Work out plates")))
        for key in "185":
            tap(wait_for(f"the {key} key is visible", described(key)))
        wait_for("the plates are right", has("45 + 25 per side"))
        save_picture(pictures / "phone-plates.png")
        tap_tab("Workouts")
        wait_for("tapping the tab again goes back to Workouts", highest_is("Workouts"))
        print("OK: a gym can be added, and plates are worked out for it")

    def habit_steps():
        """Makes a habit, ticks it off, and looks for the tick on the Today screen. Makes another with a reminder, and one with an amount.
        The update check relies on all of it being saved."""
        tap_tab("Habits")
        tap(wait_for("a habit can be added", lowest("Add a habit")))
        tap_box(wait_for("the habit's name can be typed", lowest("Name")))
        adb("shell", "input", "text", "Stretch")
        wait_for("the habit's name is typed", lowest("Stretch"))
        hide_keyboard()
        tap(wait_for("the habit can be saved", lowest("Save")))
        wait_for("the habit is in the list", has("strength 0%"))
        tap(wait_for("the habit's tick is visible", described("Stretch")))
        wait_for("the tick raises the strength", has("strength 5%"))
        save_picture(pictures / "phone-habit-ticked.png")
        tap(wait_for("another habit can be added", described("New habit")))
        tap_box(wait_for("the second habit's name can be typed", lowest("Name")))
        adb("shell", "input", "text", "Read")
        wait_for("the second habit's name is typed", lowest("Read"))
        hide_keyboard()
        tap(scroll_down_to("a reminder can be added", lowest("Remind me")))
        tap(wait_for("a time can be picked", lowest("OK")))
        # A no must not stop the habit from being saved. habit_outside_steps says yes later.
        no_button = lambda found: next((i for i in found if i[0].startswith("Don") and "allow" in i[0]), None)
        wait_for("Android asks about notifications", no_button)
        tap_until_gone("Android takes the no", no_button)
        scroll_down_to("the form says that notifications are off", lowest("Allow notifications"))
        save_picture(pictures / "phone-habit-reminder.png")
        tap(wait_for("the second habit can be saved", lowest("Save")))
        wait_for("the Habits page says that reminders can't show", has("Your reminders can't show"))
        tap(wait_for("a third habit can be added", described("New habit")))
        tap_box(wait_for("the third habit's name can be typed", lowest("Name")))
        adb("shell", "input", "text", "Water")
        wait_for("the third habit's name is typed", lowest("Water"))
        hide_keyboard()
        tap(scroll_down_to("it can have an amount", lowest("An amount")))
        tap_box(scroll_down_to("the amount can be typed", lowest("Amount a day")))
        adb("shell", "input", "text", "8")
        hide_keyboard()
        save_picture(pictures / "phone-habit-amount.png")
        tap(wait_for("the third habit can be saved", lowest("Save")))
        wait_for("nothing is counted yet", has("0 of 8"))
        for amount in (1, 2):
            tap(wait_for("the habit can be added to", described("Add 1 to Water")))
            wait_for(f"a tap makes it {amount}", has(f"{amount} of 8"))
        save_picture(pictures / "phone-habit-counted.png")
        print("OK: a habit can count toward an amount")
        tap_tab("Today")
        scroll_to("bottom")
        wait_for("Today shows the tick", has("1 of 3 done"))
        save_picture(pictures / "phone-today-habits.png")
        print("OK: a habit can be made, ticked and given a reminder")

        tap(wait_for("the weekly review card is visible", lowest("Weekly review")))
        wait_for("the review shows this week", lambda found: highest_is("Weekly review")(found) and has("This week so far")(found))
        save_picture(pictures / "phone-weekly-review.png")
        scroll_down_to("the review has the habit", has("1 of 1 day"))
        save_picture(pictures / "phone-weekly-review-habits.png")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        wait_for("Today shows the tick again", has("1 of 3 done"))
        scroll_to("top")
        wait_for("the workout that is going on is what's next", lowest("Continue workout"))
        save_picture(pictures / "phone-today-next.png")
        print("OK: the weekly review shows what was logged, and Today says what's next")

    def program_steps():
        """Writes a small program and follows it."""
        tap_tab("Workouts")
        wait_for("the program card has loaded", has("Write it the way you train"))
        tap(wait_for("a program can be written", highest("Your program")))
        wait_for("the program form opens", highest_is("New program"))
        tap(wait_for("a workout can be added", lowest("Add a workout")))
        wait_for("the workout opens", highest_is("Workout A"))
        tap(wait_for("exercises can be added", lowest("Add exercises")))
        tap_box(wait_for("the exercise search box is visible", has("Exercise, muscle or equipment")))
        adb("shell", "input", "text", "leg%spress")
        tap(wait_for("the exercise is found", below_search_box("Leg press")))
        wait_for("the exercise is added", has("Added: Leg press"))
        hide_keyboard()
        tap(wait_for("the list can be closed", lowest("Done")))
        wait_for("it has sets", has("3 × 8–12"))
        save_picture(pictures / "phone-program-workout.png")
        tap(wait_for("the back button is visible", described("Back")))
        wait_for("the program shows again", highest_is("New program"))
        tap(wait_for("the program can be saved", lowest("Save")))
        wait_for("the program is followed", has("Next: Workout A"))
        save_picture(pictures / "phone-program.png")
        print("OK: a program can be written and followed")

    def set_goal_steps():
        """Sets a goal for a muscle's weekly sets. The update check relies on it being saved."""
        tap(scroll_down_to("the history card is visible", lowest("History and records")))
        tap(wait_for("the weekly sets can be opened", lowest("Weekly sets")))
        tap(wait_for("goals can be set", lowest("Set weekly goals")))
        wait_for("the form opens", highest_is("Weekly set goals"))
        tap(wait_for("the chest can have a goal", lowest("Chest")))
        for key in "12":
            tap(wait_for(f"the {key} key is visible", described(key)))
        save_picture(pictures / "phone-set-goals.png")
        tap(wait_for("the goal can be saved", lowest("Save")))
        wait_for("the weekly page compares with the goal", has("0 of 12 sets"))
        save_picture(pictures / "phone-weekly-sets.png")
        for page in ["History", "Workouts"]:
            tap(wait_for("the back button is visible", described("Back")))
            wait_for(f"{page} opens again", highest_is(page))
        tap(scroll_down_to("the body map card is visible", lowest("Body map")))
        wait_for("the body map shows the goal", has("0 of 12 sets"))
        tap(wait_for("recovery can be shown", lowest("Recovery")))
        wait_for("every muscle is fresh", has("Fresh"))
        save_picture(pictures / "phone-body-map.png")
        tap(wait_for("the back button is visible", described("Back")))
        wait_for("Workouts opens again", highest_is("Workouts"))
        scroll_to("top")
        print("OK: a muscle can have a goal for its weekly sets")

    def workout_steps():
        """Says how the owner feels, starts the program's workout and logs a set. It stays open, to be found after a restart."""
        for answer in ["Sleep 4 of 5", "Muscles 3 of 5", "Energy 3 of 5"]:
            tap(wait_for(f"{answer} can be chosen", described(answer)))
        wait_for("the three answers give a suggestion", lowest("Train as planned"))
        save_picture(pictures / "phone-feeling.png")
        tap(wait_for("the program's workout can be started", lowest("Start Workout A")))
        # The program says how many reps, and the weight is still to be typed.
        tap(wait_for("the set asks for its weight", lowest("Type the numbers")))
        for key in ["5", "0", "Log"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        ScreenReader.never_still = True
        # The count of sets is at the top, which may have scrolled away to show the next set.
        wait_for("the set is logged", has(", set 2"))
        save_picture(pictures / "phone-workout.png")
        ScreenReader.never_still = False
        print("OK: a set can be logged in a workout")

    def what_if_steps():
        """Tries more calories from the Targets page and uses them, which changes the bulk's pace."""
        tap(scroll_down_to("other calories can be tried", lowest("What if I ate more?")))
        wait_for("the page opens on the calories now", has("These are your calories now."))
        tap(wait_for("one step more can be tried", described("50 kcal more")))
        found = wait_for("the calories tried can be used", lambda found: next((item for item in found if re.fullmatch(r"Use [\d,]+ kcal from today", item[0])), None))
        save_picture(pictures / "phone-what-if.png")
        tap(found)
        # It opens where it was, so its title may be out of sight.
        wait_for("the Targets page opens again", lambda now: now and not has("from today")(now) and has("What if I ate more?")(now))
        scroll_to("top")
        amount = re.search(r"[\d,]+ kcal", found[0])[0]
        scroll_down_to("the new calories are in use", lowest(amount))
        print(f"OK: other calories can be tried and used ({amount})")

    def season_steps():
        """Starts a bulk, and plans a cut after it that switches to the program written before."""
        tap_tab("Food")
        # The first tap goes to the tab, which may still show another of its pages. The second goes to its first page.
        if not highest_is("Food")(screen()):
            tap_tab("Food")
        wait_for("the Food tab opens", highest_is("Food"))
        tap(scroll_down_to("the targets card is visible", lowest("Targets")))
        tap(wait_for("a phase can be chosen", lowest("Choose a phase")))
        wait_for("the calories burned are asked for", has("Calories you burn a day"))
        for key in [*"2800", "Next", "Next", "Next"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        wait_for("the targets are worked out", highest_is("Daily targets"))
        tap(wait_for("the bulk can be started", described("Start")))
        wait_for("the bulk has started", has("Since today"))
        what_if_steps()
        # Its card is above the one that was tapped last.
        scroll_to("top")
        tap(scroll_down_to("the planner is visible", lowest("Bulk and cut plan")))
        tap(scroll_down_to("the next block can be planned", lowest("Plan next block")))
        wait_for("the form opens on a later day", has("You'd weigh about"))
        tap(scroll_down_to("a program can be picked", highest("My program")))
        for key in ["Next", "Next", "Next"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        wait_for("the cut's targets are worked out", highest_is("Daily targets"))
        tap(wait_for("the cut can be planned", described("Plan")))
        scroll_down_to("the cut is planned", has("Cut from"))
        save_picture(pictures / "phone-bulk-and-cut-plan.png")
        # The bulk above it names the same program, so this looks below the cut's own title.
        scroll_down_to("the cut has its program", lambda found: has("Cut from")(found) and any(
            text == "Lifting program: My program" and y > has("Cut from")(found)[2] for text, _, y in found))
        print("OK: a bulk can be started, and a cut planned with its own program")

    def workout_after_restart_steps():
        """The app was closed in the middle of the workout. Everything must still be there, and it can be finished."""
        wait_for("Today suggests to go on with the workout", lowest("Continue workout"))
        tap_tab("Workouts")
        # Today says the same about the workout, so this must not look before the tab has changed.
        wait_for("the Workouts tab opens", highest_is("Workouts"))
        wait_for("the logged set is still there", lowest("1 of 3 sets done"))
        tap(wait_for("the workout can go on", lowest("Continue workout")))
        ScreenReader.never_still = True  # It shows how long ago the last set was.
        tap(scroll_down_to("the workout can be finished", lowest("Finish workout")))
        ScreenReader.never_still = False
        tap(wait_for("the finish page opens", lowest("Finish")))
        wait_for("the workout is finished", has("done today: 1 set"))
        save_picture(pictures / "phone-workout-finished.png")
        tap(scroll_down_to("the history card is visible", lowest("History and records")))
        tap(wait_for("the finished workout is in the history", lowest("Workout A")))
        wait_for("the finished workout shows its set", lowest("Set 1"))
        save_picture(pictures / "phone-past-workout.png")
        tap(wait_for("it can be sent to friends", described("Send to friends")))
        wait_for("the picture shows first", has("Nothing leaves the phone"))
        save_picture(pictures / "phone-send-to-friends.png")
        tap(wait_for("the picture can be sent", lowest("Send")))
        # Android's own share sheet, which belongs to another app than The Lab.
        wait_for("Android asks who gets the picture", lambda found: found and not has("Nothing leaves the phone")(found))
        save_picture(pictures / "phone-send-to-friends-share.png")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        wait_for("the page is back", has("Nothing leaves the phone"))
        tap(wait_for("the back button is visible", described("Back")))
        wait_for("the finished workout is back", lowest("Set 1"))
        # Back to the tab's first page, where the next steps start.
        for page in ["History", "Workouts"]:
            tap(wait_for("the back button is visible", described("Back")))
            wait_for(f"{page} opens again", highest_is(page))
        tap_tab("Today")
        wait_for("Today opens again", highest_is("Today"))
        print("OK: a workout goes on after the app was closed, can be finished, and is in the history")

    def prop_up_steps():
        """Logs the second set of a workout from the rack, with taps in the middle of the screen."""
        # The page never keeps still while the rest counts down, so this can't wait for that.
        for _ in range(4):
            adb("shell", "input", "swipe", "500", "700", "500", "2100", "300")
        time.sleep(1)
        tap(wait_for("the phone can be propped up", lowest("Prop up the phone")))

        def rested(found):
            """Ends the rest, if it still goes on."""
            if has("Resting")(found):
                tap(("", 640, 1000))
                time.sleep(1)
            return has("Tap anywhere when it's done")(found)

        wait_for("the next set shows in huge type", rested)
        if described("Menu")(None):
            raise SystemExit("FAILED: the menu button is still there, where a tap for the set could hit it")
        if "KEEP_SCREEN_ON" not in adb("shell", "dumpsys", "window", "windows"):
            raise SystemExit("FAILED: the screen can go off while the phone is propped up")
        save_picture(pictures / "phone-propped-up.png")
        tap(("", 640, 1000))
        # "Set 2 of 3" was there before the tap, so this looks for the count at the top.
        wait_for("a tap in the middle logs the set", lambda found: any(text.startswith("2 of ") for text, _, _ in found))
        save_picture(pictures / "phone-propped-up-logged.png")
        tap(wait_for("the back button is visible", lambda _: lowest("Back")(screen("content-desc"))))
        print("OK: a tap anywhere logs a set while the phone is propped up")

    def rest_steps():
        """Rests between sets with the app closed and the phone in its deepest sleep, then logs a set on the lock screen."""
        def notifications():
            """The app's own part of Android's list of notifications."""
            records = re.split(r"(?=NotificationRecord\()", adb("shell", "dumpsys", "notification", "--noredact"))
            return [record for record in records if record.startswith("NotificationRecord(") and f"pkg={PACKAGE}" in record[:200]]

        def starts(words):
            return lambda found: next((item for item in found if item[0].startswith(words)), None)

        def phone_time():
            return float(adb("shell", "date", "+%s.%N"))

        # A simulated phone has no lock screen until it gets a PIN. It should lock at once, and show what the timer says.
        pin = "1234"
        print(adb("shell", "locksettings", "set-pin", pin).strip())
        for setting, value in (("lock_screen_lock_after_timeout", "0"), ("lock_screen_show_notifications", "1"),
                               ("lock_screen_allow_private_notifications", "1")):
            adb("shell", "settings", "put", "secure", setting, value)
        tap_tab("Workouts")
        tap(wait_for("the program's workout can be started", lowest("Start Workout A")))
        ScreenReader.never_still = True
        # Last time was 50 lb, but this gym's machine now weighs 75 lb empty.
        wait_for("the suggested weight has a reason", starts("You did 1 of 3 sets last time."))
        tap(wait_for("only a weight the gym has is suggested", starts("Log 75 ")))
        wait_for("the rest counts down", starts("Rest 1:"))
        tap(wait_for("the lock screen is offered", lowest("Show the timer on the lock screen")))
        wait_for("Android asks about notifications", lowest("Allow"))

        def allow(found):
            """A tap while the question is still sliding in does nothing, so this taps until it is gone."""
            button = lowest("Allow")(found)
            if button:
                tap(button)
            return not button and lowest("Tap to change")(found)

        tap(wait_for("the length can be changed", allow))
        tap(wait_for("half a minute can be picked", lowest("0:30")))
        tap(wait_for("the next set can be logged", starts("Log 75 ")))
        wait_for("the shorter rest counts down", starts("Rest 0:"))
        save_picture(pictures / "phone-rest.png")

        countdown, = notifications()
        ends = int(re.search(r"\bwhen=(\d{12,})", countdown).group(1)) / 1000
        # Android shows Live Updates from version 36.1 on. RestTimerTest checks that this one meets all its rules.
        version = adb("shell", "getprop", "ro.build.version.sdk_full").strip() or "36.0"
        if tuple(map(int, version.split("."))) >= (36, 1) and "PROMOTED_ONGOING" not in countdown:
            raise SystemExit("FAILED: the countdown isn't a Live Update.\n" + countdown)
        # From here on nothing of the app runs: only Android's own countdown and alarm are left.
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        while adb("shell", "pidof", PACKAGE, check=False).strip():
            if phone_time() > ends - 10:
                raise SystemExit("FAILED: Android didn't close the app in the background")
            adb("shell", "am", "kill", PACKAGE)  # Does nothing while Android still counts the app as in use.
            time.sleep(0.5)
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        wait_for("the countdown is on the lock screen", starts("Next: "), seconds=15)
        policy = adb("shell", "dumpsys", "window", "policy")
        if "showing=true" not in policy:
            raise SystemExit("FAILED: the phone isn't locked.\n" + policy)
        save_picture(pictures / "phone-rest-lock-screen.png")
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        adb("shell", "dumpsys", "battery", "unplug")
        print(adb("shell", "dumpsys", "deviceidle", "force-idle").strip())
        if phone_time() > ends - 2:
            raise SystemExit("FAILED: this check took too long to see the rest end with the screen off")
        time.sleep(max(0, ends + 5 - phone_time()))
        logged = adb("logcat", "-d", "-b", "events", "-v", "epoch", "-s", "notification_alert")
        alerts = [line for line in logged.splitlines()
                  if PACKAGE in line and re.search(r",(1,\d|\d,1),\d", line)]  # Buzzed or beeped. Quiet ones are listed too.
        adb("shell", "dumpsys", "deviceidle", "unforce")
        adb("shell", "dumpsys", "battery", "reset")
        print("\n".join(alerts))
        if len(alerts) != 1:
            raise SystemExit(f"FAILED: the end of the rest must sound or buzz exactly once. Android logged: {logged!r}. Notifications: {notifications()}")
        late = float(alerts[0].split()[0]) - ends
        if not -0.1 <= late <= 2:
            raise SystemExit(f"FAILED: the rest ended {late:.1f} seconds late")
        print(f"OK: with the phone asleep and the app closed, the rest ended {late:.1f} seconds late")

        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        wait_for("the lock screen says the rest is over", starts("Rest over"))
        save_picture(pictures / "phone-rest-over-lock-screen.png")

        def unfolded(found):
            """Android before 36.1 folds notifications on the lock screen, which hides their buttons."""
            button = lowest("Log set")(found)
            arrow = None if button else lowest("Expand")(screen("content-desc"))
            if arrow:
                tap(arrow)
                time.sleep(2)
            return button

        tap(wait_for("the set can be logged on the lock screen", unfolded))
        deadline = time.time() + 20
        while notifications():
            if time.time() > deadline:
                raise SystemExit(f"FAILED: the timer stays after the last set. Notifications: {notifications()}")
            time.sleep(1)
        adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")

        def unlocked(found):
            """Types the PIN, again if the first time came too early, until the app shows."""
            menu = described("Menu")(found)
            if not menu:
                if lowest("0")(found):
                    adb("shell", "input", "text", pin)
                    adb("shell", "input", "keyevent", "KEYCODE_ENTER")
                else:
                    adb("shell", "wm", "dismiss-keyguard")
                time.sleep(2)
            return menu

        wait_for("the app shows once the phone is unlocked", unlocked)
        tap_tab("Workouts")
        print(adb("shell", "locksettings", "clear", "--old", pin).strip())
        ScreenReader.never_still = False
        wait_for("the Workouts tab opens", highest_is("Workouts"))
        wait_for("the set from the lock screen is logged", lowest("3 of 3 sets done"))
        print("OK: a set can be logged on the lock screen")
        tap(wait_for("the workout can go on", lowest("Continue workout")))
        tap(scroll_down_to("the workout can be finished", lowest("Finish workout")))
        tap(wait_for("the finish page opens", lowest("Finish")))
        wait_for("the workout is finished", has("done today"))
        # One more, made easier for the day. The next version must still know that it was.
        tap(wait_for("a workout can be made easier", lowest("Not feeling it")))
        ScreenReader.never_still = True
        wait_for("the workout is an easier one", has("Easier today"))
        save_picture(pictures / "phone-easier-workout.png")
        # Heavier than ever before, so it is a record.
        tap(wait_for("the weight can be changed", lambda _: starts("Weight of set 1")(screen("content-desc"))))
        for key in ["9", "9", "Log"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        wait_for("the set is logged", has(", set 2"))
        wait_for("the record gets its stamp", has("New record"))
        save_picture(pictures / "phone-record.png")
        prop_up_steps()
        tap(scroll_down_to("the easier workout can be finished", lowest("Finish workout")))
        ScreenReader.never_still = False
        tap(wait_for("the finish page opens", lowest("Finish")))
        wait_for("the easier workout is finished", has("done today: 2 sets"))
        print("OK: a workout can be made easier for a day")
        tap_tab("Today")
        wait_for("Today opens again", highest_is("Today"))

    def cardio_steps():
        """Logs a run on a treadmill without a program. The update check relies on its incline being saved."""
        tap_tab("Workouts")
        wait_for("the Workouts tab opens", highest_is("Workouts"))
        tap(scroll_down_to("the cardio card is visible", lowest("Cardio")))
        wait_for("the cardio page opens", highest_is("Cardio"))
        save_picture(pictures / "phone-cardio.png")
        tap(wait_for("the run can be picked", lowest("Treadmill run")))
        ScreenReader.never_still = True
        tap(wait_for("the run asks for its numbers", lowest("Type the numbers")))
        for key in "20":
            tap(wait_for(f"the {key} key is visible", described(key)))
        tap(wait_for("the incline can be typed", lowest("Incline")))
        for key in ["3", "Log"]:
            tap(wait_for(f"the {key} key is visible", described(key)))
        wait_for("the run is logged", has("Logged 20:00 · 3% incline"))
        save_picture(pictures / "phone-cardio-logged.png")
        tap(wait_for("the run can be finished", lowest("Finish workout")))
        ScreenReader.never_still = False
        tap(wait_for("the finish page opens", lowest("Finish")))
        wait_for("the Workouts tab opens again", highest_is("Workouts"))
        scroll_down_to("the cardio card counts it", has("This week: once, 20 min"))
        save_picture(pictures / "phone-cardio-done.png")
        scroll_to("top")
        tap_tab("Today")
        wait_for("Today opens again", highest_is("Today"))
        print("OK: cardio can be logged without a program")

    def lighter_week_steps():
        """Plans a lighter week from the program's page. It starts next week, so the workouts above keep all their sets."""
        tap_tab("Workouts")
        wait_for("the Workouts tab opens", highest_is("Workouts"))
        tap(scroll_down_to("the program is visible", has("Next: Workout A")))
        tap(scroll_down_to("a lighter week can be taken", lowest("Take a lighter week")))
        wait_for("its page opens", highest_is("Lighter week"))
        save_picture(pictures / "phone-lighter-week.png")
        tap(wait_for("it can start next week", lowest("Use it next week")))
        wait_for("it is planned", lowest("Call it off"))
        tap_tab("Today")
        wait_for("Today opens again", highest_is("Today"))
        print("OK: a lighter week can be planned")

    def backup_steps():
        """Lets Android run the automatic backup, then saves one to a file and brings it back, through Android's own file screens."""
        def button(label):
            return lambda found: next((item for item in found if item[0].lower() == label.lower()), None)

        adb("shell", "cmd", "jobscheduler", "run", "-f", PACKAGE, "4201")
        scroll_down_to("the automatic backup was saved", has("Last backup: Today"))
        scroll_down_to("it is one copy", has("Copies kept: 1"))
        save_picture(pictures / "phone-backup-automatic.png")
        print("OK: the app saves a backup by itself")
        tap(scroll_down_to("the backup button is visible", button("Save to a file")))
        wait_for("Android asks where to save", button("Save"))
        tap_until_gone("Android saves the file", button("Save"))
        scroll_down_to("the backup is saved", button("Backup saved and checked."))
        save_picture(pictures / "phone-backup.png")
        tap(scroll_down_to("the restore button is visible", button("Restore a backup")))
        tap(wait_for("the app asks which backup", button("Choose a file")))
        pick_file("the-lab-backup-", button("Restore"))
        tap(wait_for("the app asks before restoring", button("Restore")))
        scroll_down_to("the restore finishes", has("nothing to restore"))
        print("OK: a backup can be saved and restored")

    def import_steps():
        """Brings over a made-up weigh-in from a file, through Android's own file screen."""
        with tempfile.TemporaryDirectory() as made_up:
            export = pathlib.Path(made_up) / "made-up-export.csv"
            export.write_text("Date,Weight (kg)\n2025-01-15,80.5\n")
            adb("push", str(export), "/sdcard/Download/made-up-export.csv")
        tap(scroll_down_to("the import is in Settings", lowest("MacroFactor history")))
        tap(wait_for("files can be chosen", lowest("Choose export files")))
        pick_file("made-up-export", lowest("Import 1 record"))
        tap(wait_for("the import shows what it found", lowest("Import 1 record")))
        wait_for("the import is saved", has("Imported 1 record."))
        save_picture(pictures / "phone-import.png")
        tap(wait_for("the back button is visible", described("Back")))
        wait_for("Settings opens again", has("MacroFactor history"))
        print("OK: history can be brought over from a file")

    def big_day_steps():
        """Saves calories for a big day, so that the next version is tested with that. The bulk was started before."""
        tap_tab("Food")
        # The first tap goes to the tab, which may still show another of its pages. The second goes to its first page,
        # which can still be scrolled down.
        tap_tab("Food")
        wait_for("the Food tab opens", lowest("Add food"))
        scroll_to("top")
        tap(scroll_down_to("the targets card is visible", lowest("Bulk")))
        wait_for("the targets open", highest_is("Targets"))
        tap(scroll_down_to("a big day can be planned", lowest("Plan a big day")))
        wait_for("the page for a big day opens", highest_is("Save for a big day"))
        tap(wait_for("the big day can be saved", described("Save")))
        scroll_down_to("the big day is planned", lowest("Change it"))
        save_picture(pictures / "phone-big-day.png")
        print("OK: calories can be saved for a big day")

    def automatic_steps():
        """Makes a choice on the page for everything automatic."""
        scroll_to("top")
        tap(scroll_down_to("the page for automatic changes can be opened", lowest("Automatic changes")))
        wait_for("the page opens", has("Weekly calorie update"))
        tap(wait_for("the weekly update, the first on the page, can be turned off", highest("Off")))
        save_picture(pictures / "phone-automatic.png")
        tap(wait_for("the back button is visible", described("Back")))
        # Still scrolled down to where the page was opened, so the title of Settings is out of sight.
        wait_for("Settings is underneath", lambda found: lowest("Automatic changes")(found) and not has("Weekly calorie update")(found))
        print("OK: an automatic change can be turned off")

    def voice_steps():
        """Tries another voice, and goes back to the plain one that the other checks look for."""
        scroll_to("top")
        scroll_down_to("the example of the voice is visible", has("That's your heaviest yet."))
        tap(wait_for("another voice can be picked", lowest("Drill sergeant")))
        wait_for("the example changes along", has("Chicken exists."))
        save_picture(pictures / "phone-voice.png")
        tap(wait_for("the plain voice can be picked", lowest("Plain")))
        wait_for("the example is plain again", has("That's your heaviest yet."))
        print("OK: the app can talk in another voice")

    def widget_steps():
        """Puts the widget on the real Home Screen, compares its number with the food log, and uses its button."""
        tap(scroll_down_to("the widget can be added", lowest("Add the food widget")))
        tap(wait_for("Android asks before adding it", lambda found: next((i for i in found if i[0].lower() in ("add to home screen", "add automatically")), None)))
        time.sleep(2)
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        meaning = wait_for("the widget shows on the Home Screen", has("kcal eaten"))
        number = next(text for text, _, y in reversed(screen()) if y < meaning[2] and re.fullmatch(r"[\d,]+", text))
        save_picture(pictures / "phone-widget.png")
        tap(wait_for("the widget has a button", described("Add food")))
        wait_for("the widget's button opens Add food", lowest("Quick add"))
        tap(wait_for("the back button is visible", described("Back")))

        def underneath(found):
            """A tap while the page is still opening does nothing, so this taps Back until Add food is gone."""
            button = described("Back")(None) if lowest("Find a food")(found) else None
            if button:
                tap(button)
                time.sleep(1)
            return highest_is("Food")(found)

        wait_for("the food log is underneath", underneath)
        wait_for(f"the food log also says {number}", has(f"{number} kcal"))
        print("OK: the widget matches the food log, and its button opens Add food")
        tap_tab("Today")
        # Every tab keeps the page that was open on it.
        wait_for("Settings is still open", highest_is("Settings"))
        tap(wait_for("the back button is visible", described("Back")))
        wait_for("Today opens again", highest_is("Today"))

    def shortcut_steps():
        """Holds the app's icon like a person, uses what it offers, and taps the Scan button in Quick Settings."""
        def hold_icon():
            adb("shell", "input", "keyevent", "KEYCODE_HOME")

            def swipe_up_to_icon(found):
                """A slow phone can still be on its way to the Home Screen and miss a swipe, so this swipes until it works."""
                icon = highest("The Lab")(found)
                if not icon:
                    adb("shell", "input", "swipe", "640", "2300", "640", "600", "250")
                    time.sleep(2)
                return icon

            time.sleep(1)
            icon = wait_for("the app's icon is in the list of apps", swipe_up_to_icon)
            adb("shell", "input", "swipe", *[str(icon[1]), str(icon[2] - 60)] * 2, "1200")
            wait_for("holding the icon offers all three", lambda found: all(lowest(label)(found) for label in ("Scan food", "Weigh in", "Start workout")))

        def scanner_opened(found):
            """The simulated camera still shows the made-up barcode, which can be read before this gets to look."""
            return highest_is("Scan barcode")(found) or has("9521234543213")(found)

        hold_icon()
        save_picture(pictures / "phone-shortcuts.png")
        # Today already has a weight and a finished workout, so these pages correct the one and offer a choice for the other.
        for label, opened in [("Weigh in", highest_is("Change weight")), ("Scan food", scanner_opened), ("Start workout", highest_is("Start a workout"))]:
            hold_icon()
            tap(wait_for(f"{label} is offered", lowest(label)))
            wait_for(f"{label} opens the right page", opened)
            print(f"OK: holding the icon and tapping {label} works")

        tile = f"{PACKAGE}/com.thelab.food.ScanTile"
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        adb("shell", "cmd", "statusbar", "add-tile", tile)
        adb("shell", "cmd", "statusbar", "expand-settings")
        time.sleep(2)
        save_picture(pictures / "phone-scan-button.png")
        tap(wait_for("the Scan button is in Quick Settings", lambda found: lowest("Scan food")(found) or described("Scan food")(found)))
        wait_for("the Scan button opens the scanner", scanner_opened)
        adb("shell", "cmd", "statusbar", "remove-tile", tile)
        print("OK: the Scan button in Quick Settings opens the scanner")

    def close_in_background():
        """Ends the app the way Android does when it needs room. Its alarms, widgets and notifications stay."""
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        deadline = time.time() + 60
        while adb("shell", "pidof", PACKAGE, check=False).strip():
            if time.time() > deadline:
                raise SystemExit("FAILED: Android didn't close the app in the background")
            adb("shell", "am", "kill", PACKAGE)  # Does nothing while Android still counts the app as in use.
            time.sleep(0.5)

    def habit_outside_steps():
        """Ticks a habit on the Home Screen and another from its reminder, each time with the app closed.
        Keep this near the end: it changes the phone's clock."""
        def on_home_screen(words):
            """The launcher puts a new widget on the next page when the first is full."""
            def look(_):
                found = described(words)(None)
                if not found:
                    adb("shell", "input", "swipe", "1100", "900", "200", "900", "200")
                    time.sleep(1)
                return found
            return look

        def reminders():
            records = re.split(r"(?=NotificationRecord\()", adb("shell", "dumpsys", "notification", "--noredact"))
            return [record for record in records if record.startswith("NotificationRecord(") and "channel=habit_reminders" in record]

        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        tap(wait_for("the settings button is visible", described("Settings")))
        wait_for("Settings opens", highest_is("Settings"))
        # Plays it once. The steps after this need the app to still be there.
        tap(scroll_down_to("the sound for a record can be turned on", lowest("Sound for a record")))
        tap(scroll_down_to("the Habits switch is visible", highest("Habits")))
        tap(scroll_down_to("the habits widget can be added", lowest("Add the habits widget")))
        tap(wait_for("Android asks before adding it", lambda found: next((i for i in found if i[0].lower() in ("add to home screen", "add automatically")), None)))
        time.sleep(2)
        tap_tab("Habits")
        wait_for("the Habits tab opens", highest_is("Habits"))
        wait_for("the habits are listed", lowest("Stretch"))
        if lowest("Allow notifications")(screen()):
            tap(lowest("Allow notifications")(screen()))
            wait_for("Android asks about notifications", lowest("Allow"))
            tap_until_gone("Android takes the yes", lowest("Allow"))
            wait_for("reminders can show now", lambda found: lowest("Stretch")(found) and not has("Your reminders can't show")(found))

        close_in_background()
        wait_for("the widget shows today's ticks", on_home_screen("Stretch, done"))
        for before, after in [("not done yet", "done"), ("done", "not done yet")]:
            started = time.time()
            tap(wait_for(f"the widget shows Read as {before}", described(f"Read, {before}")))
            wait_for(f"a tap makes it {after}", described(f"Read, {after}"))
            print(f"OK: with the app closed, a tap on the widget made a habit \"{after}\" within {time.time() - started:.0f} seconds")
        save_picture(pictures / "phone-habits-widget.png")

        # The reminder is at 8 PM, so it is made almost 8 PM. The app gets the news, is closed again, and the phone falls asleep.
        ScreenReader.running = None  # Becoming the phone's administrator ends it.
        become_root()
        # Now the picture that was sent to friends can be read, and saved to look at.
        cards = f"/data/data/{PACKAGE}/cache/share-cards"
        sent = adb("shell", "ls", cards).split()
        if len(sent) != 1:
            raise SystemExit(f"Expected one picture to send, but found {sent}")
        adb("pull", f"{cards}/{sent[0]}", str(pictures / "phone-sent-card.png"))
        adb("shell", "settings", "put", "global", "auto_time", "0")
        day = adb("shell", "date", "+%m%d").strip()
        year = adb("shell", "date", "+%Y").strip()
        adb("shell", "date", f"{day}1959{year}.15")
        time.sleep(5)
        close_in_background()
        if reminders():
            raise SystemExit("FAILED: the reminder came too early")
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        adb("shell", "dumpsys", "battery", "unplug")
        print(adb("shell", "dumpsys", "deviceidle", "force-idle").strip())
        if adb("shell", "date", "+%H%M").strip() != "1959":
            raise SystemExit("FAILED: this check took too long to see the reminder come with the screen off")
        while adb("shell", "date", "+%H%M%S").strip() < "200005":
            time.sleep(1)
        shown = reminders()
        adb("shell", "dumpsys", "deviceidle", "unforce")
        adb("shell", "dumpsys", "battery", "reset")
        if len(shown) != 1:
            raise SystemExit(f"FAILED: expected one reminder at 8 PM, for the habit that isn't done: {shown}")
        print("OK: with the phone asleep and the app closed, the reminder came on time")
        close_in_background()
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        adb("shell", "cmd", "statusbar", "expand-notifications")
        wait_for("the reminder is in the list of notifications", lowest("Read"))
        save_picture(pictures / "phone-habit-notification.png")
        tap(wait_for("it has a button", lowest("Done")))
        deadline = time.time() + 20
        while reminders():
            if time.time() > deadline:
                raise SystemExit(f"FAILED: the reminder stays after the habit is done: {reminders()}")
            time.sleep(1)
        adb("shell", "cmd", "statusbar", "collapse")
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        wait_for("the widget shows the tick from the reminder", on_home_screen("Read, done"))
        print("OK: a habit can be ticked from its reminder without opening the app")

    def arrange_steps():
        """Puts a chart on Today, drags it to the top with a finger, and looks for it after a restart."""
        title = "Weight over time"
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        wait_for("Today opens", highest_is("Today"))
        tap(wait_for("Today can be customized", described("Customize Today")))
        wait_for("the page to customize Today opens", highest_is("Customize Today"))
        tap(scroll_down_to("the chart can be chosen", lowest(title)))
        scroll_to("top")
        save_picture(pictures / "phone-customize-today.png")
        tap(wait_for("the order can be changed", lowest("Order")))
        _, _, last = wait_for("the chart is last", lambda found: lowest(title)(found) if lowest("What's next")(found) else None)
        _, _, first = lowest("What's next")(screen())
        # The handles are at the right edge of the card. The page scrolls along when the last card is near its lower edge, so the
        # first place can end up higher. Going past it is fine: the card stays within the list.
        adb("shell", "input", "swipe", "1100", str(last), "1100", str(first - 330), "2500")
        wait_for("the chart was dragged to the top", lambda found: lowest(title)(found) and lowest("What's next")(found) and lowest(title)(found)[2] < lowest("What's next")(found)[2])
        save_picture(pictures / "phone-customize-today-order.png")
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        wait_for("the chart is first after a restart", lambda found: highest_is("Today")(found) and has("Dots are weigh-ins")(found))
        save_picture(pictures / "phone-today-customized.png")
        tap(wait_for("Today can be customized again", described("Customize Today")))
        tap(scroll_down_to("the usual page can come back", lowest("Back to the usual cards and order")))
        wait_for("that can be undone", has("Undo"))
        scroll_to("top")
        tap(wait_for("the back button is visible", described("Back")))
        wait_for("Today opens again", highest_is("Today"))
        print("OK: Today can be customized, and stays that way after a restart")

    def experiment_steps():
        """Starts an experiment, by way of the page with patterns, and finds it on Today after a restart."""
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        wait_for("Today opens", highest_is("Today"))
        tap(scroll_down_to("the patterns card is visible", lowest("What works for me")))
        wait_for("the patterns open", highest_is("What works for me"))
        tap(scroll_down_to("the way to the experiments is visible", lowest("Be more sure")))
        wait_for("the experiments open", highest_is("Experiments"))
        tap(wait_for("one can be started", lowest("New experiment")))
        wait_for("its page opens", highest_is("New experiment"))
        save_picture(pictures / "phone-new-experiment.png")
        tap(wait_for("it can start", lambda found: lowest("Start today")(found) or lowest("Start tomorrow")(found)))
        wait_for("it has started", lowest("So far"))
        save_picture(pictures / "phone-experiment.png")
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        wait_for("Today opens", highest_is("Today"))
        scroll_down_to("the experiment is on Today", has("caffeine before lifting"))
        print("OK: an experiment can be started")

    def life_pause_steps():
        """Puts everything on hold, from Today."""
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        wait_for("Today opens", highest_is("Today"))
        tap(scroll_down_to("everything can be put on hold", lowest("Sick, traveling or swamped?")))
        wait_for("its page opens", highest_is("On hold"))
        tap(wait_for("a reason can be chosen", lowest("I'm traveling")))
        wait_for("everything is on hold", has("Since today"))
        save_picture(pictures / "phone-on-hold.png")
        tap_tab("Habits")
        wait_for("the habits are on hold too", has("on hold until you're back"))
        print("OK: everything can be put on hold")

    def own_food_steps():
        """Adds a custom food, which also proves the shrunk release app can save and read its records."""
        tap_tab("Food")
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("My foods is offered", lowest("My foods")))
        tap(wait_for("New food is offered", lowest("New food")))
        tap_box(wait_for("the name can be typed", lowest("Name")))
        adb("shell", "input", "text", "Testbar")
        wait_for("the name is typed", lowest("Testbar"))
        hide_keyboard()
        tap(wait_for("the calories can be typed", lowest("Calories")))
        for key in "250":
            tap(wait_for(f"the {key} key is visible", described(key)))
        save_picture(pictures / "phone-new-food.png")
        tap(wait_for("the food can be saved", lowest("Save food")))
        wait_for("the list opens again", highest_is("My foods"))
        wait_for("the food is in the list", lowest("Testbar"))
        save_picture(pictures / "phone-my-foods.png")
        tap_tab("Food")
        wait_for("tapping the tab again goes back to Food", highest_is("Food"))
        print("OK: a custom food can be added")

    def scan_steps():
        """Points the simulated camera at a made-up barcode that no food has, and expects the page for adding it."""
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("the scan button is visible", lowest("Scan")))
        wait_for("Android asks to use the camera", has("While using the app"))
        tap_until_gone("the camera is allowed", has("While using the app"))
        # Without an answer from Open Food Facts, the app says so and offers the same page.
        wait_for("the barcode is read", has("9521234543213"))
        save_picture(pictures / "phone-scan.png")
        offered = lowest("Add it from the label")(screen())
        if offered:
            tap(offered)
        wait_for("an unknown barcode leads to adding the food", highest_is("New food"))
        # The same made-up package has a nutrition label. This runs the real reader in the shrunk release app.
        tap(wait_for("the label can be read", lowest("Read the label with the camera")))
        wait_for("the camera opens for the label", highest_is("Read the label"))
        time.sleep(1)
        save_picture(pictures / "phone-read-label.png")
        wait_for("the label is read and fills in the page", lambda found: has("Check every number")(found) and has("250")(found), 60)
        wait_for("the serving is read too", has("1 bar"))
        save_picture(pictures / "phone-label-filled-in.png")
        tap_tab("Food")
        tap(wait_for("the app asks before dropping what was read", lowest("Leave")))
        # Leaving a form goes back one page, to the scanner it was opened from.
        wait_for("leaving goes back to the scanner", highest_is("Scan barcode"))
        tap_tab("Food")
        wait_for("tapping the tab again goes back to Food", highest_is("Food"))
        print("OK: a barcode can be scanned, and an unknown one leads to adding the food from its label")

    def photo_steps():
        """Only opens the page. What the camera and Claude do is checked on the real phone."""
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("the photo button is visible", lowest("Photo")))
        wait_for("the photo page opens", highest_is("Log from a photo"))
        wait_for("a photo can be taken", lowest("Take a photo"))
        save_picture(pictures / "phone-photo.png")
        tap_tab("Food")
        wait_for("tapping the tab again goes back to Food", highest_is("Food"))
        print("OK: the page for logging from a photo opens")

    def type_steps():
        """Types a whole meal, up to the point where it would be shared."""
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("the button for typing a meal is visible", lowest("Type it")))
        wait_for("the page for typing a meal opens", highest_is("Just type it"))
        adb("shell", "input", "text", "2%seggs,%stoast%swith%sbutter")
        wait_for("the text for Claude is shown", has("What Claude gets"))
        save_picture(pictures / "phone-type-meal.png")
        hide_keyboard()
        tap_tab("Food")
        tap(wait_for("the app asks before dropping what was typed", lowest("Leave")))
        # Leaving a form goes back one page.
        wait_for("leaving goes back to adding food", highest_is("Find a food"))
        tap_tab("Food")
        wait_for("tapping the tab again goes back to Food", highest_is("Food"))
        print("OK: a whole meal can be typed for Claude")

    def restaurant_steps():
        """Adds a made-up menu through Android's own file screen and logs something from it."""
        numbers = {"energy_cal": 650000, "protein_mg": 45000, "carbs_mg": 62000, "fat_mg": 24000, "fiber_mg": None}
        item = {"id": "test-bowl", "section": "Bowls", "name": "Test bowl", "serving_name": "1 bowl", "serving_weight_mg": None, "nutrients": numbers}
        menu = {"name": "Testgrill", "source": "example.com", "checked_on": "2031-04-01", "items": [item]}
        name = "menus-made-up.json"
        with tempfile.TemporaryDirectory() as made:
            path = pathlib.Path(made) / name
            path.write_text(json.dumps({"format": "the-lab-menus-1", "menus": [{"id": "testgrill", "menu": menu}]}))
            adb("push", str(path), f"/sdcard/Download/{name}")
        adb("shell", "content", "call", "--uri", "content://media/", "--method", "scan_file", "--arg", f"/sdcard/Download/{name}")
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("restaurants are offered", lowest("Restaurants")))
        tap(wait_for("a menu can be added", lowest("Add menus from a file")))
        wait_for("Android's file screen opens", lowest("Recent files"))
        if not has(name)(screen()):
            tap(wait_for("its list of places can be opened", described("Show roots")))
            tap(wait_for("the downloads folder is listed", lowest("Downloads")))
        pick_file(name, has("Added Testgrill."))
        tap(wait_for("the restaurant is listed", lowest("Testgrill")))
        tap(wait_for("the bowl can be logged with one tap", described("Add Test bowl")))
        wait_for("the bowl is logged", described("Take back Test bowl"))
        save_picture(pictures / "phone-restaurant.png")
        tap(wait_for("the app can say what to order", lowest("What should I order?")))
        wait_for("the bowl is suggested", described("Leave out Test bowl"))
        save_picture(pictures / "phone-what-to-order.png")
        tap_tab("Food")
        wait_for("tapping the tab again goes back to Food", highest_is("Food"))
        wait_for("the log shows the bowl", has("Test bowl"))
        print("OK: a restaurant's menu can be added from a file and logged from")

    def water_steps():
        """Logs water from Today with one tap, sets a goal and adds a bottle. All three are kinds of records the next version has to keep."""
        tap_tab("Today")
        wait_for("Today opens", highest_is("Today"))
        tap(scroll_down_to("a glass can be logged with one tap", described("Add Glass, 8 oz")))
        wait_for("the glass is logged", lowest("8 oz"))
        save_picture(pictures / "phone-today-water.png")
        tap(wait_for("the water page can be opened", lowest("Water")))
        wait_for("the water page opens", highest_is("Water"))
        tap(scroll_down_to("a goal can be set", lowest("Set a daily goal")))
        wait_for("the goal page opens", highest_is("Water goal"))
        tap(wait_for("the goal can be saved", described("Save")))
        scroll_down_to("the goal is saved", lowest("Goal: 64 oz a day"))
        tap(scroll_down_to("the cups can be changed", lowest("Change your cups and bottles")))
        tap(wait_for("a bottle can be added", lowest("Add a cup or bottle")))
        tap_box(wait_for("its name can be typed", lowest("Name")))
        adb("shell", "input", "text", "Flask")
        wait_for("the name is typed", lowest("Flask"))
        tap_box(wait_for("its size can be typed", lowest("Size in oz")))
        adb("shell", "input", "text", "24.5")
        wait_for("the size is typed", lowest("24.5"))
        hide_keyboard()
        tap(wait_for("the bottle can be saved", lowest("Save")))
        wait_for("the bottle is in the list", lowest("24.5 oz"))
        save_picture(pictures / "phone-cups.png")
        tap(wait_for("the page can be left", described("Back")))
        wait_for("the water page is back", highest_is("Water"))
        scroll_to("top")
        wait_for("the page counts down to the goal", has("56 oz to go"))
        save_picture(pictures / "phone-water.png")
        tap(wait_for("the page can be left", described("Back")))
        # Today comes back where it was scrolled to.
        wait_for("Today is back", described("Add Glass, 8 oz"))
        scroll_to("top")
        tap_tab("Food")
        wait_for("the Food tab opens", highest_is("Food"))
        print("OK: water can be logged with one tap, with a goal and an own bottle")

    own_food_steps()
    water_steps()
    scan_steps()
    restaurant_steps()
    photo_steps()
    type_steps()

    def look_for_habits(picture=None):
        """Whether the menu has the Habits tab. Leaves the menu closed."""
        open_menu()
        # The tab at the top is always there, so once it shows, the others would too.
        wait_for("the tabs show", has("Today"))
        found = lowest("Habits")(screen())
        if picture:
            save_picture(pictures / picture)
        tap(described("Close menu")(None))
        wait_for("the menu closes", described("Menu"))
        return found

    food_steps()
    exercise_steps()
    gym_steps()
    program_steps()
    set_goal_steps()
    workout_steps()
    habit_steps()
    tap_tab("Today")
    tap(wait_for("the settings button is visible", lambda _: lowest("Settings")(screen("content-desc"))))
    wait_for("Settings opens", highest_is("Settings"))
    claude_steps()
    automatic_steps()
    voice_steps()
    backup_steps()
    import_steps()
    scroll_to("top")
    tap(scroll_down_to("the Habits switch is visible", highest("Habits")))
    save_picture(pictures / "phone-settings.png")
    if look_for_habits("phone-menu-without-habits.png"):
        raise SystemExit("FAILED: Habits is hidden, but its tab is still in the menu")
    print("OK: Habits can be hidden")

    if not process or adb("shell", "pidof", PACKAGE, check=False).strip() != process:
        raise SystemExit("FAILED: the app crashed or restarted.\n" + adb("logcat", "-d", "-b", "crash"))
    print("OK: no crashes")

    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("the app reopens on Today", highest_is("Today"))
    scroll_down_to("the weight is still there after a restart", has("Weighed in at 180.5"))
    scroll_to("top")
    if lowest("Habits")(screen()) or look_for_habits():
        raise SystemExit("FAILED: Habits came back after restarting the app")
    print("OK: Habits stays hidden after a restart")
    workout_after_restart_steps()
    rest_steps()
    cardio_steps()
    lighter_week_steps()

    tap(wait_for("the settings button is visible", described("Settings")))
    wait_for("Settings opens", highest_is("Settings"))
    widget_steps()
    # After the widget, which is checked without targets.
    season_steps()

    # Opened by a widget first, then by its icon: there must be one copy, still showing the same page.
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-a", "com.thelab.OPEN", "-d", "the-lab:food/add", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("the widget's link opens Add food", lowest("Quick add"))
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(1)
    adb("shell", "am", "start", "-W", "-f", "0x10200000", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("the app's icon goes back to the same page", lowest("Quick add"))
    print("OK: the widget and the icon open the same copy of the app")
    shortcut_steps()
    big_day_steps()
    habit_outside_steps()
    arrange_steps()
    experiment_steps()
    # Last, because it changes every tab. It stays on: ending it on its first day leaves nothing to compare.
    life_pause_steps()
    if adb("logcat", "-d", "-b", "crash").strip():
        raise SystemExit("FAILED: the app crashed.\n" + adb("logcat", "-d", "-b", "crash"))


if __name__ == "__main__":
    main(*sys.argv[1:])
