CREATE TABLE currencies (
 code TEXT PRIMARY KEY CHECK(length(code)=3 AND code=upper(code)),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 80),
 symbol TEXT NOT NULL CHECK(length(trim(symbol)) BETWEEN 1 AND 8)
) STRICT;
-- @statement
INSERT INTO currencies(code,name,symbol) VALUES ('TRY','Turkish lira','₺'),('USD','US dollar','$'),('EUR','Euro','€'),('GBP','Pound sterling','£');
-- @statement
CREATE TABLE exchange_rates (
 currency TEXT NOT NULL REFERENCES currencies(code) CHECK(currency<>'TRY'),
 rate_date TEXT NOT NULL CHECK(length(rate_date)=10),
 rate_micros INTEGER NOT NULL CHECK(rate_micros BETWEEN 1 AND 1000000000000),
 PRIMARY KEY(currency,rate_date)
) STRICT;
-- @statement
CREATE TABLE material_costs (
 material_id INTEGER PRIMARY KEY REFERENCES materials(id),
 unit_cost_minor INTEGER NOT NULL CHECK(unit_cost_minor BETWEEN 0 AND 1000000000000000),
 source TEXT NOT NULL CHECK(source IN ('MANUAL','PURCHASE')),
 reference TEXT CHECK(reference IS NULL OR length(trim(reference)) BETWEEN 1 AND 128),
 updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE TABLE purchase_order_terms (
 purchase_order_id INTEGER PRIMARY KEY REFERENCES purchase_orders(id),
 currency TEXT NOT NULL REFERENCES currencies(code),
 rate_micros INTEGER CHECK(rate_micros IS NULL OR rate_micros BETWEEN 1 AND 1000000000000)
) STRICT;
-- @statement
CREATE TABLE purchase_line_prices (
 purchase_order_line_id INTEGER PRIMARY KEY REFERENCES purchase_order_lines(id),
 unit_price_minor INTEGER NOT NULL CHECK(unit_price_minor BETWEEN 0 AND 1000000000000000)
) STRICT;
-- @statement
CREATE TABLE product_pricing (
 product_id INTEGER PRIMARY KEY REFERENCES products(id),
 currency TEXT NOT NULL REFERENCES currencies(code),
 labour_cost_minor INTEGER NOT NULL DEFAULT 0 CHECK(labour_cost_minor BETWEEN 0 AND 1000000000000000),
 overhead_bp INTEGER NOT NULL DEFAULT 0 CHECK(overhead_bp BETWEEN 0 AND 10000),
 target_margin_bp INTEGER CHECK(target_margin_bp IS NULL OR target_margin_bp BETWEEN 0 AND 9500)
) STRICT;
-- @statement
CREATE TABLE product_price_tiers (
 product_id INTEGER NOT NULL REFERENCES product_pricing(product_id),
 min_quantity INTEGER NOT NULL CHECK(min_quantity BETWEEN 1 AND 1000000000),
 unit_price_minor INTEGER NOT NULL CHECK(unit_price_minor BETWEEN 0 AND 1000000000000000),
 PRIMARY KEY(product_id,min_quantity)
) STRICT;
-- @statement
CREATE TABLE order_line_prices (
 order_line_id INTEGER PRIMARY KEY REFERENCES order_lines(id),
 currency TEXT NOT NULL REFERENCES currencies(code),
 unit_price_minor INTEGER NOT NULL CHECK(unit_price_minor BETWEEN 0 AND 1000000000000000),
 rate_micros INTEGER CHECK(rate_micros IS NULL OR rate_micros BETWEEN 1 AND 1000000000000),
 unit_cost_minor INTEGER CHECK(unit_cost_minor IS NULL OR unit_cost_minor BETWEEN 0 AND 1000000000000000)
) STRICT;
-- @statement
CREATE TABLE warehouse_owners (
 warehouse_id INTEGER PRIMARY KEY REFERENCES warehouses(id),
 customer_id INTEGER NOT NULL REFERENCES customers(id)
) STRICT;
-- @statement
CREATE INDEX idx_warehouse_owners_customer ON warehouse_owners(customer_id);
-- @statement
CREATE TABLE material_colors (
 material_id INTEGER PRIMARY KEY REFERENCES materials(id),
 color_id INTEGER NOT NULL REFERENCES colors(id)
) STRICT;
-- @statement
CREATE INDEX idx_material_colors_color ON material_colors(color_id);
