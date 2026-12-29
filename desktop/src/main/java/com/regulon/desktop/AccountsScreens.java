package com.regulon.desktop;

import com.regulon.accounting.domain.Invoice;
import com.regulon.accounting.domain.InvoiceKind;
import com.regulon.accounting.domain.InvoicePreview;
import com.regulon.accounting.domain.LedgerEntry;
import com.regulon.accounting.domain.PartyAccount;
import com.regulon.customers.domain.Customer;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.purchasing.domain.PurchaseStatus;
import com.regulon.security.domain.Permission;
import com.regulon.suppliers.domain.Supplier;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Invoices and current accounts (cari hesap): what each customer owes and what is owed to each supplier, in TRY. Sales
 * invoices are issued from confirmed orders and supplier invoices recorded against placed purchase orders; collections
 * and payments settle the accounts. Nothing here can be edited or deleted afterwards.
 */
final class AccountsScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(AccountsScreens.class).node("accounts");
    private final RegulonDesktop app;
    AccountsScreens(RegulonDesktop app) { this.app = app; }

    private record Data(List<PartyAccount> customers, List<PartyAccount> suppliers, List<Invoice> invoices) { }

    void show() {
        var content = app.page("Invoices & Accounts", "Sales invoices from confirmed orders, supplier invoices, collections and payments. Balances are in TRY.");
        boolean manage = app.can(Permission.MANAGE_ACCOUNTS);
        var invoice = button("+ Sales invoice", "primary", this::issueSalesInvoice); invoice.setId("accounts-invoice");
        var collect = button("Record collection", "secondary", this::recordCollection); collect.setId("accounts-collect");
        var supplierInvoice = button("Supplier invoice", "secondary", this::recordSupplierInvoice); supplierInvoice.setId("accounts-supplier-invoice");
        var pay = button("Record payment", "secondary", this::recordPayment); pay.setId("accounts-pay");
        visible(manage, invoice, collect, supplierInvoice, pay);
        app.headerActions(content, invoice, collect, supplierInvoice, pay);
        var b = app.backend(); var s = app.session();
        app.run(() -> new Data(b.accounting().customerAccounts(s), b.accounting().supplierAccounts(s), b.accounting().invoices(s, null)), data -> render(content, data));
    }

    private void reload() { app.navigate("Invoices & Accounts"); }

    private void render(VBox content, Data data) {
        long receivable = data.customers().stream().mapToLong(PartyAccount::balanceMinor).filter(v -> v > 0).sum();
        long payable = data.suppliers().stream().mapToLong(PartyAccount::balanceMinor).filter(v -> v > 0).sum();
        long open = data.customers().stream().filter(a -> a.balanceMinor() > 0).count();
        var month = java.time.LocalDate.now().withDayOfMonth(1).toString();
        long billed = data.invoices().stream().filter(i -> i.kind() == InvoiceKind.SALES && i.issuedAt().compareTo(month) >= 0).mapToLong(Invoice::totalMinor).sum();
        content.getChildren().add(kpis(
                kpi("Receivables", Display.lira(receivable), open + " customer(s) with an open balance"),
                kpi("Payables", Display.lira(payable), data.suppliers().stream().filter(a -> a.balanceMinor() > 0).count() + " supplier(s) to pay"),
                kpi("Invoiced this month", Display.lira(billed), "sales invoices incl. VAT")));
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Customers", "Suppliers", "Invoices"));
        var body = new VBox(14);
        Runnable switchView = () -> body.getChildren().setAll(switch ((String) group.getSelectedToggle().getUserData()) {
            case "Suppliers" -> accounts(data.suppliers(), false);
            case "Invoices" -> invoices(data.invoices());
            default -> accounts(data.customers(), true);
        });
        group.selectedToggleProperty().addListener((o, a, n) -> { if (n != null) switchView.run(); });
        switchView.run();
        var box = new VBox(14, heading("Accounts", holder), body); box.getStyleClass().add("panel");
        content.getChildren().add(box);
    }

    // ------------------------------------------------------------------ accounts and ledger

    private Node accounts(List<PartyAccount> accounts, boolean customers) {
        var table = new TableView<PartyAccount>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(44);
        table.getColumns().add(wide(col(customers ? "Customer" : "Supplier", a -> a.code() + " · " + a.name()), 260));
        table.getColumns().add(col(customers ? "Invoiced" : "Billed to us", a -> Display.lira(a.invoicedMinor())));
        table.getColumns().add(col(customers ? "Collected" : "Paid", a -> Display.lira(a.settledMinor())));
        table.getColumns().add(chip("Balance", a -> Display.lira(a.balanceMinor()), a -> a.balanceMinor() > 0 ? "state-active" : a.balanceMinor() < 0 ? "state-draft" : "state-done"));
        table.getColumns().add(col("Invoices", a -> Integer.toString(a.invoices())));
        table.getColumns().add(col("Last movement", a -> a.lastActivity() == null ? "—" : Display.time(a.lastActivity())));
        table.setPlaceholder(label(customers ? "No customer account yet. Issue a sales invoice or record a collection to open one."
                : "No supplier account yet. Record a supplier invoice or a payment to open one.", "form-hint"));
        table.getItems().setAll(accounts);
        table.setPrefHeight(52 + 44 * Math.max(3, Math.min(8, accounts.size())));
        var ledger = new VBox(10);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, selected) -> {
            if (selected == null) { ledger.getChildren().clear(); return; }
            var b = app.backend(); var s = app.session();
            app.run(() -> customers ? b.accounting().customerLedger(s, selected.partyId()) : b.accounting().supplierLedger(s, selected.partyId()),
                    entries -> ledger.getChildren().setAll(ledger(selected, entries, customers)));
        });
        if (!accounts.isEmpty()) table.getSelectionModel().selectFirst();
        var export = ExportActions.buttons(app, customers ? "Customer accounts" : "Supplier accounts", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of(customers ? "Customer" : "Supplier", "Invoiced", customers ? "Collected" : "Paid", "Balance", "Invoices"));
            for (var a : table.getItems()) rows.add(List.of(a.code() + " " + a.name(), Display.amountText(a.invoicedMinor()), Display.amountText(a.settledMinor()),
                    Display.amountText(a.balanceMinor()), Integer.toString(a.invoices())));
            return rows;
        });
        return new VBox(12, FloorKit.actions(export), table, hint(customers
                ? "Balance = invoiced − collected. A positive balance is still to be collected; a negative one is an advance from the customer."
                : "Balance = billed − paid. A positive balance is still to be paid; a negative one is an advance to the supplier."), ledger);
    }

    /** Movements of one account, oldest first, with the running balance. */
    private Node ledger(PartyAccount account, List<LedgerEntry> entries, boolean customers) {
        var rows = new ArrayList<Map.Entry<LedgerEntry, Long>>(); long running = 0;
        for (var e : entries) { running += customers ? e.debitMinor() - e.creditMinor() : e.creditMinor() - e.debitMinor(); rows.add(Map.entry(e, running)); }
        var table = new TableView<Map.Entry<LedgerEntry, Long>>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(40);
        table.getColumns().add(fixed(col("Date", r -> Display.time(r.getKey().occurredAt())), 150));
        table.getColumns().add(col("Movement", r -> switch (r.getKey().type()) {
            case SALES_INVOICE -> "Sales invoice"; case COLLECTION -> "Collection"; case PURCHASE_INVOICE -> "Supplier invoice"; case PAYMENT -> "Payment"; }));
        table.getColumns().add(col("Reference", r -> r.getKey().reference()));
        table.getColumns().add(wide(col("Description", r -> r.getKey().description().isEmpty() ? "—" : r.getKey().description()), 240));
        table.getColumns().add(col("Debit", r -> r.getKey().debitMinor() == 0 ? "" : Display.lira(r.getKey().debitMinor())));
        table.getColumns().add(col("Credit", r -> r.getKey().creditMinor() == 0 ? "" : Display.lira(r.getKey().creditMinor())));
        table.getColumns().add(col("Balance", r -> Display.lira(r.getValue())));
        table.getColumns().add(col("By", r -> r.getKey().recordedBy()));
        table.getItems().setAll(rows);
        table.setPrefHeight(48 + 40 * Math.max(2, Math.min(10, rows.size())));
        return panel("Account statement · " + account.name(), table);
    }

    private Node invoices(List<Invoice> invoices) {
        var table = new TableView<Invoice>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(44);
        table.getColumns().add(fixed(col("Invoice", Invoice::invoiceNumber), 130));
        table.getColumns().add(fixed(chip("Kind", i -> i.kind() == InvoiceKind.SALES ? "Sales" : "Supplier", i -> i.kind() == InvoiceKind.SALES ? "state-active" : "state-draft"), 110));
        table.getColumns().add(wide(col("Customer / supplier", Invoice::partyName), 200));
        table.getColumns().add(col("Order", Invoice::orderNumber));
        table.getColumns().add(col("Net", i -> Display.lira(i.netMinor())));
        table.getColumns().add(col("VAT", i -> Display.lira(i.vatMinor()) + " (" + Display.percentText(i.vatBp()) + "%)"));
        table.getColumns().add(col("Total", i -> Display.lira(i.totalMinor())));
        table.getColumns().add(col("Order currency", i -> i.documentNetMinor() == null ? "mixed" : Display.money(i.documentNetMinor(), i.documentCurrency()) + " net"));
        table.getColumns().add(col("Issued", i -> Display.time(i.issuedAt()) + " · " + i.issuedBy()));
        table.setPlaceholder(label("No invoices yet.", "form-hint"));
        table.getItems().setAll(invoices);
        table.setPrefHeight(52 + 44 * Math.max(3, Math.min(12, invoices.size())));
        var export = ExportActions.buttons(app, "Invoices", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Invoice", "Kind", "Customer / supplier", "Order", "Net TRY", "VAT %", "VAT TRY", "Total TRY", "Order currency", "Order net", "Issued", "By", "Notes"));
            for (var i : table.getItems()) rows.add(List.of(i.invoiceNumber(), i.kind().name(), i.partyName(), i.orderNumber(), Display.amountText(i.netMinor()),
                    Display.percentText(i.vatBp()), Display.amountText(i.vatMinor()), Display.amountText(i.totalMinor()), i.documentCurrency(),
                    i.documentNetMinor() == null ? "" : Display.amountText(i.documentNetMinor()), Display.time(i.issuedAt()), i.issuedBy(), i.notes()));
            return rows;
        });
        return new VBox(12, FloorKit.actions(export), table);
    }

    // ------------------------------------------------------------------ invoices

    private record OrderChoice(long id, String number, String party) { String title() { return number + " · " + party; } }

    private void issueSalesInvoice() {
        app.run(() -> {
            var choices = new ArrayList<OrderChoice>();
            for (var row : app.backend().orders().register(app.session()))
                if (row.order().status() != OrderStatus.DRAFT && row.order().status() != OrderStatus.CANCELLED && row.valueBaseMinor() != null
                        && app.backend().accounting().invoiceForOrder(app.session(), InvoiceKind.SALES, row.order().id()).isEmpty())
                    choices.add(new OrderChoice(row.order().id(), row.order().orderNumber(), row.customer()));
            return choices;
        }, choices -> pickAndIssue(InvoiceKind.SALES, choices, "No confirmed, priced order is waiting for an invoice."));
    }

    private void recordSupplierInvoice() {
        app.run(() -> {
            var choices = new ArrayList<OrderChoice>();
            for (var row : app.backend().purchasing().overview(app.session()).orders())
                if (row.order().status() != PurchaseStatus.DRAFT && row.order().status() != PurchaseStatus.CANCELLED
                        && app.backend().accounting().invoiceForOrder(app.session(), InvoiceKind.PURCHASE, row.order().id()).isEmpty())
                    choices.add(new OrderChoice(row.order().id(), row.order().orderNumber(), row.supplier()));
            return choices;
        }, choices -> pickAndIssue(InvoiceKind.PURCHASE, choices, "No placed purchase order is waiting for a supplier invoice."));
    }

    private void pickAndIssue(InvoiceKind kind, List<OrderChoice> choices, String none) {
        if (choices.isEmpty()) { app.showNotice(none); return; }
        boolean sales = kind == InvoiceKind.SALES;
        new EntryForm(app.window(), sales ? "New sales invoice" : "Record supplier invoice")
                .pick("order", sales ? "Order" : "Purchase order", choices, OrderChoice::title)
                .show().ifPresent(v -> {
                    var order = v.choice("order", OrderChoice.class);
                    app.run(() -> app.backend().accounting().preview(app.session(), kind, order.id()), preview -> confirmInvoice(preview));
                });
    }

    /** Shows the lines and TRY amounts, then asks for the number, VAT rate and notes. */
    private void confirmInvoice(InvoicePreview preview) {
        if (preview.problem() != null) { app.showNotice(preview.problem() + "."); return; }
        boolean sales = preview.kind() == InvoiceKind.SALES;
        var lines = new StringBuilder();
        for (var line : preview.lines().stream().limit(8).toList())
            lines.append(line.item()).append(" · ").append(sales ? Display.number(line.quantity()) + " pcs" : Display.quantity(line.quantity()))
                    .append(" · ").append(Display.money(line.amountMinor(), line.currency())).append(" = ").append(Display.lira(line.netMinor())).append('\n');
        if (preview.lines().size() > 8) lines.append("… and ").append(preview.lines().size() - 8).append(" more line(s)\n");
        var form = new EntryForm(app.window(), (sales ? "Sales invoice - " : "Supplier invoice - ") + preview.orderNumber())
                .note(preview.partyName() + "\n" + lines + "Net " + Display.lira(preview.netMinor()) + " at the exchange rate locked on the order. "
                        + "The invoice and its account entry cannot be changed afterwards, and the order can no longer be cancelled.");
        if (sales) form.text("number", "Invoice number (blank = next INV number)", "");
        else form.text("number", "Supplier's invoice number", "");
        form.text("vat", "VAT %", "20").text("notes", "Notes (optional)", "").show().ifPresent(v -> {
            Integer vat;
            try { vat = Display.basisPoints(v.text("vat"), false); } catch (RuntimeException invalid) { vat = null; }
            if (vat == null) { app.showNotice("Enter the VAT rate as a percentage, e.g. 20."); return; }
            int vatBp = vat; String number = v.text("number"), notes = v.text("notes"), key = UUID.randomUUID().toString();
            app.run(() -> sales ? app.backend().accounting().issueSalesInvoice(app.session(), key, number, preview.orderId(), vatBp, notes)
                            : app.backend().accounting().recordPurchaseInvoice(app.session(), key, number, preview.orderId(), vatBp, notes),
                    invoice -> { app.showNotice("Invoice " + invoice.invoiceNumber() + " · " + Display.lira(invoice.totalMinor()) + " posted to " + invoice.partyName() + "."); reload(); });
        });
    }

    // ------------------------------------------------------------------ collections and payments

    private void recordCollection() {
        app.run(() -> app.backend().customers().list(app.session()), customers -> {
            if (customers.isEmpty()) { app.showNotice("Create a customer first (Master Data)."); return; }
            new EntryForm(app.window(), "Record collection").pick("party", "Customer", customers, (Customer c) -> c.code() + " · " + c.name())
                    .text("amount", "Amount (TRY)", "").text("reference", "Reference (e.g. bank transfer no.)", "").text("description", "Description (optional)", "")
                    .show().ifPresent(v -> settle(true, v.choice("party", Customer.class).id(), v));
        });
    }

    private void recordPayment() {
        app.run(() -> app.backend().suppliers().list(app.session()), suppliers -> {
            if (suppliers.isEmpty()) { app.showNotice("Create a supplier first (Master Data)."); return; }
            new EntryForm(app.window(), "Record payment").pick("party", "Supplier", suppliers, (Supplier s) -> s.code() + " · " + s.name())
                    .text("amount", "Amount (TRY)", "").text("reference", "Reference (e.g. bank transfer no.)", "").text("description", "Description (optional)", "")
                    .show().ifPresent(v -> settle(false, v.choice("party", Supplier.class).id(), v));
        });
    }

    private void settle(boolean collection, long party, EntryForm.Values v) {
        long amount;
        try { amount = v.money("amount"); } catch (RuntimeException invalid) { app.showNotice("Enter the amount in TRY with at most two decimals."); return; }
        String reference = v.text("reference"), description = v.text("description"), key = UUID.randomUUID().toString();
        app.run(() -> collection ? app.backend().accounting().recordCollection(app.session(), key, party, reference, amount, description)
                        : app.backend().accounting().recordPayment(app.session(), key, party, reference, amount, description),
                entry -> { app.showNotice((collection ? "Collection of " : "Payment of ") + Display.lira(amount) + " recorded for " + entry.partyName() + "."); reload(); });
    }
}
