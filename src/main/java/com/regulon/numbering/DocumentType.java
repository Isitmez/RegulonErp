package com.regulon.numbering;

/** Documents with generated numbers (PREFIX-0001) and where their numbers are stored. */
public enum DocumentType {
    ORDER("SO", "customer_orders", "order_number"),
    PURCHASE("PO", "purchase_orders", "order_number"),
    PRODUCTION("PR", "production_orders", "production_number"),
    CUTTING("CUT", "cutting_records", "cutting_number"),
    LAY("LAY", "cutting_lays", "lay_number"),
    SEWING("SEW", "sewing_records", "sewing_number"),
    INSPECTION("QC", "quality_inspections", "inspection_number"),
    SHIPMENT("SHP", "shipments", "shipment_number"),
    COUNT("CNT", "stock_counts", "count_number"),
    TRANSFER("TR", "warehouse_transfers", "transfer_number"),
    SUBCONTRACT("SUB", "subcontract_jobs", "job_number"),
    RETURN("RET", "customer_returns", "return_number"),
    REPLACEMENT("RPL", "replacement_dispatches", "dispatch_number"),
    INVOICE("INV", "commercial_invoices", "invoice_number"),
    BUNDLE("BND", "cutting_bundles", "bundle_code");

    final String prefix, table, column;
    DocumentType(String prefix, String table, String column) { this.prefix = prefix; this.table = table; this.column = column; }

    public String prefix() { return prefix; }
}
