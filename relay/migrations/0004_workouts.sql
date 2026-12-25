-- Workouts, programs, exercises and gyms are ordinary rows in `records`. In a workout's row, `search` has the ids of its exercises.
ALTER TABLE state ADD COLUMN workouts_on INTEGER NOT NULL DEFAULT 0;
