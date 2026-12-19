package com.regulon.accounting;

import com.regulon.support.TestDatabase;
import com.regulon.accounting.domain.InvoiceKind;
import com.regulon.accounting.domain.LedgerEntryType;
import com.regulon.common.domain.ErrorCode;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Sales and purchase invoices from orders, collections, payments and current-account balances. */
class AccountingTest extends BackendTest {

    /** A 10-piece order priced at USD 10.00 a piece with USD at 40 TRY: net 4,000.00 TRY once confirmed. */
    private record Sale(MasterData data, long order) { }

    private Sale pricedOrder(boolean confirm) {
        var data = masterData();
        backend.currencies().setRate(admin, "USD", LocalDate.now(), 40_000_000);
        backend.pricing().savePricing(admin, new ProductPricing(data.product(), "USD", 0, 0, null, List.of(new PriceTier(1, 1_000))));
        var order = backend.orders().create(admin, "SO-1", data.customer());
        backend.orders().addLine(admin, order.id(), data.variant(), 10);
        if (confirm) backend.orders().confirm(admin, order.id());
        return new Sale(data, order.id());
    }

    @Test void financePostingsRequireTheAccountingRole() {
        var data = masterData();
        var planner = user("planner", Role.PRODUCTION_MANAGER);
        var accountant = user("accountant", Role.ACCOUNTING_STAFF);
        var entry = backend.accounting().recordCollection(accountant, key(), data.customer(), "RC-1", 100, "");
        assertTrue(backend.accounting().customerLedger(planner, data.customer()).contains(entry));
        fails(ErrorCode.AUTHORIZATION, () -> backend.accounting().recordCollection(planner, key(), data.customer(), "RC-2", 100, ""));
        fails(ErrorCode.AUTHORIZATION, () -> backend.auth().accounts(accountant));
    }

    @Test
    void salesInvoiceBillsTheOrderAtItsLockedRateAndCollectionsSettleIt() {
        var draft = pricedOrder(false);
        assertEquals("Only a confirmed order can be invoiced", backend.accounting().preview(admin, InvoiceKind.SALES, draft.order()).problem());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.accounting().issueSalesInvoice(admin, key(), null, draft.order(), 2_000, null));
        backend.orders().confirm(admin, draft.order());
        backend.currencies().setRate(admin, "USD", LocalDate.now(), 45_000_000); // a later rate does not change the confirmed order

        var preview = backend.accounting().preview(admin, InvoiceKind.SALES, draft.order());
        assertNull(preview.problem());
        assertEquals(400_000, preview.netMinor());
        var invoice = backend.accounting().issueSalesInvoice(admin, key(), " ", draft.order(), 2_000, "Net 30");
        assertEquals("INV-0001", invoice.invoiceNumber());
        assertEquals(400_000, invoice.netMinor());
        assertEquals(80_000, invoice.vatMinor());
        assertEquals(480_000, invoice.totalMinor());
        assertEquals("USD", invoice.documentCurrency());
        assertEquals(10_000L, invoice.documentNetMinor());
        assertEquals("Customer One", invoice.partyName());
        assertEquals("SO-1", invoice.orderNumber());
        assertEquals(invoice, backend.accounting().invoiceForOrder(admin, InvoiceKind.SALES, draft.order()).orElseThrow());

