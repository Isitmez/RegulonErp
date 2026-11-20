package com.regulon.desktop;

import com.regulon.accounting.domain.*;
import com.regulon.customers.domain.Customer;
import com.regulon.orders.domain.CustomerOrder;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.purchasing.domain.PurchaseOrder;
import com.regulon.purchasing.domain.PurchaseStatus;
import com.regulon.security.domain.Permission;
import com.regulon.suppliers.domain.Supplier;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.function.Consumer;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

/** Invoicing, customer accounts receivable, supplier accounts payable and immutable ledger statements. */
final class AccountingScreens {
    private final RegulonDesktop app;

    AccountingScreens(RegulonDesktop app) {
        this.app = app;
    }

    private Button action(String title, Permission permission, Runnable work) {
        var btn = button(title, "primary", work);
        btn.setVisible(app.can(permission));
        btn.setManaged(btn.isVisible());
        return btn;
    }

    private void edit(EntryForm f, Consumer<EntryForm.Values> save) {
        f.show().ifPresent(v -> {
            try {
                save.accept(v);
            } catch (RuntimeException invalid) {
                app.showNotice("Check required fields, selections and amounts. Do not use thousands separators.");
            }
        });
    }

    private record AccountingOverviewData(
            List<CommercialInvoice> invoices,
            List<PartyAccountSummary> customerAccounts,
            List<PartyAccountSummary> supplierAccounts,
            List<CustomerOrder> invoiceableCustomerOrders,
            List<PurchaseOrder> invoiceablePurchaseOrders,
            List<Customer> customers,
            List<Supplier> suppliers) {
    }

    void show() {
        var content = app.page("Invoicing & Ledger",
                "Sales and purchase invoices, customer receivables, supplier payables and immutable account ledger movements.");
        var b = app.backend();
        var s = app.session();
        app.run(() -> {
            var invoices = all((l, o) -> b.accounting().listInvoices(s, l, o));
            var invoicedCustomerOrders = new HashSet<Long>();
            var invoicedPurchaseOrders = new HashSet<Long>();
            for (var inv : invoices) {
                if (inv.customerOrderId() != null) invoicedCustomerOrders.add(inv.customerOrderId());
                if (inv.purchaseOrderId() != null) invoicedPurchaseOrders.add(inv.purchaseOrderId());
            }
            var customerOrders = all((l, o) -> b.orders().search(s, null, null, null, l, o)).stream()
                    .filter(o -> o.status() != OrderStatus.DRAFT && o.status() != OrderStatus.CANCELLED
                            && !invoicedCustomerOrders.contains(o.id()))
                    .toList();
            var purchaseOrders = all((l, o) -> b.purchasing().list(s, l, o)).stream()
                    .filter(po -> po.status() != PurchaseStatus.DRAFT && po.status() != PurchaseStatus.CANCELLED
                            && !invoicedPurchaseOrders.contains(po.id()))
                    .toList();
            return new AccountingOverviewData(
                    invoices,
                    b.accounting().customerAccounts(s),
                    b.accounting().supplierAccounts(s),
                    customerOrders,
                    purchaseOrders,
                    all((l, o) -> b.customers().list(s, l, o)),
                    all((l, o) -> b.suppliers().list(s, l, o)));
        }, data -> {
            var tabs = new TabPane(
                    tab("Invoices", invoicesTab(data)),
                    tab("Customer Accounts (Receivables)", customerAccountsTab(data)),
                    tab("Supplier Accounts (Payables)", supplierAccountsTab(data)));
            content.getChildren().add(tabs);
        });
    }

