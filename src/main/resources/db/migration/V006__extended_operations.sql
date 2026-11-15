CREATE TABLE product_collections (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL UNIQUE CHECK(length(code) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(name) BETWEEN 1 AND 200),
 season TEXT NOT NULL CHECK(length(season) BETWEEN 1 AND 100)
);
-- @statement
CREATE TABLE garment_models (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL UNIQUE CHECK(length(code) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(name) BETWEEN 1 AND 200),
 collection_id INTEGER REFERENCES product_collections(id),
 product_id INTEGER REFERENCES products(id),
 technical_notes TEXT NOT NULL DEFAULT '' CHECK(length(technical_notes)<=4000)
);
-- @statement
CREATE INDEX idx_models_collection ON garment_models(collection_id);
-- @statement
CREATE INDEX idx_models_product ON garment_models(product_id);
-- @statement
CREATE TABLE warehouse_transfers (
 id INTEGER PRIMARY KEY,
 transfer_number TEXT NOT NULL UNIQUE CHECK(length(trim(transfer_number)) BETWEEN 1 AND 64),
 source_lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
 destination_warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
 quantity INTEGER NOT NULL CHECK(quantity > 0 AND quantity <= 1000000000000),
 status TEXT NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','IN_TRANSIT','RECEIVED')),
 destination_lot_id INTEGER REFERENCES stock_lots(id),
 created_by INTEGER NOT NULL REFERENCES users(id),
 dispatched_by INTEGER REFERENCES users(id),
 received_by INTEGER REFERENCES users(id),
 dispatched_at TEXT,
 received_at TEXT,
 CHECK((status='DRAFT' AND dispatched_by IS NULL AND dispatched_at IS NULL AND received_by IS NULL AND received_at IS NULL AND destination_lot_id IS NULL)
 OR (status='IN_TRANSIT' AND dispatched_by IS NOT NULL AND dispatched_at IS NOT NULL AND received_by IS NULL AND received_at IS NULL AND destination_lot_id IS NULL)
 OR (status='RECEIVED' AND dispatched_by IS NOT NULL AND dispatched_at IS NOT NULL AND received_by IS NOT NULL AND received_at IS NOT NULL AND destination_lot_id IS NOT NULL))
) STRICT;
-- @statement
CREATE INDEX idx_warehouse_transfers_source ON warehouse_transfers(source_lot_id);
-- @statement
CREATE INDEX idx_warehouse_transfers_destination ON warehouse_transfers(destination_warehouse_id,status);
-- @statement
CREATE TABLE order_schedule (order_id INTEGER PRIMARY KEY REFERENCES customer_orders(id), due_date TEXT NOT NULL CHECK(length(due_date)=10)) STRICT;
-- @statement
CREATE TABLE shipment_delivery (shipment_id INTEGER PRIMARY KEY REFERENCES shipments(id), receiver TEXT NOT NULL CHECK(length(trim(receiver)) BETWEEN 1 AND 200), address TEXT NOT NULL CHECK(length(trim(address)) BETWEEN 1 AND 1000), planned_dispatch TEXT NOT NULL CHECK(length(planned_dispatch)=10), delivered_at TEXT) STRICT;
-- @statement
CREATE TABLE operational_audit (id INTEGER PRIMARY KEY, order_id INTEGER NOT NULL REFERENCES customer_orders(id), shipment_id INTEGER REFERENCES shipments(id), event TEXT NOT NULL, detail TEXT NOT NULL, actor_id INTEGER NOT NULL REFERENCES users(id), occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))) STRICT;
-- @statement
CREATE INDEX idx_operational_audit_order ON operational_audit(order_id,id);
-- @statement
CREATE INDEX idx_order_schedule_due ON order_schedule(due_date,order_id);
