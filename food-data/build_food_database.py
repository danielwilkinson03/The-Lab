#!/usr/bin/env python3
"""Builds the app's food database from the USDA's public-domain downloads.

Usage: build_food_database.py <folder>

The folder holds the four zip files named in FILES, from https://fdc.nal.usda.gov/download-datasets ("CSV" column).
Missing ones are downloaded, about 450 MB in all. Takes a few minutes and needs about 3 GB of memory. The result
goes to feature/food/src/main/assets/. docs/FOOD_DATA.md explains the choices made here and how to refresh it.
"""
import array
import collections
import csv
import gzip
import hashlib
import io
import json
import math
import pathlib
import re
import shutil
import sqlite3
import sys
import unicodedata
import urllib.request
import zipfile

SITE = "https://fdc.nal.usda.gov/fdc-datasets/"
FILES = {
    "foundation": "FoodData_Central_foundation_food_csv_2026-10-29.zip",
    "reference": "FoodData_Central_sr_legacy_food_csv_2018-04.zip",
    "survey": "FoodData_Central_survey_food_csv_2024-10-31.zip",
    "branded": "FoodData_Central_branded_food_csv_2026-10-29.zip",
}
HERE = pathlib.Path(__file__).resolve().parent
OUTPUT = HERE.parent / "feature/food/src/main/assets/usda-foods.bin"

# The numbers FoodStore.kt reads. Never reuse one for something else.
LAB, REFERENCE, ESTIMATE, LABEL = range(4)
GRAMS, MILLILITERS = range(2)

# USDA nutrient numbers, first choice first. Most lab-tested foods have no plain 1008.
ENERGY, PROTEIN, CARBS, FAT, FIBER = range(5)
NUTRIENTS = {
    "1008": (ENERGY, 0), "2048": (ENERGY, 1), "2047": (ENERGY, 2),
    "1003": (PROTEIN, 0),
    "1005": (CARBS, 0), "1050": (CARBS, 1),
    "1004": (FAT, 0), "1085": (FAT, 1),
    "1079": (FIBER, 0), "2033": (FIBER, 1),
}
# The survey foods still use an older set of numbers.
OLD_NUTRIENTS = {"208": (ENERGY, 0), "203": (PROTEIN, 0), "205": (CARBS, 0), "204": (FAT, 0), "291": (FIBER, 0)}


def rows(archive, name):
    """The rows of one table, wherever it is inside the zip."""
    path = next(p for p in archive.namelist() if p.endswith("/" + name) or p == name)
    with archive.open(path) as raw:
        yield from csv.DictReader(io.TextIOWrapper(raw, "utf-8", newline=""))


def read_nutrients(archive, wanted, numbering=NUTRIENTS):
    """{fdc_id: [energy, protein, carbs, fat, fiber]} per 100 g or ml, with None where the USDA gives nothing."""
    slot = {fdc: i for i, fdc in enumerate(wanted)}
    values = [array.array("f", [math.nan]) * len(slot) for _ in range(5)]
    choice = [array.array("b", [9]) * len(slot) for _ in range(5)]
    path = next(p for p in archive.namelist() if p.endswith("/food_nutrient.csv"))
    with archive.open(path) as raw:
        lines = io.TextIOWrapper(raw, "utf-8", newline="")
        assert next(lines).startswith('"id","fdc_id","nutrient_id","amount"')
        for line in lines:
            _, fdc, nutrient, amount, _ = line.split('","', 4)
            known = numbering.get(nutrient)
            if known and amount and (i := slot.get(fdc)) is not None:
                kind, preference = known
                if preference < choice[kind][i]:
                    choice[kind][i], values[kind][i] = preference, float(amount)
    # A carbohydrate worked out as "whatever is left" can come out just below zero.
    return {fdc: [None if math.isnan(v[i]) else max(v[i], 0.0) for v in values] for fdc, i in slot.items()}


def has_macros(nutrients):
    return all(n is not None for n in nutrients[:FIBER])


