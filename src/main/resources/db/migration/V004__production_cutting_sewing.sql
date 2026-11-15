CREATE TABLE production_orders (
    id INTEGER PRIMARY KEY,
    production_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(production_number)) BETWEEN 1 AND 64),
    order_line_id INTEGER NOT NULL REFERENCES order_lines(id),
    bom_version_id INTEGER NOT NULL REFERENCES bom_versions(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
    planned_start TEXT NOT NULL CHECK(length(planned_start)=10),
    planned_end TEXT NOT NULL CHECK(length(planned_end)=10 AND planned_end>=planned_start),
    status TEXT NOT NULL CHECK(status IN ('PLANNED','MATERIAL_PREPARATION','CUTTING','SEWING','QUALITY_CONTROL','CANCELLED')),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_production_orders_order_line_status ON production_orders(order_line_id,status,id);
-- @statement
CREATE INDEX idx_production_orders_bom ON production_orders(bom_version_id);
-- @statement
CREATE TABLE production_materials (
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    material_id INTEGER NOT NULL REFERENCES materials(id),
    quantity_per_unit INTEGER NOT NULL CHECK(quantity_per_unit BETWEEN 1 AND 1000000000000),
    PRIMARY KEY(production_order_id,material_id)
) STRICT;
-- @statement
CREATE INDEX idx_production_materials_material ON production_materials(material_id);
-- @statement
CREATE TABLE production_history (
    id INTEGER PRIMARY KEY,
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    from_status TEXT,
    to_status TEXT NOT NULL,
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_production_history_order ON production_history(production_order_id,id);
-- @statement
CREATE TABLE cutting_records (
    id INTEGER PRIMARY KEY,
    cutting_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(cutting_number)) BETWEEN 1 AND 64),
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    planned_qty INTEGER NOT NULL CHECK(planned_qty BETWEEN 1 AND 1000000000),
    completed_qty INTEGER NOT NULL DEFAULT 0 CHECK(completed_qty BETWEEN 0 AND planned_qty),
    status TEXT NOT NULL CHECK(status IN ('PLANNED','COMPLETED','CANCELLED')),
    operation_key TEXT UNIQUE CHECK(operation_key IS NULL OR length(trim(operation_key)) BETWEEN 1 AND 128),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((status='COMPLETED' AND completed_qty=planned_qty AND operation_key IS NOT NULL)
       OR (status IN ('PLANNED','CANCELLED') AND completed_qty=0 AND operation_key IS NULL))
) STRICT;
-- @statement
CREATE INDEX idx_cutting_records_production ON cutting_records(production_order_id,status,id);
-- @statement
CREATE TABLE cutting_allocations (
    id INTEGER PRIMARY KEY,
    cutting_record_id INTEGER NOT NULL REFERENCES cutting_records(id),
    lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
    reservation_id INTEGER NOT NULL UNIQUE REFERENCES stock_reservations(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000000),
    UNIQUE(cutting_record_id,lot_id)
) STRICT;
-- @statement
CREATE INDEX idx_cutting_allocations_lot ON cutting_allocations(lot_id);
-- @statement
CREATE TABLE cutting_consumptions (
    id INTEGER PRIMARY KEY,
    cutting_record_id INTEGER NOT NULL REFERENCES cutting_records(id),
    allocation_id INTEGER NOT NULL UNIQUE REFERENCES cutting_allocations(id),
    gross_qty INTEGER NOT NULL CHECK(gross_qty BETWEEN 0 AND 1000000000000),
    waste_qty INTEGER NOT NULL CHECK(waste_qty BETWEEN 0 AND gross_qty)
) STRICT;
-- @statement
CREATE INDEX idx_cutting_consumptions_cutting ON cutting_consumptions(cutting_record_id,id);
-- @statement
CREATE TABLE sewing_records (
    id INTEGER PRIMARY KEY,
    sewing_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(sewing_number)) BETWEEN 1 AND 64),
    production_order_id INTEGER NOT NULL REFERENCES production_orders(id),
    cutting_record_id INTEGER NOT NULL REFERENCES cutting_records(id),
    received_qty INTEGER NOT NULL CHECK(received_qty BETWEEN 1 AND 1000000000),
    completed_qty INTEGER NOT NULL DEFAULT 0 CHECK(completed_qty>=0),
    rejected_qty INTEGER NOT NULL DEFAULT 0 CHECK(rejected_qty>=0),
    status TEXT NOT NULL CHECK(status IN ('IN_PROGRESS','COMPLETED')),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK(completed_qty+rejected_qty<=received_qty),
    CHECK((status='COMPLETED' AND completed_qty+rejected_qty=received_qty)
       OR (status='IN_PROGRESS' AND completed_qty+rejected_qty<received_qty))
) STRICT;
-- @statement
CREATE INDEX idx_sewing_records_cutting ON sewing_records(cutting_record_id,id);
-- @statement
CREATE INDEX idx_sewing_records_production ON sewing_records(production_order_id,id);
-- @statement
CREATE TABLE sewing_progress (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    sewing_record_id INTEGER NOT NULL REFERENCES sewing_records(id),
    completed_qty INTEGER NOT NULL CHECK(completed_qty BETWEEN 0 AND 1000000000),
    rejected_qty INTEGER NOT NULL CHECK(rejected_qty BETWEEN 0 AND 1000000000),
    rejection_reason TEXT CHECK(rejection_reason IS NULL OR length(trim(rejection_reason)) BETWEEN 1 AND 500),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK(completed_qty+rejected_qty BETWEEN 1 AND 1000000000),
    CHECK((rejected_qty=0 AND rejection_reason IS NULL) OR (rejected_qty>0 AND rejection_reason IS NOT NULL))
) STRICT;
-- @statement
CREATE INDEX idx_sewing_progress_record ON sewing_progress(sewing_record_id,id);
-- @statement
CREATE TRIGGER trg_production_variant_matches_bom
BEFORE INSERT ON production_orders
WHEN NOT EXISTS (
    SELECT 1 FROM order_lines l JOIN bom_versions b ON b.variant_id=l.variant_id
    WHERE l.id=NEW.order_line_id AND b.id=NEW.bom_version_id)
