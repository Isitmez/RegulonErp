CREATE TABLE activity_events (
 id INTEGER PRIMARY KEY,
 occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
 actor_user_id INTEGER REFERENCES users(id),
 module TEXT NOT NULL CHECK(length(trim(module)) BETWEEN 1 AND 64),
 action TEXT NOT NULL CHECK(length(trim(action)) BETWEEN 1 AND 100),
 record TEXT NOT NULL CHECK(length(record) BETWEEN 1 AND 200),
 detail TEXT NOT NULL DEFAULT '' CHECK(length(detail)<=2000)
) STRICT;
-- @statement
CREATE INDEX idx_activity_events_time ON activity_events(occurred_at,id);
-- @statement
CREATE INDEX idx_activity_events_module ON activity_events(module,id);
-- @statement
CREATE TRIGGER activity_events_no_update BEFORE UPDATE ON activity_events BEGIN SELECT RAISE(ABORT,'activity events are immutable'); END;
-- @statement
CREATE TRIGGER activity_events_no_delete BEFORE DELETE ON activity_events BEGIN SELECT RAISE(ABORT,'activity events are immutable'); END;
-- @statement
CREATE TABLE return_releases (
 id INTEGER PRIMARY KEY,
 return_id INTEGER NOT NULL UNIQUE REFERENCES customer_returns(id),
 warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
 accepted_quantity INTEGER NOT NULL CHECK(accepted_quantity BETWEEN 0 AND 1000000000),
 rejected_quantity INTEGER NOT NULL CHECK(rejected_quantity BETWEEN 0 AND 1000000000),
 notes TEXT NOT NULL CHECK(length(trim(notes)) BETWEEN 1 AND 2000),
 actor_id INTEGER NOT NULL REFERENCES users(id),
 occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
 CHECK(accepted_quantity+rejected_quantity BETWEEN 1 AND 1000000000)
) STRICT;
-- @statement
CREATE TRIGGER trg_return_release_source BEFORE INSERT ON return_releases
BEGIN
 SELECT CASE WHEN NOT EXISTS (SELECT 1 FROM customer_returns r WHERE r.id=NEW.return_id AND r.status='RESOLVED' AND r.quantity=NEW.accepted_quantity+NEW.rejected_quantity) THEN RAISE(ABORT,'return release must classify resolved return') END;
END;
-- @statement
CREATE TRIGGER trg_return_release_immutable BEFORE UPDATE ON return_releases BEGIN SELECT RAISE(ABORT,'return quality decisions are immutable'); END;
-- @statement
CREATE TRIGGER trg_return_release_no_delete BEFORE DELETE ON return_releases BEGIN SELECT RAISE(ABORT,'return quality decisions are immutable'); END;
-- @statement
CREATE TABLE replacement_dispatches (
 id INTEGER PRIMARY KEY,
 dispatch_number TEXT NOT NULL UNIQUE CHECK(length(trim(dispatch_number)) BETWEEN 1 AND 64),
 release_id INTEGER NOT NULL REFERENCES return_releases(id),
 quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
 receiver TEXT NOT NULL CHECK(length(trim(receiver)) BETWEEN 1 AND 200),
 address TEXT NOT NULL CHECK(length(trim(address)) BETWEEN 1 AND 1000),
 dispatched_by INTEGER NOT NULL REFERENCES users(id),
 dispatched_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
 delivered_by INTEGER REFERENCES users(id),
 delivered_at TEXT,
 CHECK((delivered_by IS NULL AND delivered_at IS NULL) OR (delivered_by IS NOT NULL AND delivered_at IS NOT NULL))
) STRICT;
-- @statement
CREATE INDEX idx_replacements_release ON replacement_dispatches(release_id);
-- @statement
CREATE TRIGGER trg_replacement_quantity BEFORE INSERT ON replacement_dispatches
BEGIN
 SELECT CASE WHEN NOT EXISTS (SELECT 1 FROM return_releases q WHERE q.id=NEW.release_id AND NEW.quantity<=q.accepted_quantity-COALESCE((SELECT SUM(d.quantity) FROM replacement_dispatches d WHERE d.release_id=q.id),0)) THEN RAISE(ABORT,'replacement exceeds released return stock') END;
END;
-- @statement
CREATE TRIGGER trg_replacement_immutable BEFORE UPDATE ON replacement_dispatches
WHEN NEW.dispatch_number<>OLD.dispatch_number OR NEW.release_id<>OLD.release_id OR NEW.quantity<>OLD.quantity OR NEW.receiver<>OLD.receiver OR NEW.address<>OLD.address OR NEW.dispatched_by<>OLD.dispatched_by OR NEW.dispatched_at<>OLD.dispatched_at OR OLD.delivered_at IS NOT NULL
BEGIN SELECT RAISE(ABORT,'replacement dispatch is immutable'); END;
-- @statement
CREATE TRIGGER trg_replacement_no_delete BEFORE DELETE ON replacement_dispatches BEGIN SELECT RAISE(ABORT,'replacement dispatch is immutable'); END;
-- @statement
CREATE TABLE return_events (
 id INTEGER PRIMARY KEY,
 return_id INTEGER NOT NULL REFERENCES customer_returns(id),
 event TEXT NOT NULL,
 notes TEXT NOT NULL,
 actor_id INTEGER NOT NULL REFERENCES users(id),
 occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_return_events_return ON return_events(return_id,id);
-- @statement
CREATE TRIGGER trg_return_events_no_update BEFORE UPDATE ON return_events BEGIN SELECT RAISE(ABORT,'return events are immutable'); END;
-- @statement
CREATE TRIGGER trg_return_events_no_delete BEFORE DELETE ON return_events BEGIN SELECT RAISE(ABORT,'return events are immutable'); END;
-- @statement
CREATE TABLE subcontract_sewing_links (
 job_id INTEGER PRIMARY KEY REFERENCES subcontract_jobs(id),
 sewing_record_id INTEGER NOT NULL REFERENCES sewing_records(id),
 baseline_accepted INTEGER NOT NULL CHECK(baseline_accepted>=0),
 baseline_rejected INTEGER NOT NULL CHECK(baseline_rejected>=0),
 actor_id INTEGER NOT NULL REFERENCES users(id),
 occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE INDEX idx_subcontract_sewing_record ON subcontract_sewing_links(sewing_record_id);
-- @statement
CREATE TABLE subcontract_cost_postings (
 job_id INTEGER PRIMARY KEY REFERENCES subcontract_jobs(id),
 operation_cost_id INTEGER NOT NULL UNIQUE REFERENCES operation_costs(id)
) STRICT;