def impossible(nutrients, measure):
    """100 g can't hold more than 100 g of macros, or more calories than pure fat. Allows for label rounding."""
    energy, protein, carbs, fat, fiber = nutrients
    # Fiber and sweeteners explain missing calories from carbs, but nothing does for protein and fat.
    if energy < 0.7 * (4 * protein + 9 * fat) - 20:
        return True
    if measure == MILLILITERS:  # A syrup weighs up to about 1.4 g per ml.
        return energy > 1300 or sum(n or 0 for n in (protein, carbs, fat)) > 145
    return energy > 930 or sum(n or 0 for n in (protein, carbs, fat)) > 110


# --- Names and servings ---------------------------------------------------------------------------------------------

UNITS = {
    "onz": "oz", "oza": "fl oz", "ozs": "oz", "grm": "g", "gm": "g", "mlt": "ml", "tbs": "tbsp", "tbsps": "tbsp",
    "tablespoon": "tbsp", "tablespoons": "tbsp", "teaspoon": "tsp", "teaspoons": "tsp", "pcs": "pieces", "pc": "piece",
    "pkg": "package", "ounce": "oz", "ounces": "oz", "cups": "cups", "undetermined": "",
}
FRACTIONS = {0.25: "1/4", 0.33: "1/3", 0.333: "1/3", 0.5: "1/2", 0.66: "2/3", 0.67: "2/3", 0.667: "2/3", 0.75: "3/4",
             0.2: "1/5", 0.167: "1/6", 0.17: "1/6", 0.666: "2/3", 0.143: "1/7", 0.125: "1/8", 0.13: "1/8", 0.1: "1/10"}
# The app always offers these, so a food doesn't need to list them.
PLAIN_UNIT = re.compile(r"^[\d./ ]*(g|gram|grams|ml|oz|fl oz|lb|serving size)?$")


def number(text):
    value = float(text)
    return FRACTIONS.get(round(value, 3)) or f"{value:g}"


def tidy_serving(text):
    """'1 ONZ' becomes '1 oz' and '3 COOKIES (34g)' becomes '3 cookies'."""
    text = text.replace('""', '"').split("|")[0].strip()
    text = re.sub(r"\s*\(?\s*(about |approx\.? )?[\d.]+\s*(g|gr|grm|grams?|ml|mlt)\.?\s*\)?\s*$", "", text, flags=re.I)
    text = re.sub(r"^([\d./]+)([a-z])", r"\1 \2", re.sub(r"\s+", " ", text), flags=re.I).strip(" ,;/-").rstrip(".")
    text = re.sub(r"^\.(?=\d)", "0.", text)
    text = re.sub(r"\bnlea ", "", re.sub(r",? ns as to [^,)]+", "", text, flags=re.I), flags=re.I)
    if text.count("(") != text.count(")"):
        text = text.replace("(", "").replace(")", "")
    words = [w for w in (UNITS.get(w.strip(".").lower(), w.lower()) for w in text.split(" ")) if w]
    if words and re.fullmatch(r"\d*\.\d+|\d+\.0*", words[0]):
        words[0] = number(words[0])
    if len(words) == 2 and words[0] == "1" and words[1] in ("pieces", "cups", "slices", "cookies", "crackers"):
        words[1] = words[1][:-1]
    if len(words) > 1 and words[1] == "cup" and re.fullmatch(r"[2-9]", words[0]):
        words[1] = "cups"
    label = " ".join(words)
    if len(label) > 40:
        label = label[:40].rsplit(" ", 1)[0]
        if label.count("(") > label.count(")"):
            label = label[:label.rindex("(")]
        label = label.rstrip(" ,-")
    return "" if label in ("none", "n/a", "amount per serving", "per serving") else label if re.search(r"\d", label) else ""


