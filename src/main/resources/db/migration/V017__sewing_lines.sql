CREATE TABLE sewing_lines (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200),
 operators INTEGER NOT NULL CHECK(operators BETWEEN 1 AND 1000),
 minutes_per_day INTEGER NOT NULL CHECK(minutes_per_day BETWEEN 60 AND 1440),
 active INTEGER NOT NULL CHECK(active IN (0,1))
) STRICT;
-- @statement
INSERT INTO sewing_lines(code,name,operators,minutes_per_day,active) SELECT 'LINE-1','Line 1',operators,minutes_per_day,1 FROM production_settings WHERE id=1;
-- @statement
CREATE TABLE sewing_assignments (
 sewing_record_id INTEGER PRIMARY KEY REFERENCES sewing_records(id),
 line_id INTEGER NOT NULL REFERENCES sewing_lines(id)
) STRICT;
-- @statement
CREATE INDEX idx_sewing_assignments_line ON sewing_assignments(line_id);
-- @statement
CREATE TABLE sewing_output_days (
 progress_id INTEGER PRIMARY KEY REFERENCES sewing_progress(id),
 line_id INTEGER REFERENCES sewing_lines(id),
 work_date TEXT NOT NULL CHECK(length(work_date)=10)
) STRICT;
-- @statement
CREATE INDEX idx_sewing_output_days_date ON sewing_output_days(work_date,line_id);
