package com.regulon.accounting.domain;

/**
 * Customer balance = totalDebitMinor - totalCreditMinor (positive means receivable from customer).
 * Supplier balance = totalCreditMinor - totalDebitMinor (positive means payable to supplier).
 */
public record PartyAccountSummary(
        String partyType,
        long partyId,
        String partyCode,
        String partyName,
        long totalDebitMinor,
        long totalCreditMinor,
        long balanceMinor,
        int invoiceCount,
        String currency) {
}