BEGIN
    SELECT RAISE(ABORT, 'Production order variant does not match BOM');
END;
-- @statement
CREATE TRIGGER trg_production_identity_immutable
BEFORE UPDATE OF order_line_id,bom_version_id,quantity ON production_orders
WHEN NEW.order_line_id<>OLD.order_line_id OR NEW.bom_version_id<>OLD.bom_version_id OR NEW.quantity<>OLD.quantity
BEGIN
    SELECT RAISE(ABORT, 'Production quantity and BOM association are immutable');
END;
-- @statement
CREATE TRIGGER trg_production_materials_no_update
BEFORE UPDATE ON production_materials
BEGIN
    SELECT RAISE(ABORT, 'Production material snapshot is immutable');
END;
-- @statement
CREATE TRIGGER trg_production_materials_no_delete
BEFORE DELETE ON production_materials
BEGIN
    SELECT RAISE(ABORT, 'Production material snapshot is immutable');
END;
-- @statement
CREATE TRIGGER trg_cutting_allocation_relationships
BEFORE INSERT ON cutting_allocations
WHEN NOT EXISTS (
    SELECT 1 FROM cutting_records c
    JOIN production_materials pm ON pm.production_order_id=c.production_order_id
    JOIN stock_lots l ON l.material_id=pm.material_id
    JOIN stock_reservations r ON r.lot_id=l.id
    WHERE c.id=NEW.cutting_record_id AND l.id=NEW.lot_id AND r.id=NEW.reservation_id
        AND r.quantity=NEW.quantity AND r.remaining_qty=NEW.quantity AND r.status='ACTIVE')
BEGIN
    SELECT RAISE(ABORT, 'Cutting allocation does not match material or reservation');
END;
-- @statement
CREATE TRIGGER trg_cutting_consumption_allocation
BEFORE INSERT ON cutting_consumptions
WHEN NOT EXISTS (
    SELECT 1 FROM cutting_allocations a WHERE a.id=NEW.allocation_id
        AND a.cutting_record_id=NEW.cutting_record_id AND NEW.gross_qty<=a.quantity)
BEGIN
    SELECT RAISE(ABORT, 'Cutting consumption does not match allocation');
END;
-- @statement
CREATE TRIGGER trg_sewing_record_lineage
BEFORE INSERT ON sewing_records
WHEN NOT EXISTS (
    SELECT 1 FROM cutting_records c WHERE c.id=NEW.cutting_record_id
        AND c.production_order_id=NEW.production_order_id AND c.status='COMPLETED')
BEGIN
    SELECT RAISE(ABORT, 'Sewing requires completed cutting from the same production');
END;
-- @statement
CREATE TRIGGER trg_sewing_progress_no_update
BEFORE UPDATE ON sewing_progress
BEGIN
    SELECT RAISE(ABORT, 'Sewing progress is immutable');
END;
-- @statement
CREATE TRIGGER trg_sewing_progress_no_delete
BEFORE DELETE ON sewing_progress
BEGIN
    SELECT RAISE(ABORT, 'Sewing progress is immutable');
END;
