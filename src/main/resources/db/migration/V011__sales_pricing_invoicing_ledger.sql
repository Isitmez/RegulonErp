CREATE TABLE order_line_pricing (
    order_line_id INTEGER PRIMARY KEY REFERENCES order_lines(id) ON DELETE CASCADE,
    unit_price_minor INTEGER NOT NULL CHECK(unit_price_minor BETWEEN 0 AND 1000000000000000),
    discount_bp INTEGER NOT NULL DEFAULT 0 CHECK(discount_bp BETWEEN 0 AND 10000),
    vat_bp INTEGER NOT NULL DEFAULT 2000 CHECK(vat_bp BETWEEN 0 AND 10000),
    gross_minor INTEGER NOT NULL CHECK(gross_minor BETWEEN 0 AND 1000000000000000),
    discount_minor INTEGER NOT NULL CHECK(discount_minor BETWEEN 0 AND gross_minor),
    net_minor INTEGER NOT NULL CHECK(net_minor = gross_minor - discount_minor),
    vat_minor INTEGER NOT NULL CHECK(vat_minor BETWEEN 0 AND 1000000000000000),
    total_minor INTEGER NOT NULL CHECK(total_minor = net_minor + vat_minor AND total_minor <= 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    updated_by INTEGER NOT NULL REFERENCES users(id),
    updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE TABLE purchase_line_pricing (
    purchase_order_line_id INTEGER PRIMARY KEY REFERENCES purchase_order_lines(id) ON DELETE CASCADE,
    unit_price_minor INTEGER NOT NULL CHECK(unit_price_minor BETWEEN 0 AND 1000000000000000),
    discount_bp INTEGER NOT NULL DEFAULT 0 CHECK(discount_bp BETWEEN 0 AND 10000),
    vat_bp INTEGER NOT NULL DEFAULT 2000 CHECK(vat_bp BETWEEN 0 AND 10000),
    gross_minor INTEGER NOT NULL CHECK(gross_minor BETWEEN 0 AND 1000000000000000),
    discount_minor INTEGER NOT NULL CHECK(discount_minor BETWEEN 0 AND gross_minor),
    net_minor INTEGER NOT NULL CHECK(net_minor = gross_minor - discount_minor),
    vat_minor INTEGER NOT NULL CHECK(vat_minor BETWEEN 0 AND 1000000000000000),
    total_minor INTEGER NOT NULL CHECK(total_minor = net_minor + vat_minor AND total_minor <= 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    updated_by INTEGER NOT NULL REFERENCES users(id),
    updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
CREATE TABLE commercial_invoices (
    id INTEGER PRIMARY KEY,
    invoice_number TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(invoice_number)) BETWEEN 1 AND 64),
    kind TEXT NOT NULL CHECK(kind IN ('SALES','PURCHASE')),
    party_type TEXT NOT NULL CHECK(party_type IN ('CUSTOMER','SUPPLIER')),
    party_id INTEGER NOT NULL CHECK(party_id > 0),
    customer_order_id INTEGER UNIQUE REFERENCES customer_orders(id),
    purchase_order_id INTEGER UNIQUE REFERENCES purchase_orders(id),
    gross_minor INTEGER NOT NULL CHECK(gross_minor BETWEEN 0 AND 1000000000000000),
    discount_minor INTEGER NOT NULL CHECK(discount_minor BETWEEN 0 AND gross_minor),
    net_minor INTEGER NOT NULL CHECK(net_minor = gross_minor - discount_minor),
    vat_minor INTEGER NOT NULL CHECK(vat_minor BETWEEN 0 AND 1000000000000000),
    total_minor INTEGER NOT NULL CHECK(total_minor = net_minor + vat_minor AND total_minor BETWEEN 1 AND 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    notes TEXT NOT NULL DEFAULT '' CHECK(length(notes) <= 1000),
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    issued_by INTEGER NOT NULL REFERENCES users(id),
    issued_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((kind='SALES' AND party_type='CUSTOMER' AND customer_order_id IS NOT NULL AND purchase_order_id IS NULL)
       OR (kind='PURCHASE' AND party_type='SUPPLIER' AND purchase_order_id IS NOT NULL AND customer_order_id IS NULL))
) STRICT;
-- @statement
CREATE INDEX idx_commercial_invoices_party ON commercial_invoices(party_type,party_id,id);
-- @statement
CREATE TRIGGER trg_commercial_invoices_no_update
BEFORE UPDATE ON commercial_invoices
BEGIN
    SELECT RAISE(ABORT, 'Commercial invoices are immutable');
END;
-- @statement
CREATE TRIGGER trg_commercial_invoices_no_delete
BEFORE DELETE ON commercial_invoices
BEGIN
    SELECT RAISE(ABORT, 'Commercial invoices are immutable');
END;
-- @statement
CREATE TABLE account_ledger_entries (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    party_type TEXT NOT NULL CHECK(party_type IN ('CUSTOMER','SUPPLIER')),
    party_id INTEGER NOT NULL CHECK(party_id > 0),
    entry_type TEXT NOT NULL CHECK(entry_type IN ('SALES_INVOICE','PURCHASE_INVOICE','COLLECTION','PAYMENT')),
    invoice_id INTEGER REFERENCES commercial_invoices(id),
    reference_number TEXT NOT NULL CHECK(length(trim(reference_number)) BETWEEN 1 AND 64),
    debit_minor INTEGER NOT NULL CHECK(debit_minor BETWEEN 0 AND 1000000000000000),
    credit_minor INTEGER NOT NULL CHECK(credit_minor BETWEEN 0 AND 1000000000000000),
    currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY'),
    description TEXT NOT NULL DEFAULT '' CHECK(length(description) <= 500),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((entry_type='SALES_INVOICE' AND party_type='CUSTOMER' AND invoice_id IS NOT NULL AND debit_minor > 0 AND credit_minor = 0)
       OR (entry_type='COLLECTION' AND party_type='CUSTOMER' AND invoice_id IS NULL AND credit_minor > 0 AND debit_minor = 0)
       OR (entry_type='PURCHASE_INVOICE' AND party_type='SUPPLIER' AND invoice_id IS NOT NULL AND credit_minor > 0 AND debit_minor = 0)
       OR (entry_type='PAYMENT' AND party_type='SUPPLIER' AND invoice_id IS NULL AND debit_minor > 0 AND credit_minor = 0))
) STRICT;
-- @statement
CREATE INDEX idx_account_ledger_party ON account_ledger_entries(party_type,party_id,id);
-- @statement
CREATE TRIGGER trg_account_ledger_entries_no_update
BEFORE UPDATE ON account_ledger_entries
BEGIN
    SELECT RAISE(ABORT, 'Account ledger entries are immutable');
END;
-- @statement
CREATE TRIGGER trg_account_ledger_entries_no_delete
BEFORE DELETE ON account_ledger_entries
BEGIN
    SELECT RAISE(ABORT, 'Account ledger entries are immutable');
END;