def wrong_size(household, size):
    """True when the serving's weight or volume can't be right, such as "2 tbsp (30g)" at 2808 g."""
    said = re.search(r"([\d.]+)\s*(g|grm|grams?|ml|mlt|oz|onz|fl oz|oza)\b", household, re.I)
    try:
        value = float(said[1]) * (28.35 if "o" in said[2].lower() else 1) if said else size
    except ValueError:
        value = size
    # "4 oz" of one part of a kit can be much less than the serving, so only a large gap counts.
    return size > 1000 or value > 0 and not 0.33 < size / value < 3


SMALL_WORDS = {"and", "or", "with", "of", "in", "the", "a", "an", "for", "to", "no", "from", "by", "&"}


def tidy_name(text):
    """Most packaged foods are written in capitals."""
    text = re.sub(r"\s+", " ", text).strip(" ,")
    letters = [c for c in text if c.isalpha()]
    if letters and sum(c.isupper() for c in letters) > 0.7 * len(letters):
        words = text.lower().split(" ")
        text = " ".join(w if i and w in SMALL_WORDS else capital(w) for i, w in enumerate(words))
    # "KETCHUP, KETCHUP" and the like.
    parts = [p.strip() for p in text.split(",")]
    kept = []
    for part in parts:  # "Vanilla Ice Cream, Vanilla" says nothing new after the comma.
        if part and not set(plain(part).split()).issubset(plain(" ".join(kept)).split()):
            kept.append(part)
    return ", ".join(kept)


def unlikely(food, size):
    """Sorts servings by how far they are from an amount people eat at once, so the first is a sensible start."""
    usual = food["typical"] or min(max(150 / max(food["nutrients"][ENERGY], 1) * 100, 10), 200)
    return abs(math.log(size / usual))


def readable(name):
    """Spells out the survey's abbreviations: NFS is "not further specified", NS is "not specified"."""
    name = re.sub(r",? \(?NFS\)?", "", name)
    return re.sub(r"NS as to ([^,]+)", lambda m: m[1] + " not specified", name)


def capital(word):
    return re.sub(r"(^|[-/(&\"])([a-zà-ÿ])", lambda m: m[1] + m[2].upper(), word)


def tidy_brand(brand, owner):
    brand = brand.strip() or re.sub(r"\s*\(\d+\)", "", owner)
    brand = re.sub(r",? *\b(inc|llc|ltd|limited|corp|corporation|incorporated|l\.l\.c|co|company|lp)\b\.?,?", "", brand, flags=re.I)
    brand = tidy_name(brand).strip(" .,")
    return None if brand.lower() in ("", "not a branded item", "no brand", "unbranded", "none") else brand[:60]


def plain(text):
    """What the search index holds. FoodStore.kt does the same to what is typed."""
    text = re.sub(r"['’`\u0300-\u036f]", "", unicodedata.normalize("NFKD", text.lower()))
    # "M&M's" and "H-E-B" are one word each.
    text = re.sub(r"(?<![a-z0-9])([a-z0-9])(?:\s*&\s*|[.-])(?=[a-z]{1,2}(?![a-z0-9]))", r"\1", text)
    return re.sub(r"[^a-z0-9]+", " ", text).strip()


def barcode(text):
    digits = re.sub(r"\D", "", text).lstrip("0")
    if 5 <= len(digits) <= 7:
        digits = upc_a(digits.zfill(8)) or digits
    return int(digits) if 6 <= len(digits) <= 14 else None


def upc_a(upc_e):
    """Small packages carry a short code. The full one has the zeros put back. FoodLibrary.kt does the same."""
    middle, check, last = upc_e[1:7], upc_e[7], upc_e[6]
    if last in "012":
        body = middle[:2] + last + "0000" + middle[2:5]
    elif last == "3":
        body = middle[:3] + "00000" + middle[3:5]
    elif last == "4":
        body = middle[:4] + "00000" + middle[4]
    else:
        body = middle[:5] + "0000" + last
    full = upc_e[0] + body + check
    return full if sum(int(d) * (3 if i % 2 == 0 else 1) for i, d in enumerate(full)) % 10 == 0 else None


# --- Common foods ---------------------------------------------------------------------------------------------------

