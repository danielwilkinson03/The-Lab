#!/usr/bin/env python3
"""Installs a new version over the last published one on a simulated phone, and checks that nothing logged was lost.

Usage: update_check.py <old.apk> <the old version's phone_check.py> <new.apk>
The old version's own check logs the made-up data, because it knows that version's screens. Every record is then
read straight from the phone's storage before and after the update. Both files must be signed with the same key.
"""
import json
import sqlite3
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

from phone_check import PACKAGE, adb, become_root, highest_is, lowest, scroll_down_to, tap_tab, wait_for

DATA = f"/data/data/{PACKAGE}"
# The app works these out again after every save, so a better sum may change them. The owner never logged them.
ESTIMATES = {"weight_trend_day", "expenditure_day"}
# What the old version's check always logs. Without these, "nothing was lost" would prove nothing.
MUST_BE_LOGGED = {"weigh_in", "food_entry"}
# Steps that a published version's own script can stumble on although its app is fine, and what they should have been.
# Only the copy made for this run is changed. Once a version with the right step is published, its line here can go.
REPAIRS = {
    # v0.1.379 looked for a row that is just out of sight when the page was opened from a little higher up.
    'wait_for("Settings is underneath", lowest("Weight unit"))': 'wait_for("Settings is underneath", lowest("Automatic changes"))',
    # v0.1.459 missed the scanner when it read the made-up barcode before the script had looked for its title.
    'wait_for("the Scan button opens the scanner", highest_is("Scan barcode"))':
        'wait_for("the Scan button opens the scanner", lambda found: highest_is("Scan barcode")(found) or has("9521234543213")(found))',
    'wait_for(f"{label} opens the right page", highest_is(title))':
        'wait_for(f"{label} opens the right page", lambda found: highest_is(title)(found) or label == "Scan food" and has("9521234543213")(found))',
    # It also tapped only once on a question that was still sliding in, which does nothing.
    'tap(wait_for("Android asks about notifications", lambda found: next((i for i in found if i[0].startswith("Don") and "allow" in i[0]), None)))':
        'no_button = lambda found: next((i for i in found if i[0].startswith("Don") and "allow" in i[0]), None); '
        'wait_for("Android asks about notifications", no_button); '
        'wait_for("Android takes the no", lambda found: bool(found) and (not no_button(found) or bool(tap(no_button(found)) or time.sleep(1))))',
    # v0.1.719 tapped Back only once, which does nothing while the page is still opening.
    'wait_for("the food log is underneath", highest_is("Food"))':
        'wait_for("the food log is underneath", lambda found: highest_is("Food")(found) or '
        'bool(lowest("Find a food")(found) and (back := described("Back")(None)) and (tap(back) or time.sleep(1))))',
}


def lost(old, new, where):
    """Every difference that isn't a pure addition. New fields are fine; a missing or different value is not."""
    if isinstance(old, dict) and isinstance(new, dict):
        problems = []
        for name, value in old.items():
            if name not in new:
                problems.append(f"{where}.{name} is gone (it was {value!r})")
            else:
                problems += lost(value, new[name], f"{where}.{name}")
        return problems
    if isinstance(old, list) and isinstance(new, list) and len(old) == len(new):
        return [problem for i, (a, b) in enumerate(zip(old, new)) for problem in lost(a, b, f"{where}[{i}]")]
    return [] if old == new else [f"{where} changed from {old!r} to {new!r}"]


def read_records(database):
    """Everything logged in a copy of the app's database, as {(kind, id): fields}."""
    connection = sqlite3.connect(database)
    connection.row_factory = sqlite3.Row
    try:
        records = {}
        for row in connection.execute("SELECT * FROM records"):
            fields = dict(row)
            # The change number may move on when an update rewrites a record. Nothing the owner logged is in it.
            del fields["rev"]
            if fields["json"] is not None:
                fields["json"] = json.loads(fields["json"])
            if fields["kind"] not in ESTIMATES:
                records[fields["kind"], fields["id"]] = fields
        return records
    finally:
        connection.close()


