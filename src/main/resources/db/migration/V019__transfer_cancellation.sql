-- Transfer cancellation: an immutable audit row per cancelled transfer; the transfer's own status column is never rewritten.
-- A dispatched transfer is returned to its source lot by the service (a RECEIPT movement); the row here only records who/why.
CREATE TABLE transfer_cancellations (
    transfer_id BIGINT PRIMARY KEY REFERENCES warehouse_transfers(id),
    reason TEXT NOT NULL CHECK(length(trim(reason)) BETWEEN 1 AND 500),
    cancelled_by BIGINT NOT NULL REFERENCES users(id),
    cancelled_at TEXT NOT NULL DEFAULT (to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'))
);
-- @statement
CREATE FUNCTION trg_transfer_cancellations_no_update_fn() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    RAISE EXCEPTION USING ERRCODE = 'P0001', MESSAGE = 'Transfer cancellations are immutable';
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$fn$;
-- @statement
CREATE TRIGGER trg_transfer_cancellations_no_update BEFORE UPDATE ON transfer_cancellations
FOR EACH ROW EXECUTE FUNCTION trg_transfer_cancellations_no_update_fn();
-- @statement
CREATE FUNCTION trg_transfer_cancellations_no_delete_fn() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    RAISE EXCEPTION USING ERRCODE = 'P0001', MESSAGE = 'Transfer cancellations are immutable';
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$fn$;
-- @statement
CREATE TRIGGER trg_transfer_cancellations_no_delete BEFORE DELETE ON transfer_cancellations
FOR EACH ROW EXECUTE FUNCTION trg_transfer_cancellations_no_delete_fn();
-- @statement
CREATE FUNCTION trg_transfer_cancellations_not_received_fn() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    IF EXISTS (SELECT 1 FROM warehouse_transfers WHERE id=NEW.transfer_id AND status='RECEIVED') THEN
        RAISE EXCEPTION USING ERRCODE = 'P0001', MESSAGE = 'A received transfer cannot be cancelled';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$fn$;
-- @statement
CREATE TRIGGER trg_transfer_cancellations_not_received BEFORE INSERT ON transfer_cancellations
FOR EACH ROW EXECUTE FUNCTION trg_transfer_cancellations_not_received_fn();
-- @statement
CREATE FUNCTION trg_transfer_cancelled_final_fn() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    IF EXISTS (SELECT 1 FROM transfer_cancellations WHERE transfer_id=OLD.id) THEN
        RAISE EXCEPTION USING ERRCODE = 'P0001', MESSAGE = 'Transfer is cancelled';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$fn$;
-- @statement
CREATE TRIGGER trg_transfer_cancelled_final BEFORE UPDATE OF status ON warehouse_transfers
FOR EACH ROW EXECUTE FUNCTION trg_transfer_cancelled_final_fn();
