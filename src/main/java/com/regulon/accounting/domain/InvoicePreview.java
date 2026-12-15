package com.regulon.accounting.domain;

import java.util.List;

/**
 * What an invoice for an order would contain before it is issued: lines in the order's currencies converted to TRY at
 * the locked rate. {@code problem} explains why the order cannot be invoiced yet (null when it can).
 */
public record InvoicePreview(InvoiceKind kind, long orderId, String orderNumber, long partyId, String partyName, List<Line> lines,
                             long netMinor, String documentCurrency, Long documentNetMinor, String problem) {
    public InvoicePreview { lines = List.copyOf(lines); }

    /** {@code quantity} is pieces for sales lines and thousandths of the material unit for purchase lines. */
    public record Line(String item, long quantity, String currency, long unitPriceMinor, long amountMinor, long rateMicros, long netMinor) { }

    public long vatMinor(int vatBp) { return com.regulon.pricing.domain.Money.share(netMinor, vatBp, java.math.RoundingMode.HALF_UP); }
}