# Everyday words for the USDA's own, added to the search index: when a name has all of the left, it also gets the right.
ALSO_CALLED = json.loads((HERE / "also_called.json").read_text())
# What people mean by "chicken breast" or "egg", as [the USDA's name, a plainer name to show]. These come first.
# Two more values set the serving to start from, and its grams, where the automatic choice is odd. A last
# `true` drops the USDA's own servings, where those are wrong.
EVERYDAY = json.loads((HERE / "everyday.json").read_text())
# Foods few people mean, which otherwise crowd out the ordinary one.
UNUSUAL = re.compile(
    r"babyfood|baby food|infant|toddler|alaska native|northern plains|navajo|hopi|apache|southwest|shoshone|"
    r"usda commodity|school lunch|restaurant|fast food|imported|new zealand|australian|dehydrated|freeze-dried|"
    r"dietary supplement|industrial|unprepared|composite of trimmed|separable fat|without salt|with salt|"
    r"variety meats|mechanically|imitation|reduced sodium|low sodium|unenriched|formulated|human|"
    r"dried|powder|meatless|as ingredient|for use |pre-cooked|puffed|flour|pre-gelatinized|frozen|pickled|cartilage|"
    r"tail|giblets|malted|sandwich|salad", re.I)


def common_foods(archives):
    foundation, reference, survey = (archives[k] for k in ("foundation", "reference", "survey"))
    def gather(archive, data_type, origin, portion, numbering=NUTRIENTS):
        named = {r["fdc_id"]: r["description"] for r in rows(archive, "food.csv") if r["data_type"] == data_type}
        nutrients = read_nutrients(archive, named, numbering)
        units = {r["id"]: r["name"] for r in rows(archive, "measure_unit.csv")}
        servings, typical = collections.defaultdict(list), {}
        for r in rows(archive, "food_portion.csv"):
            if r["fdc_id"] in named and float(r["gram_weight"] or 0) > 0:
                if "not specified" in r["portion_description"].lower():
                    typical[r["fdc_id"]] = float(r["gram_weight"])  # What the survey assumes when nobody said.
                label = portion(r, units.get(r["measure_unit_id"], ""))
                if label and not PLAIN_UNIT.match(label) and label not in (s[0] for s in servings[r["fdc_id"]]):
                    servings[r["fdc_id"]].append((label, float(r["gram_weight"])))
        return {fdc: dict(fdc=int(fdc), origin=origin, name=tidy_name(name), brand=None, measure=GRAMS, barcode=None,
                          nutrients=nutrients[fdc], servings=servings[fdc], typical=typical.get(fdc), words=plain(name))
                for fdc, name in named.items() if has_macros(nutrients[fdc])}

    def counted(r, unit):
        if unit.lower().startswith("racc") or "yield from" in r["modifier"]:
            return None
        unit = "" if unit == "undetermined" else unit
        return tidy_serving(" ".join(p for p in (r["amount"] or "1", unit, r["modifier"], r["portion_description"]) if p))

    def described(r, unit):
        text = r["portion_description"]
        return None if "not specified" in text.lower() else tidy_serving(text.replace("(NFS)", "").replace(", NFS", ""))

    # The download also has older measurements, which this list leaves out.
    current = {r["fdc_id"] for r in rows(foundation, "foundation_food.csv")}
    lab = gather(foundation, "foundation_food", LAB, counted)
    lab = {fdc: food for fdc, food in lab.items() if fdc in current}
    tables = gather(reference, "sr_legacy_food", REFERENCE, counted)
    dishes = gather(survey, "survey_fndds_food", ESTIMATE, described, OLD_NUTRIENTS)

    # The same food measured again: keep the new numbers, with the old name's search words and servings.
    old_ids = {r["NDB_number"]: r["fdc_id"] for r in rows(reference, "sr_legacy_food.csv")}
    for r in rows(foundation, "foundation_food.csv"):
        new, old = lab.get(r["fdc_id"]), tables.get(old_ids.get(r["NDB_number"]))
        if new and old:
            del tables[old_ids[r["NDB_number"]]]
            new["words"] += " " + old["words"]
            known = {label for label, _ in new["servings"]}
            new["servings"] = new["servings"] + [s for s in old["servings"] if s[0] not in known]

    # Where two have the same name, the better source wins, then the newer one.
    named = {}
    for food in sorted([*lab.values(), *tables.values(), *dishes.values()], key=lambda f: (f["origin"], -f["fdc"])):
        named.setdefault(plain(food["name"]), food)
    foods = list(named.values())
    everyday = {plain(name): (i, shown, *usual) for i, (name, shown, *usual) in enumerate(EVERYDAY)}
    for food in foods:
        place, shown, *usual = everyday.pop(plain(food["name"]), (len(EVERYDAY), None))
        food["servings"].sort(key=lambda s: unlikely(food, s[1]))
        if usual:
            label, size, *alone = usual
            food["servings"] = [(label, size)] + ([] if alone else [s for s in food["servings"] if s[0] != label])
        food["servings"] = food["servings"][:12]
        food["standing"] = 1 if shown else -1 if UNUSUAL.search(food["name"]) else 0
        food["order"] = place
        if shown:
            food["name"], food["words"] = shown, f"{plain(shown)} {food['words']}"
        words = set(food["words"].split())
        extra = [new for old, new in ALSO_CALLED if words.issuperset(old.split())]
        food["words"] = " ".join([food["words"], *extra])
        food["name"] = readable(food["name"])
    if everyday:
        raise SystemExit(f"everyday.json names foods the USDA no longer has: {sorted(everyday)}")
    # The app looks at the first matches in this order, so ordinary foods come first.
    foods.sort(key=lambda f: (-f["standing"], f["order"], len(f["name"]), f["fdc"]))
    return foods


