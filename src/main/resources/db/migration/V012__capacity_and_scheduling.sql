CREATE TABLE work_center_capacities (
    stage TEXT PRIMARY KEY CHECK(stage IN ('CUTTING','SEWING','QUALITY_CONTROL')),
    daily_capacity_units INTEGER NOT NULL CHECK(daily_capacity_units BETWEEN 1 AND 1000000000),
    work_saturdays INTEGER NOT NULL DEFAULT 1 CHECK(work_saturdays IN (0, 1)),
    updated_by INTEGER REFERENCES users(id),
    updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
INSERT INTO work_center_capacities(stage, daily_capacity_units, work_saturdays) VALUES
    ('CUTTING', 400, 1),
    ('SEWING', 250, 1),
    ('QUALITY_CONTROL', 500, 1);
-- @statement
CREATE TRIGGER trg_work_center_capacities_no_delete
BEFORE DELETE ON work_center_capacities
BEGIN
    SELECT RAISE(ABORT, 'Work center capacity rows cannot be deleted');
END;
-- @statement
CREATE TABLE supplier_capacities (
    supplier_id INTEGER PRIMARY KEY REFERENCES suppliers(id),
    daily_capacity_units INTEGER NOT NULL CHECK(daily_capacity_units BETWEEN 1 AND 1000000000),
    lead_buffer_days INTEGER NOT NULL DEFAULT 1 CHECK(lead_buffer_days BETWEEN 0 AND 30),
    updated_by INTEGER NOT NULL REFERENCES users(id),
    updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
