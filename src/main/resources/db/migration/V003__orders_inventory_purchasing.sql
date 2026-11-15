CREATE TABLE customer_orders (
    id INTEGER PRIMARY KEY,
    order_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(order_number)) BETWEEN 1 AND 64),
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    status TEXT NOT NULL CHECK(status IN ('DRAFT','CONFIRMED','IN_PRODUCTION','PARTIALLY_FULFILLED','FULFILLED','CANCELLED')),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_customer_orders_customer_status ON customer_orders(customer_id,status,id);
-- @statement
CREATE TABLE order_lines (
    id INTEGER PRIMARY KEY,
    order_id INTEGER NOT NULL REFERENCES customer_orders(id),
    variant_id INTEGER NOT NULL REFERENCES product_variants(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
    UNIQUE(order_id,variant_id)
) STRICT;
-- @statement
CREATE INDEX idx_order_lines_variant ON order_lines(variant_id);
-- @statement
CREATE TABLE order_history (
    id INTEGER PRIMARY KEY,
    order_id INTEGER NOT NULL REFERENCES customer_orders(id),
    from_status TEXT CHECK(from_status IS NULL OR from_status IN ('DRAFT','CONFIRMED','IN_PRODUCTION','PARTIALLY_FULFILLED','FULFILLED','CANCELLED')),
    to_status TEXT NOT NULL CHECK(to_status IN ('DRAFT','CONFIRMED','IN_PRODUCTION','PARTIALLY_FULFILLED','FULFILLED','CANCELLED')),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_order_history_order ON order_history(order_id,id);
-- @statement
CREATE TABLE bom_versions (
    id INTEGER PRIMARY KEY,
    variant_id INTEGER NOT NULL REFERENCES product_variants(id),
    version TEXT NOT NULL CHECK(length(trim(version)) BETWEEN 1 AND 64),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    UNIQUE(variant_id,version)
) STRICT;
-- @statement
CREATE TABLE bom_components (
    bom_version_id INTEGER NOT NULL REFERENCES bom_versions(id),
    material_id INTEGER NOT NULL REFERENCES materials(id),
    quantity_per_unit INTEGER NOT NULL CHECK(quantity_per_unit BETWEEN 1 AND 1000000000000),
    PRIMARY KEY(bom_version_id,material_id)
) STRICT;
-- @statement
CREATE INDEX idx_bom_components_material ON bom_components(material_id);
-- @statement
CREATE TABLE stock_lots (
    id INTEGER PRIMARY KEY,
    material_id INTEGER NOT NULL REFERENCES materials(id),
    warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
    lot_code TEXT NOT NULL CHECK(length(trim(lot_code)) BETWEEN 1 AND 128),
    roll_code TEXT NOT NULL DEFAULT '' CHECK(length(roll_code) <= 128),
    physical_qty INTEGER NOT NULL DEFAULT 0 CHECK(physical_qty BETWEEN 0 AND 1000000000000),
    reserved_qty INTEGER NOT NULL DEFAULT 0 CHECK(reserved_qty >= 0 AND reserved_qty <= physical_qty),
    UNIQUE(material_id,warehouse_id,lot_code,roll_code),
    UNIQUE(id,material_id,warehouse_id)
) STRICT;
-- @statement
CREATE INDEX idx_stock_lots_warehouse_material ON stock_lots(warehouse_id,material_id);
-- @statement
CREATE TABLE stock_reservations (
    id INTEGER PRIMARY KEY,
    reference TEXT NOT NULL CHECK(length(trim(reference)) BETWEEN 1 AND 128),
    lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000000),
    remaining_qty INTEGER NOT NULL CHECK(remaining_qty BETWEEN 0 AND quantity),
    status TEXT NOT NULL CHECK(status IN ('ACTIVE','RELEASED','CONSUMED')),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    UNIQUE(reference,lot_id),
    CHECK((remaining_qty > 0 AND status='ACTIVE') OR (remaining_qty=0 AND status IN ('RELEASED','CONSUMED')))
) STRICT;
-- @statement
CREATE INDEX idx_stock_reservations_lot_status ON stock_reservations(lot_id,status);
-- @statement
CREATE TABLE stock_movements (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 200),
    lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
    kind TEXT NOT NULL CHECK(kind IN ('RECEIPT','CONSUMPTION','RESERVE','RELEASE','RESERVATION_CONSUMPTION')),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000000),
    physical_delta INTEGER NOT NULL,
    reserved_delta INTEGER NOT NULL,
    reservation_id INTEGER REFERENCES stock_reservations(id),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((kind='RECEIPT' AND physical_delta=quantity AND reserved_delta=0 AND reservation_id IS NULL)
       OR (kind='CONSUMPTION' AND physical_delta=-quantity AND reserved_delta=0 AND reservation_id IS NULL)
       OR (kind='RESERVE' AND physical_delta=0 AND reserved_delta=quantity AND reservation_id IS NOT NULL)
       OR (kind='RELEASE' AND physical_delta=0 AND reserved_delta=-quantity AND reservation_id IS NOT NULL)
       OR (kind='RESERVATION_CONSUMPTION' AND physical_delta=-quantity AND reserved_delta=-quantity AND reservation_id IS NOT NULL))
) STRICT;
-- @statement
CREATE INDEX idx_stock_movements_lot ON stock_movements(lot_id,id);
-- @statement
CREATE INDEX idx_stock_movements_reservation ON stock_movements(reservation_id,id);
-- @statement
CREATE TABLE purchase_orders (
    id INTEGER PRIMARY KEY,
    order_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(order_number)) BETWEEN 1 AND 64),
    supplier_id INTEGER NOT NULL REFERENCES suppliers(id),
    status TEXT NOT NULL CHECK(status IN ('DRAFT','ORDERED','PARTIALLY_RECEIVED','RECEIVED','CANCELLED')),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_purchase_orders_supplier_status ON purchase_orders(supplier_id,status,id);
