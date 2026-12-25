-- Habits are kept in `records` as one row each, of kind 'habit', on the day the phone worked them out.
ALTER TABLE state ADD COLUMN habits_on INTEGER NOT NULL DEFAULT 0;
