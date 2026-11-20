package com.regulon.accounting.domain;

public record CommercialInvoice(
        long id,
        String invoiceNumber,
        String kind,
        String partyType,
        long partyId,
        String partyName,
        Long customerOrderId,
        Long purchaseOrderId,
        String sourceOrderNumber,
        long grossMinor,
        long discountMinor,
        long netMinor,
        long vatMinor,
        long totalMinor,
        String currency,
        String notes,
        long issuedBy,
        String issuedAt) {
}
