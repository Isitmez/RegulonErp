CREATE TABLE customer_returns (
 id INTEGER PRIMARY KEY,
 return_number TEXT NOT NULL UNIQUE CHECK(length(return_number) BETWEEN 1 AND 64),
 shipment_item_id INTEGER NOT NULL REFERENCES shipment_items(id),
 quantity INTEGER NOT NULL CHECK(quantity > 0),
 reason TEXT NOT NULL CHECK(length(reason) BETWEEN 1 AND 1000),
 status TEXT NOT NULL CHECK(status IN ('RECEIVED','REWORK','RESOLVED','SCRAPPED')),
 resolution_notes TEXT NOT NULL DEFAULT '' CHECK(length(resolution_notes)<=2000)
);
-- @statement
CREATE INDEX idx_returns_shipment_item ON customer_returns(shipment_item_id);
-- @statement
CREATE TRIGGER return_quantity_guard BEFORE INSERT ON customer_returns
BEGIN
 SELECT CASE WHEN NOT EXISTS (SELECT 1 FROM shipment_items i JOIN shipments s ON s.id=i.shipment_id WHERE i.id=NEW.shipment_item_id AND s.status='POSTED' AND NEW.quantity<=i.quantity-COALESCE((SELECT SUM(r.quantity) FROM customer_returns r WHERE r.shipment_item_id=i.id),0)) THEN RAISE(ABORT,'invalid return quantity') END;
END;

-- @statement
CREATE TABLE subcontract_jobs (
 id INTEGER PRIMARY KEY,
 job_number TEXT NOT NULL UNIQUE CHECK(length(trim(job_number)) BETWEEN 1 AND 64),
 production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
 supplier_id INTEGER NOT NULL REFERENCES suppliers(id),
 quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
 due_date TEXT NOT NULL CHECK(length(due_date)=10),
 agreed_cost_minor INTEGER NOT NULL CHECK(agreed_cost_minor BETWEEN 0 AND 1000000000000),
 accepted_quantity INTEGER NOT NULL DEFAULT 0 CHECK(accepted_quantity>=0),
 rejected_quantity INTEGER NOT NULL DEFAULT 0 CHECK(rejected_quantity>=0),
 status TEXT NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','SENT','RECEIVED')),
 created_by INTEGER NOT NULL REFERENCES users(id),
 sent_by INTEGER REFERENCES users(id),
 sent_at TEXT,
 CHECK(accepted_quantity+rejected_quantity<=quantity),
 CHECK((status='DRAFT' AND sent_by IS NULL AND sent_at IS NULL AND accepted_quantity+rejected_quantity=0)
 OR (status='SENT' AND sent_by IS NOT NULL AND sent_at IS NOT NULL AND accepted_quantity+rejected_quantity<quantity)
 OR (status='RECEIVED' AND sent_by IS NOT NULL AND sent_at IS NOT NULL AND accepted_quantity+rejected_quantity=quantity))
) STRICT;
-- @statement
CREATE TABLE subcontract_receipts (
 id INTEGER PRIMARY KEY,
 operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
 job_id INTEGER NOT NULL REFERENCES subcontract_jobs(id),
 accepted_quantity INTEGER NOT NULL CHECK(accepted_quantity>=0),
 rejected_quantity INTEGER NOT NULL CHECK(rejected_quantity>=0),
 actor_id INTEGER NOT NULL REFERENCES users(id),
 occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
 CHECK(accepted_quantity+rejected_quantity BETWEEN 1 AND 1000000000)
) STRICT;
-- @statement
CREATE INDEX idx_subcontract_production ON subcontract_jobs(production_order_id);
-- @statement
CREATE INDEX idx_subcontract_receipts_job ON subcontract_receipts(job_id);