# --- Packaged foods -------------------------------------------------------------------------------------------------

def packaged_foods(archive):
    versions = collections.defaultdict(list)
    measures = {"g": GRAMS, "grm": GRAMS, "gm": GRAMS, "": GRAMS, "ml": MILLILITERS, "mlt": MILLILITERS}
    for r in rows(archive, "branded_food.csv"):
        code, measure = barcode(r["gtin_upc"]), measures.get(r["serving_size_unit"].lower())
        if code and measure is not None and r["market_country"] in ("United States", "US") and not r["discontinued_date"]:
            versions[code].append((
                r["available_date"], int(r["fdc_id"]), measure, float(r["serving_size"] or 0),
                r["household_serving_fulltext"], r["brand_name"], r["brand_owner"]))
    nutrients = read_nutrients(archive, [str(v[1]) for group in versions.values() for v in group])

    chosen, left_out = {}, collections.Counter()
    for code, group in versions.items():
        group.sort(reverse=True)
        # The newest that is complete and possible. An old recipe with good numbers beats a new one without.
        complete = [v for v in group if has_macros(nutrients[str(v[1])])]
        best = next((v for v in complete if not impossible(nutrients[str(v[1])], v[2])), None)
        if best is None:
            left_out["impossible numbers" if complete else "no macros"] += 1
        else:
            chosen[str(best[1])] = (code, len(group), best)
    print(f"packaged: {len(versions):,} barcodes, {len(chosen):,} kept, left out: {dict(left_out)}")

    foods, brand_size = [], collections.Counter()
    for r in rows(archive, "food.csv"):
        if r["fdc_id"] not in chosen:
            continue
        code, count, (_, fdc, measure, size, household, brand, owner) = chosen[r["fdc_id"]]
        name, brand = tidy_name(r["description"]), tidy_brand(brand, owner)
        if len(name) > 120:
            name = name[:120].rsplit(" ", 1)[0].rstrip(" ,") + "…"
        if not name:
            continue
        label = tidy_serving(household)
        if wrong_size(household, size):
            size = 0
        if PLAIN_UNIT.match(label) and not label.endswith("oz"):
            label = "1 serving"
        brand_size[brand] += 1
        foods.append(dict(fdc=fdc, origin=LABEL, name=name, brand=brand, measure=measure, barcode=code, versions=count,
                          nutrients=nutrients[r["fdc_id"]], servings=[(label, size)] if size > 0 else [],
                          words=plain(name + " " + (brand or "")), standing=0))
    # Long-lived products of large brands with short names first: the closest free stand-in for popularity.
    foods.sort(key=lambda f: (len(f["name"]) / 12 - math.log2(f["versions"]) - math.log2(brand_size[f["brand"]]) / 2, f["fdc"]))
    return foods


