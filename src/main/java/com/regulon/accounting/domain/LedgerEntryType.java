package com.regulon.accounting.domain;

/** Customer side: SALES_INVOICE (debit) and COLLECTION (credit). Supplier side: PURCHASE_INVOICE (credit) and PAYMENT (debit). */
public enum LedgerEntryType { SALES_INVOICE, COLLECTION, PURCHASE_INVOICE, PAYMENT }
