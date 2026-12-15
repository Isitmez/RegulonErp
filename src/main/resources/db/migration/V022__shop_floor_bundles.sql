-- Shop floor: operators with badge codes, the piece-rate setting, bundles of cut pieces (labelled with a QR code) and
-- the operation scans that pay operators per piece. The final scan of a bundle posts sewing progress through
-- SewingService; bundle_completions links the bundle to that progress entry so it is posted exactly once.
CREATE TABLE operators (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 32),
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 80),
    line_id INTEGER REFERENCES sewing_lines(id),
    active INTEGER NOT NULL CHECK(active IN (0,1)),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_operators_line ON operators(line_id);
-- @statement
CREATE TABLE piece_rate_settings (
    id INTEGER PRIMARY KEY CHECK(id=1),
    minute_rate_minor INTEGER NOT NULL CHECK(minute_rate_minor BETWEEN 0 AND 1000000000)
) STRICT;
-- @statement
INSERT INTO piece_rate_settings(id, minute_rate_minor)
VALUES (1, coalesce((SELECT minute_cost_minor FROM costing_settings WHERE id=1), 0));
-- @statement
CREATE TABLE cutting_bundles (
    id INTEGER PRIMARY KEY,
    bundle_code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(bundle_code)) BETWEEN 1 AND 64),
    cutting_record_id INTEGER NOT NULL REFERENCES cutting_records(id),
    sequence INTEGER NOT NULL CHECK(sequence BETWEEN 1 AND 10000),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 10000),
    shade TEXT COLLATE NOCASE CHECK(shade IS NULL OR length(trim(shade)) BETWEEN 1 AND 40),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    UNIQUE(cutting_record_id, sequence)
) STRICT;
-- @statement
-- Only completed cutting batches are bundled, and never beyond the pieces they cut.
CREATE TRIGGER trg_cutting_bundles_batch
BEFORE INSERT ON cutting_bundles
WHEN NOT EXISTS (SELECT 1 FROM cutting_records WHERE id=NEW.cutting_record_id AND status='COMPLETED')
  OR (SELECT coalesce(sum(quantity), 0) FROM cutting_bundles WHERE cutting_record_id=NEW.cutting_record_id) + NEW.quantity
     > (SELECT completed_qty FROM cutting_records WHERE id=NEW.cutting_record_id)
BEGIN
    SELECT RAISE(ABORT, 'Bundles must split a completed cutting batch');
END;
-- @statement
CREATE TRIGGER trg_cutting_bundles_no_update
BEFORE UPDATE ON cutting_bundles
BEGIN
    SELECT RAISE(ABORT, 'Bundles are immutable');
END;
-- @statement
CREATE TRIGGER trg_cutting_bundles_no_delete
BEFORE DELETE ON cutting_bundles
BEGIN
    SELECT RAISE(ABORT, 'Bundles are immutable');
END;
-- @statement
-- One row per routing operation done on a bundle. Operation name, machine and standard minutes are a snapshot of the
-- routing at scan time; pay_minor = quantity × sam_milli × minute rate ÷ 1000, rounded half up.
CREATE TABLE bundle_scans (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    bundle_id INTEGER NOT NULL REFERENCES cutting_bundles(id),
    operator_id INTEGER NOT NULL REFERENCES operators(id),
    position INTEGER NOT NULL CHECK(position BETWEEN 1 AND 200),
    operation_name TEXT NOT NULL CHECK(length(trim(operation_name)) BETWEEN 1 AND 120),
    machine TEXT NOT NULL CHECK(machine IN ('LOCKSTITCH','OVERLOCK','COVERSTITCH','FLATLOCK','BUTTONHOLE','BUTTON_SEW','BARTACK','IRON','MANUAL','OTHER')),
    sam_milli INTEGER NOT NULL CHECK(sam_milli BETWEEN 1 AND 600000),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 10000),
    rejected INTEGER NOT NULL CHECK(rejected BETWEEN 0 AND quantity),
    reject_reason TEXT CHECK(reject_reason IS NULL OR length(trim(reject_reason)) BETWEEN 1 AND 500),
    pay_minor INTEGER NOT NULL CHECK(pay_minor BETWEEN 0 AND 1000000000000000),
    line_id INTEGER REFERENCES sewing_lines(id),
    work_date TEXT NOT NULL CHECK(length(work_date)=10),
    scanned_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    scanned_by INTEGER NOT NULL REFERENCES users(id),
    UNIQUE(bundle_id, position),
    CHECK((rejected=0) = (reject_reason IS NULL))
) STRICT;
-- @statement
CREATE INDEX idx_bundle_scans_operator ON bundle_scans(operator_id, work_date);
-- @statement
CREATE INDEX idx_bundle_scans_date ON bundle_scans(work_date, line_id);
-- @statement
-- A scan always covers the whole bundle.
CREATE TRIGGER trg_bundle_scans_quantity
BEFORE INSERT ON bundle_scans
WHEN NEW.quantity <> (SELECT quantity FROM cutting_bundles WHERE id=NEW.bundle_id)
BEGIN
    SELECT RAISE(ABORT, 'A scan covers the whole bundle');
END;
-- @statement
CREATE TRIGGER trg_bundle_scans_no_update
BEFORE UPDATE ON bundle_scans
BEGIN
    SELECT RAISE(ABORT, 'Bundle scans are immutable');
END;
-- @statement
CREATE TABLE bundle_completions (
    bundle_id INTEGER PRIMARY KEY REFERENCES cutting_bundles(id),
    sewing_record_id INTEGER NOT NULL REFERENCES sewing_records(id),
    progress_id INTEGER NOT NULL UNIQUE REFERENCES sewing_progress(id),
    completed_qty INTEGER NOT NULL CHECK(completed_qty BETWEEN 0 AND 10000),
    rejected_qty INTEGER NOT NULL CHECK(rejected_qty BETWEEN 0 AND 10000),
    completed_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK(completed_qty + rejected_qty BETWEEN 1 AND 10000)
) STRICT;
-- @statement
CREATE TRIGGER trg_bundle_completions_no_update
BEFORE UPDATE ON bundle_completions
BEGIN
    SELECT RAISE(ABORT, 'Bundle completions are immutable');
END;
-- @statement
CREATE TRIGGER trg_bundle_completions_no_delete
BEFORE DELETE ON bundle_completions
BEGIN
    SELECT RAISE(ABORT, 'Bundle completions are immutable');
END;
-- @statement
-- Undo deletes a scan; the scans of a bundle whose output was posted to sewing stay.
CREATE TRIGGER trg_bundle_scans_completed
BEFORE DELETE ON bundle_scans
WHEN EXISTS (SELECT 1 FROM bundle_completions WHERE bundle_id=OLD.bundle_id)
BEGIN
    SELECT RAISE(ABORT, 'Scans of a completed bundle cannot be undone');
END;
