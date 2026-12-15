package com.regulon.accounting.domain;

/**
 * A customer's or supplier's current account in TRY minor units. For a customer {@code invoicedMinor} is what was
 * billed and {@code settledMinor} what was collected; for a supplier, what they billed and what was paid. A positive
 * {@code balanceMinor} is still open (receivable from the customer, payable to the supplier); negative is an advance.
 */
public record PartyAccount(long partyId, String code, String name, long invoicedMinor, long settledMinor, int invoices,
                           String lastActivity) {
    public long balanceMinor() { return invoicedMinor - settledMinor; }
}
