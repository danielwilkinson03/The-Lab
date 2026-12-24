#!/usr/bin/env python3
"""Installs an app file on a running simulated phone, taps through it like a person, and saves pictures.

Usage: phone_check.py <app.apk> <folder for pictures>
Needs `adb` and one running simulated phone. This erases The Lab from that phone first, so it refuses real ones.
"""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.thelab.app"
TABS = ["Food", "Workouts", "Habits", "Today"]


def adb(*args, check=True, text=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=text, timeout=120).stdout


def screen(attribute="text"):
    """Every piece of text on screen, as (text, center x, center y). Picture buttons have a "content-desc" instead."""
    adb("shell", "uiautomator", "dump", "/sdcard/screen.xml", check=False)
    try:
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/screen.xml"))
    except (ET.ParseError, subprocess.CalledProcessError):
        return []
    found = []
    for node in root.iter("node"):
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
        time.sleep(1)
    raise SystemExit(f"FAILED: {description}. On screen: {[text for text, _, _ in found]}")


def lowest(label):
    """The tab bar is at the bottom, so the lowest match is the tab."""
    return lambda found: max((item for item in found if item[0] == label), key=lambda item: item[2], default=None)


def highest_is(title):
    return lambda found: bool(found) and min(found, key=lambda item: item[2])[0] == title


def tap(item):
    adb("shell", "input", "tap", str(item[1]), str(item[2]))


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
        tap(wait_for(f"the {tab} tab is visible", lowest(tab)))
        wait_for(f"the {tab} tab opens", highest_is(tab))
        save_picture(pictures / f"phone-{tab.lower()}.png")
        print(f"OK: {tab} opens")

    def food_steps():
        """Finds a food in the database that comes with the app, logs it, then logs one with only numbers."""
        def showing(words):
            return lambda found: next((item for item in found if words in item[0]), None)

        def button_named(description):
            return lambda _: next((item for item in screen("content-desc") if item[0] == description), None)

        def type_and_log(number):
            for key in [*number, "Log"]:
                tap(wait_for(f"the {key} key is visible", button_named(key)))

        tap(wait_for("the Food tab is visible", lowest("Food")))
        tap(wait_for("food can be added", lowest("Add food")))
        tap(wait_for("quick add is offered", lowest("Quick add")))
        type_and_log("540")
        wait_for("quick add goes back", lowest("Done"))
        print("OK: numbers can be logged")

        tap(wait_for("the search box is visible", showing("Food, brand or barcode number")))
        adb("shell", "input", "text", "chicken%sbreast")
        started = time.time()
        food = wait_for("the food is found", showing("Chicken breast, skinless, roasted"))
        print(f"OK: the first food search finished within {time.time() - started:.0f} seconds, unpacking included")
        save_picture(pictures / "phone-food-search.png")
        tap(food)
        wait_for("its amount page opens", highest_is("How much?"))
        save_picture(pictures / "phone-food-amount.png")
        type_and_log("2")
        tap(wait_for("the food is logged", lowest("Done")))
        wait_for("the log shows both", lambda found: showing("540 kcal")(found) and showing("Chicken breast")(found))
        save_picture(pictures / "phone-food-logged.png")
        print("OK: a food can be searched for and logged")

    def backup_steps():
        """Saves a backup and brings it back, through Android's own file screens."""
        def button(label):
            return lambda found: next((item for item in found if item[0].lower() == label.lower()), None)

        def containing(words):
            return lambda found: next((item for item in found if words in item[0]), None)

        tap(wait_for("the backup button is visible", button("Save a backup")))
        tap(wait_for("Android asks where to save", button("Save")))
        wait_for("the backup is saved", button("Backup saved and checked."))
        save_picture(pictures / "phone-backup.png")
        tap(wait_for("the restore button is visible", button("Restore a backup")))
        tap(wait_for("the backup file is listed", containing("the-lab-backup-")))
        tap(wait_for("the app asks before restoring", button("Restore")))
        wait_for("the restore finishes", containing("nothing to restore"))
        print("OK: a backup can be saved and restored")

    def habits_count():
        return sum(text == "Habits" for text, _, _ in screen())

    food_steps()
    tap(wait_for("the Today tab is visible", lowest("Today")))
    tap(wait_for("the settings button is visible", lambda _: lowest("Settings")(screen("content-desc"))))
    wait_for("Settings opens", highest_is("Settings"))
    backup_steps()
    # The switch is the highest "Habits" on screen; the tab is below it.
    tap(wait_for("the Habits switch is visible", lambda found: next((i for i in found if i[0] == "Habits"), None)))
    wait_for("hiding Habits removes its tab", lambda _: habits_count() == 1)
    save_picture(pictures / "phone-settings.png")
    print("OK: Habits can be hidden")

    if not process or adb("shell", "pidof", PACKAGE, check=False).strip() != process:
        raise SystemExit("FAILED: the app crashed or restarted.\n" + adb("logcat", "-d", "-b", "crash"))
    print("OK: no crashes")

    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("the app reopens on Today", highest_is("Today"))
    if habits_count():
        raise SystemExit("FAILED: Habits came back after restarting the app")
    print("OK: Habits stays hidden after a restart")


if __name__ == "__main__":
    main(*sys.argv[1:])
