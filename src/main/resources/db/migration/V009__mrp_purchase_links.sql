CREATE TABLE mrp_purchase_orders (
    purchase_order_id INTEGER PRIMARY KEY REFERENCES purchase_orders(id),
    customer_order_id INTEGER NOT NULL REFERENCES customer_orders(id),
    warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_mrp_purchase_orders_customer_order ON mrp_purchase_orders(customer_order_id,purchase_order_id);
-- @statement
CREATE INDEX idx_mrp_purchase_orders_warehouse ON mrp_purchase_orders(warehouse_id,purchase_order_id);
-- @statement
CREATE TRIGGER trg_mrp_purchase_orders_no_update
BEFORE UPDATE ON mrp_purchase_orders
BEGIN
    SELECT RAISE(ABORT, 'MRP purchase order link is immutable');
END;
-- @statement
CREATE TRIGGER trg_mrp_purchase_orders_no_delete
BEFORE DELETE ON mrp_purchase_orders
BEGIN
    SELECT RAISE(ABORT, 'MRP purchase order link is immutable');
END;
