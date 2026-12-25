#!/usr/bin/env python3
"""Makes a file of restaurant menus for the app from tables of the numbers that each restaurant publishes.

Usage: make_menu_file.py <folder with the tables> <file to write>
Keep both outside this repo: it is public, and where someone eats is private.

The folder needs restaurants.csv (id, name, source, checked_on) and one <id>.csv for each restaurant
(section, name, serving, grams, kcal, protein, carbs, fat, fiber). Leave a number empty when it isn't published.
"""
import csv
import datetime
import hashlib
import json
import pathlib
import re
import sys

NUTRIENTS = {"kcal": "energy_cal", "protein": "protein_mg", "carbs": "carbs_mg", "fat": "fat_mg", "fiber": "fiber_mg"}


def rows(path, columns):
    with path.open(newline="", encoding="utf-8-sig") as file:
        table = csv.DictReader(file)
        if table.fieldnames != columns:
            raise SystemExit(f"{path.name} needs the columns {', '.join(columns)}")
        return [{name: (text or "").strip() for name, text in row.items()} for row in table]


def thousandths(text):
    return round(float(text) * 1000) if text else None


def slug(text):
    text = re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")
    # The app takes 60 characters. Two sizes of a drink can differ only after that, so a cut name ends with a code.
    return text if len(text) <= 60 else f"{text[:51].strip('-')}-{hashlib.sha256(text.encode()).hexdigest()[:8]}"


def looks_wrong(row):
    """The same rule as the app: more than 20% and 20 kcal away from what the macros add up to."""
    if not all(row[name] for name in ("kcal", "protein", "carbs", "fat")):
        return False
    kcal, protein, carbs, fat = (float(row[name]) for name in ("kcal", "protein", "carbs", "fat"))
    return abs(kcal - 4 * protein - 4 * carbs - 9 * fat) > max(20, 0.2 * kcal)


def menu_items(path):
    table = rows(path, ["section", "name", "serving", "grams", *NUTRIENTS])
    names = [slug(row["name"]) for row in table]
    items = {}
    for row, name in zip(table, names):
        # The id must stay the same in the next version, so it comes from the words and not from the place in the list.
        item_id = name if names.count(name) == 1 else slug(f"{row['name']} {row['serving']}")
        if not item_id or not row["section"] or not row["serving"]:
            raise SystemExit(f"{path.name}: something is missing in {row}")
        if item_id in items:
            raise SystemExit(f"{path.name}: {row['name']}, {row['serving']} is listed twice")
        if not row["kcal"]:
            raise SystemExit(f"{path.name}: {row['name']} has no calories")
        if looks_wrong(row):
            print(f"Check {path.stem}: {row['name']}, {row['serving']}: the calories don't match the macros")
        items[item_id] = {
            "id": item_id, "section": row["section"], "name": row["name"], "serving_name": row["serving"],
            "serving_weight_mg": thousandths(row["grams"]),
            "nutrients": {field: thousandths(row[name]) for name, field in NUTRIENTS.items()},
        }
    return list(items.values())


def main(folder, output):
    folder = pathlib.Path(folder)
    menus = []
    for row in rows(folder / "restaurants.csv", ["id", "name", "source", "checked_on"]):
        if not re.fullmatch("[a-z0-9]{3,40}", row["id"]):
            raise SystemExit(f"{row['id']}: an id needs 3 to 40 lower case letters or digits")
        datetime.date.fromisoformat(row["checked_on"])
        items = menu_items(folder / f"{row['id']}.csv")
        menus.append({"id": row["id"], "menu": {"name": row["name"], "source": row["source"], "checked_on": row["checked_on"], "items": items}})
        print(f"{row['name']}: {len(items)} items")
    pathlib.Path(output).write_text(json.dumps({"format": "the-lab-menus-1", "menus": menus}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(*sys.argv[1:])
