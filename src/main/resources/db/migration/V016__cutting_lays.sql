CREATE TABLE cutting_lays (
 id INTEGER PRIMARY KEY,
 lay_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(lay_number)) BETWEEN 1 AND 64),
 order_id INTEGER NOT NULL REFERENCES customer_orders(id),
 product_id INTEGER NOT NULL REFERENCES products(id),
 colour TEXT NOT NULL CHECK(length(trim(colour)) BETWEEN 1 AND 100),
 fabric_material_id INTEGER REFERENCES materials(id),
 marker_length_mm INTEGER NOT NULL CHECK(marker_length_mm BETWEEN 100 AND 100000),
 plies INTEGER NOT NULL CHECK(plies BETWEEN 1 AND 500),
 end_allowance_mm INTEGER NOT NULL CHECK(end_allowance_mm BETWEEN 0 AND 2000),
 allowance_bp INTEGER NOT NULL CHECK(allowance_bp BETWEEN 0 AND 3000),
 created_by INTEGER NOT NULL REFERENCES users(id),
 created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_cutting_lays_order ON cutting_lays(order_id,product_id);
-- @statement
CREATE TABLE cutting_lay_sizes (
 lay_id INTEGER NOT NULL REFERENCES cutting_lays(id),
 cutting_record_id INTEGER NOT NULL UNIQUE REFERENCES cutting_records(id),
 ratio INTEGER NOT NULL CHECK(ratio BETWEEN 1 AND 50),
 PRIMARY KEY(lay_id,cutting_record_id)
) STRICT;
-- @statement
CREATE TABLE cutting_completions (
 cutting_record_id INTEGER PRIMARY KEY REFERENCES cutting_records(id),
 completed_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