def compare(old, new):
    problems = []
    for (kind, record_id), fields in old.items():
        where = f"{kind} {record_id}"
        if (kind, record_id) not in new:
            problems.append(f"{where} is gone")
        else:
            problems += lost(fields, new[kind, record_id], where)
    return problems


def saved_on_phone(with_settings=True):
    """Closes the app, then reads its records and its hidden tabs. Those are only on the phone once one was hidden."""
    adb("shell", "am", "force-stop", PACKAGE)
    with tempfile.TemporaryDirectory() as folder:
        # The journal comes too: if a save was cut short, SQLite needs it to undo the half-finished part.
        names = adb("shell", "ls", f"{DATA}/databases").split()
        for name in (name for name in names if name.startswith("the-lab.db")):
            adb("pull", f"{DATA}/databases/{name}", f"{folder}/{name}")
        records = read_records(f"{folder}/the-lab.db")
    if not with_settings:
        return records, set()
    settings = ET.fromstring(adb("exec-out", "cat", f"{DATA}/shared_prefs/display_settings.xml"))
    return records, {item.text for item in settings.iterfind("set[@name='hidden']/string")}


def version():
    return next(line.strip() for line in adb("shell", "dumpsys", "package", PACKAGE).splitlines() if "versionName=" in line)


def repaired(script):
    for fault, repair in REPAIRS.items():
        script = script.replace(fault, repair)
    return script


def start_over():
    """Takes back what the published script did to the phone itself: it sets a PIN, and counts every alert in the log."""
    adb("shell", "locksettings", "clear", "--old", "1234", check=False)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "cmd", "statusbar", "collapse")
    adb("logcat", "-b", "events", "-c")
    # Android's file screen opens where it was left, and the script expects it to be new.
    adb("shell", "pm", "clear", "com.google.android.documentsui", check=False)


def main(old_apk, old_check, new_apk):
    script = Path(old_check)
    script.write_text(repaired(script.read_text()))
    with tempfile.TemporaryDirectory() as pictures:
        # This also refuses to touch a real phone.
        # It starts by erasing the app, so it can try again when a tap gets lost. That version passed its checks before it
        # was published, and its script can't be fixed any more. The new version only ever gets one try.
        for tries_left in (2, 1, 0):
            if subprocess.run([sys.executable, "-u", old_check, old_apk, pictures]).returncode == 0:
                break
            if not tries_left:
                raise SystemExit("FAILED: the last published version couldn't be filled with made-up data")
            print("The last published version didn't get through its own script. Trying again.", flush=True)
            start_over()
    become_root()
    old_version = version()
    old_records, old_hidden = saved_on_phone()
    kinds = {kind for kind, _ in old_records}
    if not MUST_BE_LOGGED <= kinds:
        raise SystemExit(f"FAILED: the old version should have logged {MUST_BE_LOGGED}, but there is only {kinds}")
    print(f"OK: {old_version} logged {len(old_records)} records: {', '.join(sorted(kinds))}", flush=True)

    adb("install", "-r", new_apk)
    if version() == old_version:
        raise SystemExit(f"FAILED: the phone still has {old_version}")
    adb("logcat", "-c")
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("the updated app opens on Today", highest_is("Today"))
    for tab, logged in [("Weight", "180.5"), ("Food", "540 kcal")]:
        tap_tab(tab)
        wait_for(f"the {tab} tab opens", highest_is(tab))
        # Further down when the old version's script logged more, or when the page starts with a line that is new.
        scroll_down_to(f"{tab} still shows {logged}", lambda found: any(logged in text for text, _, _ in found))
        print(f"OK: after the update, {tab} still shows {logged}", flush=True)

    new_records, new_hidden = saved_on_phone()
    problems = compare(old_records, new_records)
    if new_hidden != old_hidden:
        problems.append(f"the hidden tabs changed from {old_hidden} to {new_hidden}")
    if problems:
        raise SystemExit("FAILED: the update lost or changed what was logged:\n" + "\n".join(problems))
    print(f"OK: all {len(old_records)} records are unchanged after updating to {version()}")


if __name__ == "__main__":
    main(*sys.argv[1:])