# --- Output ---------------------------------------------------------------------------------------------------------

def write(common, packaged, path):
    path.unlink(missing_ok=True)
    db = sqlite3.connect(path)
    db.executescript("""
        PRAGMA page_size = 4096;
        CREATE TABLE food (
            id INTEGER PRIMARY KEY, fdc_id INTEGER NOT NULL, origin INTEGER NOT NULL, standing INTEGER NOT NULL, name TEXT NOT NULL, brand TEXT,
            measure INTEGER NOT NULL, energy_cal INTEGER, protein_mg INTEGER, carbs_mg INTEGER, fat_mg INTEGER,
            fiber_mg INTEGER, servings TEXT NOT NULL, barcode INTEGER);
        CREATE VIRTUAL TABLE common USING fts4(content="", words, tokenize=porter);
        CREATE VIRTUAL TABLE packaged USING fts4(content="", words, tokenize=porter);
    """)
    seen = set()
    for i, f in enumerate(common + packaged, 1):
        servings = "\n".join(f"{label}\t{size:.6g}" for label, size in f["servings"])
        numbers = [None if n is None else round(n * 1000) for n in f["nutrients"]]
        db.execute("INSERT INTO food VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                   (i, f["fdc"], f["origin"], f["standing"], f["name"], f["brand"], f["measure"], *numbers, servings, f["barcode"]))
        if f["barcode"] is None:
            db.execute("INSERT INTO common (docid, words) VALUES (?, ?)", (i, f["words"]))
        else:
            # The same product in another size has its own barcode, but is only worth listing once.
            same = (f["words"], round((f["nutrients"][ENERGY] or 0) / 10))
            if same not in seen:
                seen.add(same)
                db.execute("INSERT INTO packaged (docid, words) VALUES (?, ?)", (i, f["words"]))
    db.executescript("""
        INSERT INTO common(common) VALUES ('optimize');
        INSERT INTO packaged(packaged) VALUES ('optimize');
        CREATE INDEX food_barcode ON food (barcode) WHERE barcode IS NOT NULL;
        CREATE INDEX food_fdc_id ON food (fdc_id);
    """)
    db.commit()
    db.execute("VACUUM")
    db.close()
    print(f"{len(common):,} common foods, {len(packaged):,} packaged, {len(seen):,} of them listed in search")


def main(folder):
    folder = pathlib.Path(folder)
    archives = {}
    for key, name in FILES.items():
        if not (folder / name).exists():
            print("downloading", name)
            partial = folder / (name + ".part")
            urllib.request.urlretrieve(SITE + name, partial)
            partial.rename(folder / name)
        archives[key] = zipfile.ZipFile(folder / name)
    database = folder / "usda-foods.db"
    write(common_foods(archives), packaged_foods(archives["branded"]), database)
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    # No date or name inside, so the same downloads always give the same file.
    with database.open("rb") as source, OUTPUT.open("wb") as raw, gzip.GzipFile("", "wb", 9, raw, mtime=0) as target:
        shutil.copyfileobj(source, target)
    # A new version replaces the copy already unpacked on the phone.
    OUTPUT.with_suffix(".version").write_text(hashlib.sha256(OUTPUT.read_bytes()).hexdigest()[:12] + "\n")
    print(f"{database.stat().st_size / 1e6:.0f} MB on the phone, {OUTPUT.stat().st_size / 1e6:.0f} MB in the app")


if __name__ == "__main__":
    main(*sys.argv[1:])