        assertTrue(backend.accounting().preview(admin, InvoiceKind.SALES, draft.order()).problem().contains("already invoiced"));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.accounting().issueSalesInvoice(admin, key(), null, draft.order(), 2_000, null));
        assertEquals("An invoiced order cannot be cancelled", fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().cancel(admin, draft.order())).getMessage());

        backend.accounting().recordCollection(admin, key(), draft.data().customer(), "EFT-4411", 300_000, "Bank transfer");
        var account = backend.accounting().customerAccounts(admin).getFirst();
        assertEquals(480_000, account.invoicedMinor());
        assertEquals(300_000, account.settledMinor());
        assertEquals(180_000, account.balanceMinor());
        assertEquals(1, account.invoices());
        var ledger = backend.accounting().customerLedger(admin, draft.data().customer());
        assertEquals(List.of(LedgerEntryType.SALES_INVOICE, LedgerEntryType.COLLECTION), ledger.stream().map(e -> e.type()).toList());
        assertEquals("INV-0001", ledger.getFirst().reference());
    }

    @Test
    void anOrderWithoutPricesCannotBeInvoiced() {
        var data = masterData();
        var order = backend.orders().create(admin, "SO-1", data.customer());
        backend.orders().addLine(admin, order.id(), data.variant(), 10);
        backend.orders().confirm(admin, order.id());
        var problem = backend.accounting().preview(admin, InvoiceKind.SALES, order.id()).problem();
        assertTrue(problem.contains("has no price"), problem);
    }

    @Test
    void purchaseInvoiceUsesTheSupplierNumberAndPaymentsSettleIt() {
        var data = masterData();
        backend.currencies().setRate(admin, "EUR", LocalDate.now(), 50_000_000);
        var po = backend.purchasing().create(admin, "PO-1", data.supplier(), "EUR");
        backend.purchasing().addLine(admin, po.id(), data.fabric(), 100_000, 250); // 100 m at EUR 2.50
        assertTrue(backend.accounting().preview(admin, InvoiceKind.PURCHASE, po.id()).problem().contains("placed"));
        backend.purchasing().placeOrder(admin, po.id());

        fails(ErrorCode.INVALID_INPUT, () -> backend.accounting().recordPurchaseInvoice(admin, key(), " ", po.id(), 0, null));
        var invoice = backend.accounting().recordPurchaseInvoice(admin, key(), "SUP-778", po.id(), 0, null);
        assertEquals(1_250_000, invoice.totalMinor()); // EUR 250.00 × 50
        assertEquals(25_000L, invoice.documentNetMinor());
        assertEquals(InvoiceKind.PURCHASE, invoice.kind());

        var second = backend.purchasing().create(admin, "PO-2", data.supplier(), "TRY");
        backend.purchasing().addLine(admin, second.id(), data.fabric(), 10_000, 1_000);
        backend.purchasing().placeOrder(admin, second.id());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.accounting().recordPurchaseInvoice(admin, key(), "sup-778", second.id(), 2_000, null));
        assertEquals(12_000, backend.accounting().recordPurchaseInvoice(admin, key(), "SUP-779", second.id(), 2_000, null).totalMinor());

        backend.accounting().recordPayment(admin, key(), data.supplier(), "EFT-1", 1_000_000, null);
        var account = backend.accounting().supplierAccounts(admin).getFirst();
        assertEquals(1_262_000, account.invoicedMinor());
        assertEquals(1_000_000, account.settledMinor());
        assertEquals(262_000, account.balanceMinor());
        assertEquals("An invoiced purchase order cannot be cancelled", fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().cancel(admin, po.id())).getMessage());
        assertEquals(2, backend.accounting().invoices(admin, InvoiceKind.PURCHASE).size());
        assertTrue(backend.accounting().invoices(admin, InvoiceKind.SALES).isEmpty());
    }

    @Test
    void entriesAreCheckedAuthorizedAndImmutable() throws Exception {
        var sale = pricedOrder(true);
        String key = key();
        backend.accounting().recordCollection(admin, key, sale.data().customer(), "R-1", 1_000, null);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.accounting().recordCollection(admin, key, sale.data().customer(), "R-1", 1_000, null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.accounting().recordCollection(admin, key(), sale.data().customer(), "R-2", 0, null));
        fails(ErrorCode.NOT_FOUND, () -> backend.accounting().recordPayment(admin, key(), 999, "P-1", 1_000, null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.accounting().issueSalesInvoice(admin, key(), null, sale.order(), 10_001, null));
        var viewer = user("viewer1", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.accounting().issueSalesInvoice(viewer, key(), null, sale.order(), 2_000, null));
        fails(ErrorCode.AUTHORIZATION, () -> backend.accounting().recordCollection(viewer, key(), sale.data().customer(), "R-3", 1_000, null));
        assertEquals(1, backend.accounting().customerAccounts(viewer).size(), "viewers can read balances");
        backend.accounting().issueSalesInvoice(admin, key(), "INV-0100", sale.order(), 2_000, null);
        try (var c = TestDatabase.connect(config); var st = c.createStatement()) {
            assertTrue(assertThrows(java.sql.SQLException.class, () -> st.executeUpdate("UPDATE commercial_invoices SET vat_bp=0")).getMessage().contains("immutable"));
            assertTrue(assertThrows(java.sql.SQLException.class, () -> st.executeUpdate("DELETE FROM account_ledger_entries")).getMessage().contains("immutable"));
        }
        assertEquals("INV-0101", backend.numbering().next(admin, com.regulon.numbering.DocumentType.INVOICE));
    }
}
