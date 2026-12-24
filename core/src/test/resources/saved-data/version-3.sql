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
INSERT INTO records VALUES ('exercise', 'made-up-exercise-1', 9, 1933176609000, NULL, NULL, '{"name":"Example press","main_muscle":"chest","other_muscles":["front_delts","triceps"],"equipment":"barbell","tracking":"weight_reps"}');
INSERT INTO records VALUES ('exercise_settings', 'made-up-exercise-1', 9, 1933176609000, NULL, NULL, '{"note":"Seat on 4","rest_s":150,"max_g":100000,"suggest":false}');
INSERT INTO records VALUES ('gym', 'made-up-gym-1', 9, 1933176609000, NULL, NULL, '{"name":"Example gym","weight_unit":"lb","bars":[{"name":"Olympic bar","equipment":"barbell","weight_g":20412}],"plates":[{"weight_g":20412,"pairs":4},{"weight_g":1134,"pairs":null}],"dumbbells_g":[4536,6804],"machines":[{"exercise_id":"std-lat-pulldown","weights_g":[4536,9072],"empty_g":null},{"exercise_id":"std-leg-press","weights_g":null,"empty_g":53524}]}');
INSERT INTO records VALUES ('program', 'made-up-program-version-1', 9, 1933176609000, '2031-04-01', NULL, '{"effective_from":"2031-04-01","program_id":"made-up-program","name":"Example program","order":"weekdays","routines":[{"id":"made-up-routine-1","name":"Push A","exercises":[{"id":"made-up-plan-1","exercise_id":"made-up-exercise-1","exercise":{"name":"Example press","main_muscle":"chest","other_muscles":["front_delts","triceps"],"equipment":"barbell","tracking":"weight_reps"},"sets":[{"type":"working","reps_min":8,"reps_max":12,"weight_g":null,"percent_tenths":825,"rir_tenths":15,"seconds":null,"distance_cm":null}],"superset":1,"rest_s":120,"note":"Slow down"}],"weekdays":["monday","thursday"],"week":2,"note":"Made-up note"}],"cycle_weeks":2,"cycle_start":"2031-03-31","archived":false}');
INSERT INTO records VALUES ('active_program', 'made-up-active-1', 9, 1933176609000, '2031-04-01', NULL, '{"effective_from":"2031-04-01","program_id":"made-up-program"}');
INSERT INTO records VALUES ('workout', 'made-up-workout-1', 10, 1933176610000, '2031-04-05', 1933176600, '{"day":"2031-04-05","at":"2031-04-05T12:30:00-05:00","ended_at":"2031-04-05T13:20:00-05:00","name":"Push A","program_id":"made-up-program","routine_id":"made-up-routine-1","gym_id":"made-up-gym-1","note":"Made-up note","exercises":[{"id":"made-up-done-1","plan_id":"made-up-plan-1","exercise_id":"made-up-exercise-1","exercise":{"name":"Example press","main_muscle":"chest","other_muscles":["front_delts","triceps"],"equipment":"barbell","tracking":"weight_reps"},"superset":1,"rest_s":120,"note":null,"sets":[{"id":"made-up-set-1","type":"warm_up","plan":null,"done_at":"2031-04-05T12:35:00-05:00","weight_g":40000,"reps":10,"rir_tenths":null,"seconds":null,"distance_cm":null},{"id":"made-up-set-2","type":"working","plan":{"type":"working","reps_min":8,"reps_max":12,"weight_g":null,"percent_tenths":825,"rir_tenths":15,"seconds":null,"distance_cm":null},"done_at":"2031-04-05T12:40:00-05:00","weight_g":82500,"reps":9,"rir_tenths":15,"seconds":null,"distance_cm":null},{"id":"made-up-set-3","type":"drop","plan":null,"done_at":null,"weight_g":null,"reps":null,"rir_tenths":null,"seconds":null,"distance_cm":null}]}]}');
