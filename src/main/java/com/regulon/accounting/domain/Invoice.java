package com.regulon.accounting.domain;

/**
 * An immutable invoice. Amounts are TRY minor units; {@code vatBp} is the VAT rate in basis points (2000 = 20 %).
 * {@code partyId}/{@code partyName} are the customer of a sales invoice or the supplier of a purchase invoice, and
 * {@code orderId}/{@code orderNumber} its customer or purchase order. {@code documentNetMinor} is the order's own-currency
 * net in {@code documentCurrency}, or null when the order's lines are priced in several currencies.
 */
public record Invoice(long id, String invoiceNumber, InvoiceKind kind, long partyId, String partyName, long orderId, String orderNumber,
                      long netMinor, int vatBp, long vatMinor, long totalMinor, String documentCurrency, Long documentNetMinor,
                      String notes, String issuedBy, String issuedAt) { }
