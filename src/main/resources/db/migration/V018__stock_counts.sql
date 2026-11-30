CREATE TABLE material_stock_levels (
 material_id INTEGER PRIMARY KEY REFERENCES materials(id),
 min_qty INTEGER NOT NULL CHECK(min_qty BETWEEN 1 AND 1000000000000)
) STRICT;
-- @statement
CREATE TABLE stock_counts (
 id INTEGER PRIMARY KEY,
 count_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(count_number)) BETWEEN 1 AND 64),
 warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
 status TEXT NOT NULL CHECK(status IN ('DRAFT','POSTED','CANCELLED')),
 note TEXT CHECK(note IS NULL OR length(trim(note)) BETWEEN 1 AND 500),
 created_by INTEGER NOT NULL REFERENCES users(id),
 created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
 posted_by INTEGER REFERENCES users(id),
 posted_at TEXT,
 CHECK((status='POSTED' AND posted_by IS NOT NULL AND posted_at IS NOT NULL) OR (status<>'POSTED' AND posted_by IS NULL AND posted_at IS NULL))
) STRICT;
-- @statement
CREATE UNIQUE INDEX idx_stock_counts_open ON stock_counts(warehouse_id) WHERE status='DRAFT';
-- @statement
CREATE TABLE stock_count_lines (
 count_id INTEGER NOT NULL REFERENCES stock_counts(id),
 lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
 expected_qty INTEGER NOT NULL CHECK(expected_qty BETWEEN 0 AND 1000000000000),
 counted_qty INTEGER CHECK(counted_qty IS NULL OR counted_qty BETWEEN 0 AND 1000000000000),
 PRIMARY KEY(count_id,lot_id)
) STRICT;
