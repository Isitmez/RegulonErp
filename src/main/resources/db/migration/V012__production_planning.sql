CREATE TABLE production_settings (
 id INTEGER PRIMARY KEY CHECK(id=1),
 operators INTEGER NOT NULL CHECK(operators BETWEEN 1 AND 1000),
 minutes_per_day INTEGER NOT NULL CHECK(minutes_per_day BETWEEN 60 AND 1440),
 workdays_per_week INTEGER NOT NULL CHECK(workdays_per_week BETWEEN 5 AND 7)
) STRICT;
-- @statement
INSERT INTO production_settings(id,operators,minutes_per_day,workdays_per_week) VALUES (1,12,540,6);
