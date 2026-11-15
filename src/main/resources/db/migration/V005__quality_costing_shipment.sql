CREATE TABLE quality_inspections (
    id INTEGER PRIMARY KEY,
    inspection_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(inspection_number)) BETWEEN 1 AND 64),
    sewing_record_id INTEGER NOT NULL REFERENCES sewing_records(id),
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
    inspected_qty INTEGER NOT NULL CHECK(inspected_qty BETWEEN 1 AND 1000000000),
    accepted_qty INTEGER NOT NULL DEFAULT 0 CHECK(accepted_qty>=0),
    rejected_qty INTEGER NOT NULL DEFAULT 0 CHECK(rejected_qty>=0),
    status TEXT NOT NULL CHECK(status IN ('PENDING','COMPLETED')),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK(accepted_qty+rejected_qty<=inspected_qty),
    CHECK((status='COMPLETED' AND accepted_qty+rejected_qty=inspected_qty)
        OR (status='PENDING' AND accepted_qty+rejected_qty<inspected_qty))
) STRICT;
-- @statement
CREATE INDEX idx_quality_inspections_sewing ON quality_inspections(sewing_record_id,id);
-- @statement
CREATE INDEX idx_quality_inspections_production ON quality_inspections(production_order_id,id);
-- @statement
CREATE TABLE quality_decisions (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    inspection_id INTEGER NOT NULL REFERENCES quality_inspections(id),
    accepted_qty INTEGER NOT NULL CHECK(accepted_qty BETWEEN 0 AND 1000000000),
    rejected_qty INTEGER NOT NULL CHECK(rejected_qty BETWEEN 0 AND 1000000000),
    rejection_reason TEXT CHECK(rejection_reason IS NULL OR length(trim(rejection_reason)) BETWEEN 1 AND 500),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK(accepted_qty+rejected_qty BETWEEN 1 AND 1000000000),
    CHECK((rejected_qty=0 AND rejection_reason IS NULL) OR (rejected_qty>0 AND rejection_reason IS NOT NULL))
) STRICT;
-- @statement
CREATE INDEX idx_quality_decisions_inspection ON quality_decisions(inspection_id,id);
-- @statement
CREATE TABLE finished_stock (
    id INTEGER PRIMARY KEY,
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    variant_id INTEGER NOT NULL REFERENCES product_variants(id),
    warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
    approved_qty INTEGER NOT NULL DEFAULT 0 CHECK(approved_qty BETWEEN 0 AND 1000000000),
    shipped_qty INTEGER NOT NULL DEFAULT 0 CHECK(shipped_qty BETWEEN 0 AND approved_qty),
    UNIQUE(production_order_id,warehouse_id)
) STRICT;
-- @statement
CREATE INDEX idx_finished_stock_variant_warehouse ON finished_stock(variant_id,warehouse_id);
-- @statement
CREATE TABLE finished_goods_movements (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    finished_stock_id INTEGER NOT NULL REFERENCES finished_stock(id),
    kind TEXT NOT NULL CHECK(kind IN ('APPROVAL','SHIPMENT')),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
    quantity_delta INTEGER NOT NULL,
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((kind='APPROVAL' AND quantity_delta=quantity) OR (kind='SHIPMENT' AND quantity_delta=-quantity))
) STRICT;
-- @statement
CREATE INDEX idx_finished_goods_movements_stock ON finished_goods_movements(finished_stock_id,id);
-- @statement
CREATE TABLE shipments (
    id INTEGER PRIMARY KEY,
    shipment_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(shipment_number)) BETWEEN 1 AND 64),
    order_id INTEGER NOT NULL REFERENCES customer_orders(id),
    status TEXT NOT NULL CHECK(status IN ('DRAFT','POSTED','CANCELLED')),
    operation_key TEXT UNIQUE CHECK(operation_key IS NULL OR length(trim(operation_key)) BETWEEN 1 AND 128),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    posted_at TEXT,
    CHECK((status='POSTED' AND operation_key IS NOT NULL AND posted_at IS NOT NULL)
        OR (status IN ('DRAFT','CANCELLED') AND operation_key IS NULL AND posted_at IS NULL))
) STRICT;
-- @statement
CREATE INDEX idx_shipments_order_status ON shipments(order_id,status,id);
-- @statement
CREATE TABLE shipment_items (
    id INTEGER PRIMARY KEY,
    shipment_id INTEGER NOT NULL REFERENCES shipments(id),
    finished_stock_id INTEGER NOT NULL REFERENCES finished_stock(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
    UNIQUE(shipment_id,finished_stock_id)
) STRICT;
-- @statement
CREATE INDEX idx_shipment_items_stock ON shipment_items(finished_stock_id);
-- @statement
CREATE TABLE cost_estimates (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    production_order_id INTEGER NOT NULL UNIQUE REFERENCES production_orders(id),
    material_total_minor INTEGER NOT NULL CHECK(material_total_minor BETWEEN 0 AND 1000000000000000),
    operation_total_minor INTEGER NOT NULL CHECK(operation_total_minor BETWEEN 0 AND 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK(material_total_minor+operation_total_minor<=1000000000000000)
) STRICT;
-- @statement
CREATE TABLE cost_estimate_materials (
    estimate_id INTEGER NOT NULL REFERENCES cost_estimates(id),
    material_id INTEGER NOT NULL REFERENCES materials(id),
    quantity INTEGER NOT NULL CHECK(quantity>0),
    unit_cost_minor INTEGER NOT NULL CHECK(unit_cost_minor BETWEEN 0 AND 1000000000000000),
    total_minor INTEGER NOT NULL CHECK(total_minor BETWEEN 0 AND 1000000000000000),
    PRIMARY KEY(estimate_id,material_id)
) STRICT;
-- @statement
CREATE INDEX idx_cost_estimate_materials_material ON cost_estimate_materials(material_id);
-- @statement
CREATE TABLE material_cost_postings (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    production_order_id INTEGER NOT NULL UNIQUE REFERENCES production_orders(id),
    total_minor INTEGER NOT NULL CHECK(total_minor BETWEEN 0 AND 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE TABLE material_cost_lines (
    posting_id INTEGER NOT NULL REFERENCES material_cost_postings(id),
    material_id INTEGER NOT NULL REFERENCES materials(id),
    gross_qty INTEGER NOT NULL CHECK(gross_qty>0),
    unit_cost_minor INTEGER NOT NULL CHECK(unit_cost_minor BETWEEN 0 AND 1000000000000000),
    total_minor INTEGER NOT NULL CHECK(total_minor BETWEEN 0 AND 1000000000000000),
    PRIMARY KEY(posting_id,material_id)
) STRICT;
-- @statement
CREATE INDEX idx_material_cost_lines_material ON material_cost_lines(material_id);
-- @statement
CREATE TABLE operation_costs (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    description TEXT NOT NULL CHECK(length(trim(description)) BETWEEN 1 AND 200),
    amount_minor INTEGER NOT NULL CHECK(amount_minor BETWEEN 0 AND 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_operation_costs_production ON operation_costs(production_order_id,id);
-- @statement
CREATE TRIGGER trg_quality_inspection_lineage
BEFORE INSERT ON quality_inspections
WHEN NOT EXISTS (SELECT 1 FROM sewing_records s WHERE s.id=NEW.sewing_record_id
    AND s.production_order_id=NEW.production_order_id)
BEGIN
    SELECT RAISE(ABORT, 'Inspection must reference sewing from its production');
END;
-- @statement
CREATE TRIGGER trg_finished_stock_variant
BEFORE INSERT ON finished_stock
WHEN NOT EXISTS (SELECT 1 FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id
    WHERE p.id=NEW.production_order_id AND l.variant_id=NEW.variant_id)
BEGIN
    SELECT RAISE(ABORT, 'Finished stock variant must match production');
END;
-- @statement
CREATE TRIGGER trg_shipment_item_order
BEFORE INSERT ON shipment_items
WHEN NOT EXISTS (SELECT 1 FROM shipments s JOIN finished_stock f ON f.id=NEW.finished_stock_id
    JOIN production_orders p ON p.id=f.production_order_id JOIN order_lines l ON l.id=p.order_line_id
    WHERE s.id=NEW.shipment_id AND l.order_id=s.order_id)
BEGIN
    SELECT RAISE(ABORT, 'Shipment stock must belong to its customer order');
END;
-- @statement
CREATE TRIGGER trg_quality_decisions_no_update BEFORE UPDATE ON quality_decisions
BEGIN SELECT RAISE(ABORT, 'Quality decisions are immutable'); END;
-- @statement
CREATE TRIGGER trg_quality_decisions_no_delete BEFORE DELETE ON quality_decisions
BEGIN SELECT RAISE(ABORT, 'Quality decisions are immutable'); END;
-- @statement
CREATE TRIGGER trg_finished_movements_no_update BEFORE UPDATE ON finished_goods_movements
BEGIN SELECT RAISE(ABORT, 'Finished goods movements are immutable'); END;
-- @statement
CREATE TRIGGER trg_finished_movements_no_delete BEFORE DELETE ON finished_goods_movements
BEGIN SELECT RAISE(ABORT, 'Finished goods movements are immutable'); END;
-- @statement
CREATE TRIGGER trg_cost_estimates_no_update BEFORE UPDATE ON cost_estimates
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_cost_estimates_no_delete BEFORE DELETE ON cost_estimates
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_cost_estimate_materials_no_update BEFORE UPDATE ON cost_estimate_materials
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_cost_estimate_materials_no_delete BEFORE DELETE ON cost_estimate_materials
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_material_cost_postings_no_update BEFORE UPDATE ON material_cost_postings
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_material_cost_postings_no_delete BEFORE DELETE ON material_cost_postings
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_material_cost_lines_no_update BEFORE UPDATE ON material_cost_lines
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_material_cost_lines_no_delete BEFORE DELETE ON material_cost_lines
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_operation_costs_no_update BEFORE UPDATE ON operation_costs
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
-- @statement
CREATE TRIGGER trg_operation_costs_no_delete BEFORE DELETE ON operation_costs
BEGIN SELECT RAISE(ABORT, 'Cost records are immutable'); END;
