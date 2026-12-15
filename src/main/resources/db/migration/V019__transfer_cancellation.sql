-- Transfer cancellation: an immutable audit row per cancelled transfer; the transfer's own status column is never rewritten.
-- A dispatched transfer is returned to its source lot by the service (a RECEIPT movement); the row here only records who/why.
CREATE TABLE transfer_cancellations (
    transfer_id INTEGER PRIMARY KEY REFERENCES warehouse_transfers(id),
    reason TEXT NOT NULL CHECK(length(trim(reason)) BETWEEN 1 AND 500),
    cancelled_by INTEGER NOT NULL REFERENCES users(id),
    cancelled_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE TRIGGER trg_transfer_cancellations_no_update
BEFORE UPDATE ON transfer_cancellations
BEGIN
    SELECT RAISE(ABORT, 'Transfer cancellations are immutable');
END;
-- @statement
CREATE TRIGGER trg_transfer_cancellations_no_delete
BEFORE DELETE ON transfer_cancellations
BEGIN
    SELECT RAISE(ABORT, 'Transfer cancellations are immutable');
END;
-- @statement
CREATE TRIGGER trg_transfer_cancellations_not_received
BEFORE INSERT ON transfer_cancellations
WHEN EXISTS (SELECT 1 FROM warehouse_transfers WHERE id=NEW.transfer_id AND status='RECEIVED')
BEGIN
    SELECT RAISE(ABORT, 'A received transfer cannot be cancelled');
END;
-- @statement
CREATE TRIGGER trg_transfer_cancelled_final
BEFORE UPDATE OF status ON warehouse_transfers
WHEN EXISTS (SELECT 1 FROM transfer_cancellations WHERE transfer_id=OLD.id)
BEGIN
    SELECT RAISE(ABORT, 'Transfer is cancelled');
END;