    private Node invoicesTab(AccountingOverviewData data) {
        var b = app.backend();
        var s = app.session();
        long salesCount = data.invoices().stream().filter(i -> "SALES".equals(i.kind())).count();
        long purchaseCount = data.invoices().stream().filter(i -> "PURCHASE".equals(i.kind())).count();
        var issueSales = action("+ Issue sales invoice", Permission.MANAGE_COSTING, () -> {
            if (data.invoiceableCustomerOrders().isEmpty()) {
                app.showNotice("No uninvoiced confirmed/active customer orders found. Confirm and price a customer order first.");
                return;
            }
            String suggested = String.format(Locale.ROOT, "INV-S-%03d", salesCount + 1);
            var f = new EntryForm(app.window(), "Issue sales invoice")
                    .text("number", "Invoice number", suggested)
                    .pick("order", "Customer order", data.invoiceableCustomerOrders(),
                            o -> "#" + o.id() + " · " + o.orderNumber() + " (" + Display.status(o.status()) + ")")
                    .text("notes", "Notes (optional)", "")
                    .note("All lines of the selected customer order must have sales pricing assigned. Issuing a sales invoice debits the customer's account ledger.");
            edit(f, v -> {
                String number = v.text("number");
                long orderId = v.choice("order", CustomerOrder.class).id();
                String notes = v.text("notes");
                String key = UUID.randomUUID().toString();
                app.run(() -> b.accounting().issueSalesInvoice(s, key, number, orderId, notes), ignored -> show());
            });
        });
        var issuePurchase = action("+ Issue purchase invoice", Permission.MANAGE_COSTING, () -> {
            if (data.invoiceablePurchaseOrders().isEmpty()) {
                app.showNotice("No uninvoiced ordered/received purchase orders found. Place and price a purchase order first.");
                return;
            }
            String suggested = String.format(Locale.ROOT, "INV-P-%03d", purchaseCount + 1);
            var f = new EntryForm(app.window(), "Issue purchase invoice")
                    .text("number", "Invoice number", suggested)
                    .pick("po", "Purchase order", data.invoiceablePurchaseOrders(),
                            po -> "#" + po.id() + " · " + po.orderNumber() + " (" + Display.status(po.status()) + ")")
                    .text("notes", "Notes (optional)", "")
                    .note("All lines of the selected purchase order must have unit purchase pricing assigned. Issuing a purchase invoice credits the supplier's account ledger.");
            edit(f, v -> {
                String number = v.text("number");
                long poId = v.choice("po", PurchaseOrder.class).id();
                String notes = v.text("notes");
                String key = UUID.randomUUID().toString();
                app.run(() -> b.accounting().issuePurchaseInvoice(s, key, number, poId, notes), ignored -> show());
            });
        });
        var table = table(data.invoices(),
                col("Invoice no.", i -> "#" + i.id() + " · " + i.invoiceNumber()),
                col("Kind", i -> "SALES".equals(i.kind()) ? "Sales" : "Purchase"),
                col("Party", i -> "#" + i.partyId() + " · " + i.partyName()),
                col("Source order", i -> (i.customerOrderId() != null ? "#" + i.customerOrderId() : "#" + i.purchaseOrderId())
                        + " · " + i.sourceOrderNumber()),
                col("Gross", i -> Display.money(i.grossMinor())),
                col("Discount", i -> Display.money(i.discountMinor())),
                col("Net (excl. VAT)", i -> Display.money(i.netMinor())),
                col("VAT", i -> Display.money(i.vatMinor())),
                col("Grand total", i -> Display.money(i.totalMinor())),
                col("Issued (UTC+3)", i -> Display.time(i.issuedAt())));
        return new VBox(14, new HBox(10, issueSales, issuePurchase),
                panel("Commercial invoices", table),
                note("Posted invoices are immutable and automatically post a corresponding debit/credit entry to the party's account ledger."));
    }

