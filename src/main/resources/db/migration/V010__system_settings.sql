CREATE TABLE system_settings (
    id INTEGER PRIMARY KEY CHECK(id = 1),
    company_name TEXT NOT NULL CHECK(length(trim(company_name)) BETWEEN 1 AND 200),
    company_contact TEXT NOT NULL DEFAULT '' CHECK(length(company_contact) <= 500),
    report_header TEXT NOT NULL CHECK(length(trim(report_header)) BETWEEN 1 AND 200),
    currency_code TEXT NOT NULL CHECK(currency_code IN ('TRY')),
    default_material_unit TEXT NOT NULL CHECK(default_material_unit IN ('METER','PIECE','KILOGRAM')),
    default_low_stock_threshold INTEGER NOT NULL CHECK(default_low_stock_threshold BETWEEN 1 AND 1000000000000),
    default_production_lead_days INTEGER NOT NULL CHECK(default_production_lead_days BETWEEN 1 AND 365),
    order_prefix TEXT NOT NULL CHECK(length(trim(order_prefix)) BETWEEN 1 AND 20),
    purchase_prefix TEXT NOT NULL CHECK(length(trim(purchase_prefix)) BETWEEN 1 AND 20),
    production_prefix TEXT NOT NULL CHECK(length(trim(production_prefix)) BETWEEN 1 AND 20),
    cutting_prefix TEXT NOT NULL CHECK(length(trim(cutting_prefix)) BETWEEN 1 AND 20),
    sewing_prefix TEXT NOT NULL CHECK(length(trim(sewing_prefix)) BETWEEN 1 AND 20),
    quality_prefix TEXT NOT NULL CHECK(length(trim(quality_prefix)) BETWEEN 1 AND 20),
    shipment_prefix TEXT NOT NULL CHECK(length(trim(shipment_prefix)) BETWEEN 1 AND 20),
    transfer_prefix TEXT NOT NULL CHECK(length(trim(transfer_prefix)) BETWEEN 1 AND 20),
    return_prefix TEXT NOT NULL CHECK(length(trim(return_prefix)) BETWEEN 1 AND 20),
    subcontract_prefix TEXT NOT NULL CHECK(length(trim(subcontract_prefix)) BETWEEN 1 AND 20),
    updated_by INTEGER REFERENCES users(id),
    updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
-- @statement
INSERT INTO system_settings (
    id, company_name, company_contact, report_header, currency_code,
    default_material_unit, default_low_stock_threshold, default_production_lead_days,
    order_prefix, purchase_prefix, production_prefix, cutting_prefix, sewing_prefix,
    quality_prefix, shipment_prefix, transfer_prefix, return_prefix, subcontract_prefix
) VALUES (
    1, 'REGULON Textile Manufacturing', 'Istanbul, Turkiye', 'OPERATIONAL & PRODUCTION REPORT', 'TRY',
    'METER', 10000, 7,
    'SO-', 'PO-', 'PROD-', 'CUT-', 'SEW-',
    'QC-', 'SHP-', 'TRF-', 'RET-', 'SUB-'
);
-- @statement
CREATE TRIGGER trg_system_settings_no_delete
BEFORE DELETE ON system_settings
BEGIN
    SELECT RAISE(ABORT, 'System settings row cannot be deleted');
END;
