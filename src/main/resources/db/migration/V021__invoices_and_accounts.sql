-- Invoices and current accounts (cari hesap). The ledger is in TRY: an invoice's net is the sum of its order lines at the
-- exchange rate the order locked (sales: at confirmation, purchases: when placed); VAT is added at the invoice's rate.
-- document_currency / document_net_minor keep the order's own currency total for reference (null net when lines mix currencies).
CREATE TABLE commercial_invoices (
    id INTEGER PRIMARY KEY,
    invoice_number TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(invoice_number)) BETWEEN 1 AND 64),
    kind TEXT NOT NULL CHECK(kind IN ('SALES','PURCHASE')),
    customer_id INTEGER REFERENCES customers(id),
    supplier_id INTEGER REFERENCES suppliers(id),
    customer_order_id INTEGER UNIQUE REFERENCES customer_orders(id),
    purchase_order_id INTEGER UNIQUE REFERENCES purchase_orders(id),
    net_minor INTEGER NOT NULL CHECK(net_minor BETWEEN 0 AND 1000000000000000),
    vat_bp INTEGER NOT NULL CHECK(vat_bp BETWEEN 0 AND 10000),
    vat_minor INTEGER NOT NULL CHECK(vat_minor BETWEEN 0 AND 1000000000000000),
    total_minor INTEGER NOT NULL CHECK(total_minor = net_minor + vat_minor AND total_minor BETWEEN 1 AND 1000000000000000),
    document_currency TEXT NOT NULL REFERENCES currencies(code),
    document_net_minor INTEGER CHECK(document_net_minor IS NULL OR document_net_minor BETWEEN 0 AND 1000000000000000),
    notes TEXT NOT NULL DEFAULT '' CHECK(length(notes) <= 1000),
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    issued_by INTEGER NOT NULL REFERENCES users(id),
    issued_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((kind='SALES' AND customer_id IS NOT NULL AND customer_order_id IS NOT NULL AND supplier_id IS NULL AND purchase_order_id IS NULL)
       OR (kind='PURCHASE' AND supplier_id IS NOT NULL AND purchase_order_id IS NOT NULL AND customer_id IS NULL AND customer_order_id IS NULL))
) STRICT;
-- @statement
-- Our own sales invoice numbers are unique; a supplier's invoice number is unique for that supplier.
CREATE UNIQUE INDEX idx_commercial_invoices_sales_number ON commercial_invoices(invoice_number) WHERE kind='SALES';
-- @statement
CREATE UNIQUE INDEX idx_commercial_invoices_purchase_number ON commercial_invoices(supplier_id, invoice_number) WHERE kind='PURCHASE';
-- @statement
CREATE INDEX idx_commercial_invoices_customer ON commercial_invoices(customer_id, id);
-- @statement
CREATE INDEX idx_commercial_invoices_supplier ON commercial_invoices(supplier_id, id);
-- @statement
CREATE TRIGGER trg_commercial_invoices_no_update
BEFORE UPDATE ON commercial_invoices
BEGIN
    SELECT RAISE(ABORT, 'Invoices are immutable');
END;
-- @statement
CREATE TRIGGER trg_commercial_invoices_no_delete
BEFORE DELETE ON commercial_invoices
BEGIN
    SELECT RAISE(ABORT, 'Invoices are immutable');
END;
-- @statement
-- Customer: an invoice is a debit (they owe us), a collection a credit. Supplier: an invoice is a credit (we owe them), a payment a debit.
CREATE TABLE account_ledger_entries (
    id INTEGER PRIMARY KEY,
    operation_key TEXT NOT NULL UNIQUE CHECK(length(trim(operation_key)) BETWEEN 1 AND 128),
    customer_id INTEGER REFERENCES customers(id),
    supplier_id INTEGER REFERENCES suppliers(id),
    entry_type TEXT NOT NULL CHECK(entry_type IN ('SALES_INVOICE','COLLECTION','PURCHASE_INVOICE','PAYMENT')),
    invoice_id INTEGER REFERENCES commercial_invoices(id),
    reference_number TEXT NOT NULL CHECK(length(trim(reference_number)) BETWEEN 1 AND 64),
    debit_minor INTEGER NOT NULL CHECK(debit_minor BETWEEN 0 AND 1000000000000000),
    credit_minor INTEGER NOT NULL CHECK(credit_minor BETWEEN 0 AND 1000000000000000),
    description TEXT NOT NULL DEFAULT '' CHECK(length(description) <= 500),
    actor_user_id INTEGER NOT NULL REFERENCES users(id),
    occurred_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
    CHECK((entry_type='SALES_INVOICE' AND customer_id IS NOT NULL AND supplier_id IS NULL AND invoice_id IS NOT NULL AND debit_minor > 0 AND credit_minor = 0)
       OR (entry_type='COLLECTION' AND customer_id IS NOT NULL AND supplier_id IS NULL AND invoice_id IS NULL AND credit_minor > 0 AND debit_minor = 0)
       OR (entry_type='PURCHASE_INVOICE' AND supplier_id IS NOT NULL AND customer_id IS NULL AND invoice_id IS NOT NULL AND credit_minor > 0 AND debit_minor = 0)
       OR (entry_type='PAYMENT' AND supplier_id IS NOT NULL AND customer_id IS NULL AND invoice_id IS NULL AND debit_minor > 0 AND credit_minor = 0))
) STRICT;
-- @statement
CREATE INDEX idx_account_ledger_customer ON account_ledger_entries(customer_id, id);
-- @statement
CREATE INDEX idx_account_ledger_supplier ON account_ledger_entries(supplier_id, id);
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
-- @statement
CREATE TRIGGER trg_invoiced_order_not_cancelled
BEFORE UPDATE OF status ON customer_orders
WHEN NEW.status='CANCELLED' AND EXISTS (SELECT 1 FROM commercial_invoices WHERE customer_order_id=OLD.id)
BEGIN
    SELECT RAISE(ABORT, 'An invoiced order cannot be cancelled');
END;
-- @statement
CREATE TRIGGER trg_invoiced_purchase_not_cancelled
BEFORE UPDATE OF status ON purchase_orders
WHEN NEW.status='CANCELLED' AND EXISTS (SELECT 1 FROM commercial_invoices WHERE purchase_order_id=OLD.id)
BEGIN
    SELECT RAISE(ABORT, 'An invoiced purchase order cannot be cancelled');
END;