    private Node customerAccountsTab(AccountingOverviewData data) {
        var b = app.backend();
        var s = app.session();
        var accountTable = table(data.customerAccounts(),
                col("Customer", a -> "#" + a.partyId() + " · " + a.partyCode() + " - " + a.partyName()),
                col("Invoices", a -> Display.number(a.invoiceCount())),
                col("Total invoiced (Debit)", a -> Display.money(a.totalDebitMinor())),
                col("Total collected (Credit)", a -> Display.money(a.totalCreditMinor())),
                col("Net receivable balance", a -> Display.money(a.balanceMinor())));
        var statementBox = new VBox(10);
        accountTable.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
            statementBox.getChildren().clear();
            if (selected == null) return;
            app.run(() -> all((l, o) -> b.accounting().customerLedger(s, selected.partyId(), l, o)), entries -> {
                statementBox.getChildren().setAll(panel(
                        "Customer ledger statement - #" + selected.partyId() + " · " + selected.partyName(),
                        table(entries,
                                col("Entry", e -> "#" + e.id()),
                                col("Type", e -> "SALES_INVOICE".equals(e.entryType()) ? "Sales invoice" : "Collection"),
                                col("Reference", AccountLedgerEntry::referenceNumber),
                                col("Debit (Invoiced)", e -> e.debitMinor() == 0 ? "—" : Display.money(e.debitMinor())),
                                col("Credit (Collected)", e -> e.creditMinor() == 0 ? "—" : Display.money(e.creditMinor())),
                                col("Description", AccountLedgerEntry::description),
                                col("Time (UTC+3)", e -> Display.time(e.occurredAt())))));
            });
        });
        if (!data.customerAccounts().isEmpty()) {
            accountTable.getSelectionModel().selectFirst();
        }
        var recordCollection = action("+ Record customer collection", Permission.MANAGE_COSTING, () -> {
            if (data.customers().isEmpty()) {
                app.showNotice("No customers registered.");
                return;
            }
            var selectedRow = accountTable.getSelectionModel().getSelectedItem();
            Customer initialCustomer = selectedRow == null ? null
                    : data.customers().stream().filter(c -> c.id() == selectedRow.partyId()).findFirst().orElse(null);
            String suggestedRef = "COL-" + (System.currentTimeMillis() % 100000);
            var f = new EntryForm(app.window(), "Record customer collection")
                    .pick("customer", "Customer", data.customers(), initialCustomer,
                            c -> "#" + c.id() + " · " + c.name())
                    .text("ref", "Receipt / collection reference", suggestedRef)
                    .text("amount", "Amount collected (TRY)", "0")
                    .text("description", "Description", "Customer payment collection");
            edit(f, v -> {
                long customerId = v.choice("customer", Customer.class).id();
                String ref = v.text("ref");
                long amountMinor = v.money("amount");
                String desc = v.text("description");
                String key = UUID.randomUUID().toString();
                app.run(() -> b.accounting().recordCustomerCollection(s, key, customerId, ref, amountMinor, desc),
                        ignored -> show());
            });
        });
        return new VBox(14, new HBox(10, recordCollection),
                panel("Customer account balances (Receivables)", accountTable),
                statementBox);
    }

    private Node supplierAccountsTab(AccountingOverviewData data) {
        var b = app.backend();
        var s = app.session();
        var accountTable = table(data.supplierAccounts(),
                col("Supplier", a -> "#" + a.partyId() + " · " + a.partyCode() + " - " + a.partyName()),
                col("Invoices", a -> Display.number(a.invoiceCount())),
                col("Total invoiced (Credit)", a -> Display.money(a.totalCreditMinor())),
                col("Total paid (Debit)", a -> Display.money(a.totalDebitMinor())),
                col("Net payable balance", a -> Display.money(a.balanceMinor())));
        var statementBox = new VBox(10);
        accountTable.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
            statementBox.getChildren().clear();
            if (selected == null) return;
            app.run(() -> all((l, o) -> b.accounting().supplierLedger(s, selected.partyId(), l, o)), entries -> {
                statementBox.getChildren().setAll(panel(
                        "Supplier ledger statement - #" + selected.partyId() + " · " + selected.partyName(),
                        table(entries,
                                col("Entry", e -> "#" + e.id()),
                                col("Type", e -> "PURCHASE_INVOICE".equals(e.entryType()) ? "Purchase invoice" : "Payment"),
                                col("Reference", AccountLedgerEntry::referenceNumber),
                                col("Credit (Invoiced)", e -> e.creditMinor() == 0 ? "—" : Display.money(e.creditMinor())),
                                col("Debit (Paid)", e -> e.debitMinor() == 0 ? "—" : Display.money(e.debitMinor())),
                                col("Description", AccountLedgerEntry::description),
                                col("Time (UTC+3)", e -> Display.time(e.occurredAt())))));
            });
        });
        if (!data.supplierAccounts().isEmpty()) {
            accountTable.getSelectionModel().selectFirst();
        }
        var recordPayment = action("+ Record supplier payment", Permission.MANAGE_COSTING, () -> {
            if (data.suppliers().isEmpty()) {
                app.showNotice("No suppliers registered.");
                return;
            }
            var selectedRow = accountTable.getSelectionModel().getSelectedItem();
            Supplier initialSupplier = selectedRow == null ? null
                    : data.suppliers().stream().filter(sp -> sp.id() == selectedRow.partyId()).findFirst().orElse(null);
            String suggestedRef = "PAY-" + (System.currentTimeMillis() % 100000);
            var f = new EntryForm(app.window(), "Record supplier payment")
                    .pick("supplier", "Supplier", data.suppliers(), initialSupplier,
                            sp -> "#" + sp.id() + " · " + sp.name())
                    .text("ref", "Payment reference", suggestedRef)
                    .text("amount", "Amount paid (TRY)", "0")
                    .text("description", "Description", "Supplier wire transfer payment");
            edit(f, v -> {
                long supplierId = v.choice("supplier", Supplier.class).id();
                String ref = v.text("ref");
                long amountMinor = v.money("amount");
                String desc = v.text("description");
                String key = UUID.randomUUID().toString();
                app.run(() -> b.accounting().recordSupplierPayment(s, key, supplierId, ref, amountMinor, desc),
                        ignored -> show());
            });
        });
        return new VBox(14, new HBox(10, recordPayment),
                panel("Supplier account balances (Payables)", accountTable),
                statementBox);
    }
}
