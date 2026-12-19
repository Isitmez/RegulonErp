package com.regulon.accounting.application;

import com.regulon.accounting.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Optional;

public interface AccountingServiceApi {
    InvoicePreview preview(Session session, InvoiceKind kind, long orderId);
    Invoice issueSalesInvoice(Session session, String operationKey, String invoiceNumber, long orderId, int vatBp, String notes);
    Invoice recordPurchaseInvoice(Session session, String operationKey, String supplierInvoiceNumber, long purchaseOrderId, int vatBp, String notes);
    Optional<Invoice> invoiceForOrder(Session session, InvoiceKind kind, long orderId);
    List<Invoice> invoices(Session session, InvoiceKind kind);
    LedgerEntry recordCollection(Session session, String operationKey, long customerId, String reference, long amountMinor, String description);
    LedgerEntry recordPayment(Session session, String operationKey, long supplierId, String reference, long amountMinor, String description);
    List<PartyAccount> customerAccounts(Session session);
    List<PartyAccount> supplierAccounts(Session session);
    List<LedgerEntry> customerLedger(Session session, Long customerId);
    List<LedgerEntry> supplierLedger(Session session, Long supplierId);
}
