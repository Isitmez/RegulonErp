package com.regulon.accounting.domain;

/** One immutable current-account movement in TRY minor units; {@code invoiceId} is set for invoice entries only. */
public record LedgerEntry(long id, LedgerEntryType type, long partyId, String partyName, Long invoiceId, String reference,
                          long debitMinor, long creditMinor, String description, String recordedBy, String occurredAt) { }
