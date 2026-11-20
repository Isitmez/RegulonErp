package com.regulon.accounting.domain;

public record AccountLedgerEntry(
        long id,
        String partyType,
        long partyId,
        String partyName,
        String entryType,
        Long invoiceId,
        String referenceNumber,
        long debitMinor,
        long creditMinor,
        String currency,
        String description,
        long actorUserId,
        String occurredAt) {
}
