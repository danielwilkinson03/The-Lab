CREATE TABLE records (
    kind TEXT NOT NULL,
    id TEXT NOT NULL,
    rev INTEGER NOT NULL,
    saved_at INTEGER NOT NULL,
    day TEXT,
    time INTEGER,
    json TEXT,
    PRIMARY KEY (kind, id)
);
CREATE INDEX records_by_day ON records (kind, day, time);
CREATE INDEX records_by_rev ON records (rev);
CREATE TABLE state (name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
INSERT INTO state VALUES ('rev', '10');
INSERT INTO records VALUES ('preferences', 'the-only-preferences', 1, 1933176601000, NULL, NULL, '{"weight_unit":"lb","week_starts_on":"sunday"}');
INSERT INTO records VALUES ('goal', 'd9c01761-888e-4144-bf59-e09d8a08783f', 2, 1933176602000, '2031-03-01', NULL, '{"effective_from":"2031-03-01","phase":"bulk","weekly_change_g":225,"goal_weight_g":null}');
INSERT INTO records VALUES ('targets', 'fbabcdf6-1014-4c62-a3db-0b4fbf4b8077', 2, 1933176602000, '2031-03-01', NULL, '{"effective_from":"2031-03-01","every_day":{"energy_cal":2750000,"protein_mg":175000,"carbs_mg":330000,"fat_mg":80000,"fiber_mg":null},"training_day":{"energy_cal":2950000,"protein_mg":175000,"carbs_mg":377500,"fat_mg":80000,"fiber_mg":35000},"rest_day":null}');
INSERT INTO records VALUES ('food_entry', 'made-up-food-1', 3, 1933176603000, '2031-04-05', 1933176600, '{"day":"2031-04-05","at":"2031-04-05T12:30:00-05:00","name":"Rolled oats","brand":"Example Mills","source":"usda","amount":60.0,"unit":"g","weight_mg":60000,"energy_cal":227400,"protein_mg":7900,"carbs_mg":40600,"fat_mg":3900,"fiber_mg":6100,"food_id":"made-up-oats"}');
INSERT INTO records VALUES ('food_entry', 'made-up-food-2', 4, 1933176604000, '2031-04-05', 1933219800, '{"day":"2031-04-05","at":"2031-04-06T00:30:00-05:00","name":"Dinner out","brand":null,"source":"quick_add","amount":null,"unit":null,"weight_mg":null,"energy_cal":845000,"protein_mg":null,"carbs_mg":null,"fat_mg":null,"fiber_mg":null,"food_id":null}');
INSERT INTO records VALUES ('food_entry', 'made-up-food-3', 6, 1933176606000, NULL, NULL, NULL);
INSERT INTO records VALUES ('expenditure_day', 'day-2031-04-05', 7, 1933176607000, '2031-04-05', NULL, '{"day":"2031-04-05","energy_cal":2480000}');
INSERT INTO records VALUES ('nutrition_day', 'day-2031-04-05', 7, 1933176607000, '2031-04-05', NULL, '{"day":"2031-04-05","status":"partial"}');
INSERT INTO records VALUES ('weigh_in', '4a332d00-0394-4200-a86c-901ece718efe', 7, 1933176607000, '2031-04-05', 1933176600, '{"day":"2031-04-05","at":"2031-04-05T12:30:00-05:00","weight_g":80150}');
INSERT INTO records VALUES ('weight_trend_day', 'day-2031-04-05', 7, 1933176607000, '2031-04-05', NULL, '{"day":"2031-04-05","weight_g":80000}');
INSERT INTO records VALUES ('proposal', 'made-up-proposal-1', 8, 1933176608000, NULL, 1933176600, '{"type":"targets","change":{"effective_from":"2031-04-06"},"reason":"Made-up reason","base_rev":2,"status":"rejected","at":"2031-04-05T12:30:00-05:00","decided_at":"2031-04-05T13:30:00-05:00"}');
INSERT INTO records VALUES ('custom_food', 'made-up-custom-food-1', 9, 1933176609000, NULL, NULL, '{"name":"Peanut bar","brand":"Example Snacks","barcode":"12345678905","serving_name":"1 bar","serving_weight_mg":60000,"serving_volume_ul":null,"nutrients":{"energy_cal":250000,"protein_mg":20000,"carbs_mg":23000,"fat_mg":9000,"fiber_mg":null}}');
INSERT INTO records VALUES ('custom_food', 'made-up-custom-food-2', 9, 1933176609000, NULL, NULL, '{"name":"Oat drink","brand":null,"barcode":null,"serving_name":"1 cup","serving_weight_mg":null,"serving_volume_ul":240000,"nutrients":{"energy_cal":120000,"protein_mg":3000,"carbs_mg":16000,"fat_mg":5000,"fiber_mg":2000}}');
INSERT INTO records VALUES ('recipe', 'made-up-recipe-1', 10, 1933176610000, NULL, NULL, '{"name":"Overnight oats","ingredients":[{"name":"Rolled oats","brand":"Example Mills","source":"usda_label","amount":60.0,"unit":"g","measure":"g","unit_size":1.0,"per":100.0,"nutrients":{"energy_cal":379000,"protein_mg":13200,"carbs_mg":67700,"fat_mg":6500,"fiber_mg":10100}},{"name":"Oat drink","brand":null,"source":"custom","amount":1.5,"unit":"1 cup","measure":"ml","unit_size":240.0,"per":240.0,"nutrients":{"energy_cal":120000,"protein_mg":3000,"carbs_mg":16000,"fat_mg":5000,"fiber_mg":2000}}],"cooked_weight_mg":410000,"servings":2.0}');
