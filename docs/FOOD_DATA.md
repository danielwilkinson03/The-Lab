# Food data

Where the app's calories and macros come from. Read this before changing food search, barcode lookup or the food database.

## What is in it
Everything that ships is the USDA's FoodData Central, which is public domain. It is inside the app, so search works with no signal and nothing typed or scanned leaves the phone.

| Shown as | USDA name | What it is |
|---|---|---|
| Lab tested | Foundation Foods | Measured recently in a lab. The best numbers, but only a few hundred foods |
| USDA reference | SR Legacy | The standard food tables, last updated in 2018 |
| Estimate | Survey foods (FNDDS) | Mixed dishes, worked out from typical recipes |
| From the label | Branded Foods | US packaged foods with a barcode, as told to the USDA by the maker |

Choices made when it is built:
- A food without calories, protein, carbs and fat is left out. Missing fiber stays unknown, never 0.
- Packaged foods use the newest complete version of each barcode. Ones with impossible numbers, such as 150 g of carbs in 100 g, are left out.
- Where two sources have the same food, the better source wins.
- `food-data/everyday.json` lists the foods people usually mean, with a plainer name. They come first in search. `food-data/also_called.json` adds other words for a food.

## Using it
`FoodLibrary.of(context)` in `feature/food` is the only way in: `search`, `findBarcode` and `find`. Every food is a `Food`, wherever it came from. `List<Food>.matching(query)` ranks other foods the same way.

- Logging copies the numbers into the `FoodEntry`. A newer database never changes history.
- A barcode that `findBarcode` doesn't know is looked up on Open Food Facts, if there is a connection. Volunteers fill it in, so its numbers only pre-fill the page for adding a food, and count once the owner has checked and saved them. Never copy its data into this repo: its share-alike license would spread to ours. What may be sent is in `docs/SECURITY.md`.
- A packaged food's id holds its barcode, so it stays the same in a newer database. Other ids can disappear, and `find` then gives `null`.
- The first use after an update unpacks the database, about 70 MB, which takes a few seconds. That copy holds nothing the owner logged and can be deleted at any time.

## Refreshing it
The USDA publishes new files each April and October. The app file grows by nothing, but each new version adds about 34 MB to the repo's history, so twice a year is enough.

1. Put the new file names from https://fdc.nal.usda.gov/download-datasets in `FILES` in `food-data/build_food_database.py`.
2. Run `python3 food-data/build_food_database.py <a folder outside the repo>`. It downloads about 450 MB, takes a few minutes and needs only Python. It stops if a food in `everyday.json` is gone.
3. Run `./gradlew :feature:food:testDebugUnitTest`. It searches the real database for everyday foods.
4. Commit both files in `feature/food/src/main/assets/`.

## Restaurant menus
The owner's restaurants come from a file that the owner opens in the app (Food, Add food, Restaurants). They never go in this repo: it is public, where someone eats is private, and a chain's terms may not allow republishing its menu. The app sends nothing and looks nothing up.

- Each menu is one `restaurant_menu` record, so backups include it. It stays on the phone. What is logged from it is an ordinary food entry with the restaurant as its brand.
- Use only numbers the restaurant itself publishes. Leave out what it doesn't give: a missing number shows as unknown, never 0.
- "What should I order?" (`Order.kt`) ranks orders of one to three items by what is left of the day. Menus don't say what is a meal and what is a sauce or a drink, so it goes by their headings and names. After changing those rules, or adding a menu with new kinds of headings, look at what it suggests for every menu in the owner's file. Never name a restaurant or its dishes in the rules or tests.
- For a place without a saved menu, the owner shares its name or a photo of the menu with Claude, after seeing the whole text. The app itself still looks nothing up.
- Search shows a restaurant's food first when the restaurant is named, and otherwise after the common foods.

To add or refresh menus:
1. In a folder outside this repo, write `restaurants.csv` and one table per restaurant. `feature/food/src/test/resources/menus/` has made-up examples. Keep each restaurant's `id` and the items' names the same as last time, so that the new menu replaces the old one and usual foods get the new numbers.
2. Run `python3 food-data/make_menu_file.py <that folder> <file to write>`. It lists items whose calories don't match their macros. Compare those with the source.
3. Give the owner the file. After six months the app says that a menu is old.