-- @statement
CREATE TABLE purchase_order_lines (
    id INTEGER PRIMARY KEY,
    purchase_order_id INTEGER NOT NULL REFERENCES purchase_orders(id),
    material_id INTEGER NOT NULL REFERENCES materials(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000000),
    received_qty INTEGER NOT NULL DEFAULT 0 CHECK(received_qty BETWEEN 0 AND quantity),
    UNIQUE(purchase_order_id,material_id)
) STRICT;
-- @statement
CREATE INDEX idx_purchase_order_lines_material ON purchase_order_lines(material_id);
-- @statement
CREATE TABLE goods_receipts (
    id INTEGER PRIMARY KEY,
    receipt_key TEXT NOT NULL UNIQUE CHECK(length(trim(receipt_key)) BETWEEN 1 AND 128),
    purchase_order_id INTEGER NOT NULL REFERENCES purchase_orders(id),
    warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    received_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_goods_receipts_order ON goods_receipts(purchase_order_id,id);
-- @statement
CREATE TABLE goods_receipt_lines (
    id INTEGER PRIMARY KEY,
    receipt_id INTEGER NOT NULL REFERENCES goods_receipts(id),
    purchase_order_line_id INTEGER NOT NULL REFERENCES purchase_order_lines(id),
    lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
    quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000000),
    UNIQUE(receipt_id,purchase_order_line_id)
) STRICT;
-- @statement
CREATE INDEX idx_goods_receipt_lines_purchase_line ON goods_receipt_lines(purchase_order_line_id);
-- @statement
CREATE INDEX idx_goods_receipt_lines_lot ON goods_receipt_lines(lot_id);
-- @statement
CREATE TRIGGER trg_material_unit_preserved
BEFORE UPDATE OF unit ON materials
WHEN NEW.unit <> OLD.unit AND (
    EXISTS(SELECT 1 FROM stock_lots WHERE material_id=OLD.id)
    OR EXISTS(SELECT 1 FROM bom_components WHERE material_id=OLD.id)
    OR EXISTS(SELECT 1 FROM purchase_order_lines WHERE material_id=OLD.id))
BEGIN
    SELECT RAISE(ABORT, 'Material unit is already in use');
END;
-- @statement
CREATE TRIGGER trg_stock_movements_no_update
BEFORE UPDATE ON stock_movements
BEGIN
    SELECT RAISE(ABORT, 'Stock movements are immutable');
END;
-- @statement
CREATE TRIGGER trg_stock_movements_no_delete
BEFORE DELETE ON stock_movements
BEGIN
    SELECT RAISE(ABORT, 'Stock movements are immutable');
END;
-- @statement
CREATE TRIGGER trg_stock_movement_reservation_lot
BEFORE INSERT ON stock_movements
WHEN NEW.reservation_id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM stock_reservations WHERE id=NEW.reservation_id AND lot_id=NEW.lot_id)
BEGIN
    SELECT RAISE(ABORT, 'Reservation does not belong to movement lot');
END;
-- @statement
CREATE TRIGGER trg_receipt_line_relationships
BEFORE INSERT ON goods_receipt_lines
WHEN NOT EXISTS (
    SELECT 1 FROM goods_receipts r
    JOIN purchase_order_lines p ON p.purchase_order_id=r.purchase_order_id
    JOIN stock_lots l ON l.material_id=p.material_id AND l.warehouse_id=r.warehouse_id
    WHERE r.id=NEW.receipt_id AND p.id=NEW.purchase_order_line_id AND l.id=NEW.lot_id)
BEGIN
    SELECT RAISE(ABORT, 'Receipt line order, material or warehouse mismatch');
END;
