-- Fabric shade: an optional, immutable shade per stock lot (entered at receipt) and immutable mixed-shade approvals.
-- Only explicit shades are compared; lots received without a shade never conflict, so existing flows are unchanged.
-- Materials with a non-fabric category (TRIM, THREAD, LABEL, PACKAGING, OTHER) are exempt.
CREATE TABLE stock_lot_shades (
    lot_id INTEGER PRIMARY KEY REFERENCES stock_lots(id),
    shade TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(shade)) BETWEEN 1 AND 40),
    created_by INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE TABLE cutting_shade_approvals (
    id INTEGER PRIMARY KEY,
    cutting_record_id INTEGER NOT NULL REFERENCES cutting_records(id),
    lot_id INTEGER NOT NULL REFERENCES stock_lots(id),
    reason TEXT NOT NULL CHECK(length(trim(reason)) BETWEEN 1 AND 500),
    approved_by INTEGER NOT NULL REFERENCES users(id),
    approved_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    UNIQUE(cutting_record_id, lot_id)
) STRICT;
-- @statement
CREATE TRIGGER trg_stock_lot_shades_no_update
BEFORE UPDATE ON stock_lot_shades
BEGIN
    SELECT RAISE(ABORT, 'Lot shade is immutable');
END;
-- @statement
CREATE TRIGGER trg_stock_lot_shades_no_delete
BEFORE DELETE ON stock_lot_shades
BEGIN
    SELECT RAISE(ABORT, 'Lot shade is immutable');
END;
-- @statement
CREATE TRIGGER trg_cutting_shade_approvals_no_update
BEFORE UPDATE ON cutting_shade_approvals
BEGIN
    SELECT RAISE(ABORT, 'Shade approvals are immutable');
END;
-- @statement
CREATE TRIGGER trg_cutting_shade_approvals_no_delete
BEFORE DELETE ON cutting_shade_approvals
BEGIN
    SELECT RAISE(ABORT, 'Shade approvals are immutable');
END;
-- @statement
-- A shaded lot may join a customer order's cutting only when every shaded lot of the same material already allocated
-- to that order (in batches that are not cancelled) has the same shade, or when the mixed shade was approved.
CREATE TRIGGER trg_cutting_allocation_shade
BEFORE INSERT ON cutting_allocations
WHEN EXISTS (SELECT 1 FROM stock_lot_shades WHERE lot_id=NEW.lot_id)
 AND NOT EXISTS (SELECT 1 FROM material_specs ms JOIN stock_lots nl ON nl.material_id=ms.material_id
                 WHERE nl.id=NEW.lot_id AND ms.category<>'FABRIC')
 AND NOT EXISTS (SELECT 1 FROM cutting_shade_approvals ap WHERE ap.cutting_record_id=NEW.cutting_record_id AND ap.lot_id=NEW.lot_id)
 AND EXISTS (
    SELECT 1
    FROM cutting_allocations a
    JOIN cutting_records c ON c.id=a.cutting_record_id
    JOIN production_orders p ON p.id=c.production_order_id
    JOIN order_lines ol ON ol.id=p.order_line_id
    JOIN stock_lots l ON l.id=a.lot_id
    JOIN stock_lot_shades s ON s.lot_id=a.lot_id
    WHERE c.status<>'CANCELLED'
      AND ol.order_id=(SELECT ol2.order_id FROM cutting_records nc
                       JOIN production_orders np ON np.id=nc.production_order_id
                       JOIN order_lines ol2 ON ol2.id=np.order_line_id
                       WHERE nc.id=NEW.cutting_record_id)
      AND l.material_id=(SELECT material_id FROM stock_lots WHERE id=NEW.lot_id)
      AND s.shade<>(SELECT shade FROM stock_lot_shades WHERE lot_id=NEW.lot_id))
BEGIN
    SELECT RAISE(ABORT, 'Mixed shade requires an approval');
END;
