package com.regulon.desktop;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.demo.ErpDemo;
import com.regulon.inventory.domain.Warehouse;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.reporting.domain.InventoryBalance;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.Set;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/** JavaFX adapter. All service calls run on one background worker, outside the FX thread. */
public final class RegulonDesktop extends Application {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Stage stage;
    private StackPane root;
    private Label message;
    private BorderPane shell;
    private Backend backend;
    private DesktopQueries queries;
    private Session session;
    private DatabaseConfig config;
    private String username;
    private boolean demo;
    private boolean closing;
    private String section;
    private long viewVersion;
    private Set<Permission> permissions = Set.of();
    private ProductImages images;
    private ModuleScreens modules;
    private ProductCatalog catalog;
    private Label topbarTitle;
    private final List<Button> navigation = new ArrayList<>();

    public static void main(String[] args) { launch(args); }

    @Override public void start(Stage stage) {
        var database = getParameters().getNamed().getOrDefault("database", System.getenv().getOrDefault("REGULON_DATABASE", ""));
        open(stage, database.isBlank() ? DatabaseConfig.defaultConfig() : new DatabaseConfig(Path.of(database), 5000));
    }

    void open(Stage stage, DatabaseConfig configuration) {
        this.stage = stage;
        config = configuration;
        images = new ProductImages(config.file());
        stage.setTitle("REGULON - Textile Production Management");
        stage.setMinWidth(1120); stage.setMinHeight(740);
        root = new StackPane();
        var scene = new Scene(root, 1440, 900);
        scene.getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        stage.setScene(scene);
        login();
        stage.show();
    }

    private void login() {
        viewVersion++;
        var title = label("Welcome back", "login-title");
        var subtitle = label("Sign in to continue to your workspace.", "muted");
        var modes = new ToggleGroup();
        var signIn = new ToggleButton("Sign in");
        var setup = new ToggleButton("Initial setup");
        var sample = new ToggleButton("Demo workspace");
        sample.setId("demo-mode");
        for (var radio : List.of(signIn, setup, sample)) { radio.setToggleGroup(modes); radio.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(radio, Priority.ALWAYS); }
        signIn.setSelected(true);
        var user = new TextField(); user.setPromptText("Username"); user.setId("username");
        var password = new PasswordField(); password.setPromptText("Password"); password.setId("password");
        var repeat = new PasswordField(); repeat.setPromptText("Confirm password"); repeat.setId("password-repeat");
        repeat.setVisible(false); repeat.setManaged(false);
        var hint = label("Choose Initial setup to create a new workspace.", "form-hint");
        hint.setWrapText(true);
        var submit = button("Sign in", "primary", () -> {
            boolean create = setup.isSelected(), example = sample.isSelected();
            if ((create || example) && !password.getText().equals(repeat.getText())) {
                message.setText("Passwords do not match."); return;
            }
            String account = example ? ErpDemo.ADMIN_USERNAME : user.getText().strip();
            char[] secret = password.getText().toCharArray();
            password.clear(); repeat.clear();
            DatabaseConfig selected = example
                    ? new DatabaseConfig(config.file().getParent().resolve("demos").resolve("demo-" + UUID.randomUUID() + ".db"), 5000)
                    : config;
            run(() -> {
                try {
                    if (example) ErpDemo.run(selected, secret);
                    var connected = Backend.initialize(selected);
                    if (create) connected.auth().bootstrapAdmin(account, secret);
                    var active = connected.auth().authenticate(account, secret);
                    return new LoginResult(connected, active, selected, account, example || demo, connected.auth().permissions(active));
                } finally { Arrays.fill(secret, '\0'); }
            }, result -> {
                backend = result.backend(); session = result.session(); config = result.config();
                username = result.username(); demo = result.demo(); queries = new DesktopQueries(backend); permissions = result.permissions();
                images = new ProductImages(config.file()); modules = new ModuleScreens(this); catalog = new ProductCatalog(this);
                openShell();
            });
        });
        submit.setId("login-submit"); submit.setDefaultButton(true); submit.setMaxWidth(Double.MAX_VALUE);
        modes.selectedToggleProperty().addListener((obs, old, selected) -> {
            boolean example = sample.isSelected(), first = setup.isSelected();
            if (selected == null) { signIn.setSelected(true); return; }
            title.setText(example ? "Explore the demo" : first ? "Create your administrator" : "Welcome back");
            user.setDisable(example); user.setText(example ? ErpDemo.ADMIN_USERNAME : "");
            password.clear(); repeat.clear();
            repeat.setVisible(example || first); repeat.setManaged(example || first);
            submit.setText(example ? "Create demo workspace" : first ? "Create administrator account" : "Sign in");
            hint.setText(example ? "A sample 500-shirt workflow will be created in a separate database. Choose a password with 12–128 characters."
                    : first ? "For the first administrator account only. Choose a password with 12–128 characters."
                    : "Enter your existing username and password.");
            message.setText("");
        });
        message = label("", "error"); message.setWrapText(true);
        var location = label("Workspace - " + config.file().getFileName(), "path-label"); location.setTooltip(new Tooltip(config.file().toString()));
        var restoreBtn = button("Restore backup…", "secondary", () -> restoreFromLogin(location));
        var workspaceBar = new HBox(10, location, new Region(), restoreBtn);
        HBox.setHgrow(workspaceBar.getChildren().get(1), Priority.ALWAYS);
        workspaceBar.setAlignment(Pos.CENTER_LEFT);
        var tabs = new HBox(4, signIn, setup, sample); tabs.getStyleClass().add("login-modes");
        var form = new VBox(16, label("SIGN IN TO YOUR WORKSPACE", "eyebrow"), title, subtitle, tabs,
                field("Username", user), field("Password", password), repeat, hint, submit, message, workspaceBar);
        form.setMaxWidth(540); form.setMaxHeight(Region.USE_PREF_SIZE); form.setPadding(new Insets(32, 40, 32, 40));
        root.getChildren().setAll(LoginPresentation.create(form));
    }

    private void restoreFromLogin(Label locationLabel) {
        var openChooser = new javafx.stage.FileChooser();
        openChooser.setTitle("Select REGULON backup (.db) to restore");
        openChooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("REGULON Backup (*.db)", "*.db"));
        var sourceFile = openChooser.showOpenDialog(stage);
        if (sourceFile == null) return;
        var saveChooser = new javafx.stage.FileChooser();
        saveChooser.setTitle("Choose new workspace file for restored backup");
        if (config.file().getParent() != null && java.nio.file.Files.isDirectory(config.file().getParent())) {
            saveChooser.setInitialDirectory(config.file().getParent().toFile());
        }
        saveChooser.setInitialFileName("restored-" + java.time.LocalDate.now() + "-" + System.currentTimeMillis() + ".db");
        saveChooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("SQLite Workspace (*.db)", "*.db"));
        var targetFile = saveChooser.showSaveDialog(stage);
        if (targetFile == null) return;
        Path backupPath = sourceFile.toPath();
        Path destinationPath = targetFile.toPath();
        run(() -> {
            Path restored = com.regulon.common.infrastructure.database.SqliteSnapshots.restore(
                    backupPath, new DatabaseConfig(destinationPath, 5000));
            ProductImages.copyAssets(backupPath, restored);
            return restored;
        }, restored -> {
            config = new DatabaseConfig(restored, 5000);
            images = new ProductImages(config.file());
            demo = false;
            locationLabel.setText("Workspace - " + config.file().getFileName());
            locationLabel.setTooltip(new Tooltip(config.file().toString()));
            showNotice("Backup and product photos restored to " + restored.getFileName() + ". Sign in with an account from that backup.");
        });
    }

    private record LoginResult(Backend backend, Session session, DatabaseConfig config, String username, boolean demo, Set<Permission> permissions) { }

    private void openShell() {
        shell = new BorderPane();
        var nav = new VBox(10); nav.getStyleClass().add("sidebar"); nav.setPrefWidth(224); nav.setMinWidth(224);
        var logo = new HBox(10, Icons.brand(), new VBox(2, label("REGULON", "logo"), label("Your production workspace", "logo-caption"))); logo.setAlignment(Pos.CENTER_LEFT);
        VBox.setMargin(logo, new Insets(2, 0, 10, 0));
        nav.getChildren().addAll(logo, label("OVERVIEW", "nav-caption"));
        var items = new VBox(1); navigation.clear();
        for (String name : List.of("Home", "Products", "Orders", "Material Requirements", "Purchasing", "Inventory & Warehouses", "Production Planning", "Cutting", "Sewing", "Quality Control", "Costing", "Invoicing & Ledger", "Shipments", "Reports", "Model & Collections", "Warehouse Transfers", "Returns & Rework", "Subcontracting", "Delivery Tracking", "Activity History", "Master Data", "Administration", "Settings")) {
            if ((name.equals("Administration") || name.equals("Settings")) && !permissions.contains(Permission.MANAGE_USERS)) continue;
            if (name.equals("Production Planning")) items.getChildren().add(label("PRODUCTION OPERATIONS", "nav-group"));
            if (name.equals("Reports")) items.getChildren().add(label("WORKSPACE", "nav-group"));
            var item = button(name, "nav-button", () -> navigate(name)); item.setMaxWidth(Double.MAX_VALUE); item.setGraphic(Icons.of(name)); item.setGraphicTextGap(10);
            item.setId(switch (name) { case "Home" -> "nav-home"; case "Orders" -> "nav-orders"; case "Production Planning" -> "nav-production"; case "Inventory & Warehouses" -> "nav-inventory"; case "Invoicing & Ledger" -> "nav-accounting"; case "Model & Collections" -> "nav-collections"; case "Warehouse Transfers" -> "nav-transfers"; case "Returns & Rework" -> "nav-returns"; case "Subcontracting" -> "nav-subcontract"; case "Delivery Tracking" -> "nav-delivery"; case "Activity History" -> "nav-activity"; default -> "nav-" + ModuleScreens.key(name); });
            items.getChildren().add(item); navigation.add(item);
        }
        var navScroll = new ScrollPane(items); navScroll.setFitToWidth(true); navScroll.getStyleClass().add("nav-scroll"); VBox.setVgrow(navScroll, Priority.ALWAYS);
        nav.getChildren().addAll(navScroll, new Separator(), label(demo ? "DEMO WORKSPACE" : "LOCAL WORKSPACE", "brand-caption"),
                button("Change password", "nav-button", () -> modules.changeOwnPassword()),
                button("Sign out", "nav-button", this::logout));
        shell.setLeft(nav);
        var jump = new ComboBox<String>(); jump.setPromptText("Jump to module…"); jump.setPrefWidth(240);
        jump.getItems().setAll(navigation.stream().map(Button::getText).toList());
        jump.setOnAction(event -> { if (jump.getValue() != null) navigate(jump.getValue()); });
        var topSpace = new Region(); HBox.setHgrow(topSpace, Priority.ALWAYS);
        var account = new HBox(9, label(username.substring(0, 1).toUpperCase(java.util.Locale.ROOT), "avatar"), label(username, "topbar-user")); account.setAlignment(Pos.CENTER_LEFT);
        topbarTitle = label("Your digital production workspace", "topbar-title");
        var topbar = new HBox(18, topbarTitle, topSpace, jump, account);
        topbar.setAlignment(Pos.CENTER_LEFT); topbar.getStyleClass().add("topbar"); var workArea = new BorderPane(); workArea.setTop(topbar); var frame = new BorderPane(); frame.setLeft(nav); frame.setCenter(workArea); shell = workArea;
        message = label("", "error"); message.setWrapText(true); message.setPadding(new Insets(8, 28, 12, 28));
        message.managedProperty().bind(message.textProperty().isNotEmpty()); message.visibleProperty().bind(message.managedProperty());
        shell.setBottom(message);
        root.getChildren().setAll(frame);
        refreshCompanyTitle();
        navigate("Home");
    }

    void refreshCompanyTitle() {
        if (backend == null || session == null || topbarTitle == null) return;
        worker.submit(() -> {
            try {
                var settings = backend.settings().get(session);
                Platform.runLater(() -> {
                    if (!closing && topbarTitle != null) {
                        String contact = settings.companyContact().isBlank() ? "" : " · " + settings.companyContact();
                        topbarTitle.setText(settings.companyName() + contact);
                    }
                });
            } catch (Exception ignored) { }
        });
    }

    void navigate(String name) {
        section = name; viewVersion++; message.setText("");
        navigation.stream()
                .forEach(b -> { b.getStyleClass().remove("nav-active"); if (b.getText().equals(name)) b.getStyleClass().add("nav-active"); });
        switch (name) {
            case "Activity History" -> new ActivityScreens(this).show();
            case "Reports" -> new ReportCenter(this).show();
            case "Home" -> dashboard();
            case "Orders" -> orders();
            case "Production Planning" -> productions(0);
            case "Inventory & Warehouses" -> inventory();
            case "Products" -> catalog.show();
            case "Model & Collections" -> new CollectionReturnScreens(this).collections();
            case "Warehouse Transfers" -> new TransferSubcontractScreens(this).transfers();
            case "Returns & Rework" -> new CollectionReturnScreens(this).returns();
            case "Subcontracting" -> new TransferSubcontractScreens(this).subcontract();
            case "Delivery Tracking" -> new FulfillmentScreens(this).showShipments();
            case "Invoicing & Ledger" -> new AccountingScreens(this).show();
            default -> modules.show(name);
        }
    }

    VBox page(String title, String description) {
        var heading = new VBox(5, label("REGULON / " + section.toUpperCase(java.util.Locale.forLanguageTag("en-US")), "eyebrow"),
                label(title, "page-title"), label(description, "muted"));
        var spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        var badge = label(demo ? "Demo workspace" : "Local workspace", "badge");
        badge.setTooltip(new Tooltip(config.file().toString()));
        var header = new HBox(16, heading, spacer, badge, button("Refresh", "secondary", () -> navigate(section))); header.setAlignment(Pos.TOP_LEFT);
        header.getStyleClass().add("page-header");
        var content = new VBox(20, header); content.setPadding(new Insets(26, 30, 30, 30));
        var scroll = new ScrollPane(content); scroll.setFitToWidth(true); scroll.getStyleClass().add("workspace");
        shell.setCenter(scroll);
        return content;
    }

    private void dashboard() {
        var content = page("Operations center", "Track orders, manage production and move work forward.");
        run(() -> queries.workspace(session), data -> {
            var counts = new HBox(12, workspaceCount("Products", data.products(), "Products"), workspaceCount("Open orders", data.activeOrders(), "Orders"),
                    workspaceCount("Production order", data.productions(), "Production Planning"), workspaceCount("Warehouse", data.warehouses(), "Inventory & Warehouses"));
            counts.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
            var recent = orderTable(); recent.setId("dashboard-orders"); recent.setPrefHeight(300); recent.setMinHeight(180);
            var search = new TextField(); search.setId("dashboard-search"); search.setPromptText("Search orders or customers…"); HBox.setHgrow(search, Priority.ALWAYS);
            var activeOnly = new ToggleButton("Open orders only"); activeOnly.setId("dashboard-active");
            var inspector = new VBox(12); inspector.getStyleClass().add("order-inspector");
            var open = button("Open order details  ->", "secondary", () -> orderDetail(recent.getSelectionModel().getSelectedItem().order().id()));
            open.disableProperty().bind(recent.getSelectionModel().selectedItemProperty().isNull());
            open.setMaxWidth(Double.MAX_VALUE);
            recent.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> {
                inspector.getChildren().setAll(label("SELECTED ORDER", "eyebrow"));
                if (row == null) inspector.getChildren().add(note("Select an order from the list."));
                else {
                    var customer = label(row.customer(), "inspector-value"); customer.setWrapText(true);
                    inspector.getChildren().addAll(label(row.order().orderNumber(), "inspector-title"), customer, label(Display.status(row.order().status()), "status-chip"));
                }
                inspector.getChildren().add(open);
            });
            Runnable filter = () -> {
                var locale = java.util.Locale.forLanguageTag("en-US"); String term = search.getText().strip().toLowerCase(locale);
                recent.getItems().setAll(data.orders().stream().filter(r -> !activeOnly.isSelected() || (r.order().status() != OrderStatus.CANCELLED && r.order().status() != OrderStatus.FULFILLED))
                        .filter(r -> (r.order().orderNumber() + " " + r.customer()).toLowerCase(locale).contains(term))
                        .sorted(java.util.Comparator.comparingLong((DesktopQueries.OrderRow r) -> r.order().id()).reversed()).toList());
                if (!recent.getItems().isEmpty()) recent.getSelectionModel().selectFirst();
                else inspector.getChildren().setAll(label("SELECTED ORDER", "eyebrow"), note("No orders match your search."), open);
            };
            search.textProperty().addListener((o,a,b) -> filter.run()); activeOnly.selectedProperty().addListener((o,a,b) -> filter.run());
            recent.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !recent.getSelectionModel().isEmpty()) open.fire(); });
            var orderPanel = panel("Recent orders", recent); orderPanel.setMinWidth(0); HBox.setHgrow(orderPanel, Priority.ALWAYS);
            var newProduct = button("+ New product", "primary", () -> catalog.editor(null)); newProduct.setVisible(can(Permission.MANAGE_PRODUCTS)); newProduct.setManaged(newProduct.isVisible());
            var newOrder = button("+ New order", "primary", modules::createOrder); newOrder.setVisible(can(Permission.MANAGE_ORDERS)); newOrder.setManaged(newOrder.isVisible());
            var toolbar = new HBox(10, search, activeOnly, newProduct, newOrder); toolbar.getStyleClass().add("operation-toolbar");
            var queue = panel("Order status"); queue.setSpacing(5);
            for (var status : List.of(OrderStatus.DRAFT, OrderStatus.CONFIRMED, OrderStatus.IN_PRODUCTION, OrderStatus.PARTIALLY_FULFILLED, OrderStatus.FULFILLED)) {
                long total = data.orders().stream().filter(r -> r.order().status() == status).count();
                var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
                var row = new HBox(8, label(Display.status(status), "product-caption"), space, label(Display.number(total), "queue-count")); row.getStyleClass().add("queue-row"); queue.getChildren().add(row);
            }
            var side = new VBox(14, inspector, queue); side.setMinWidth(225); side.setPrefWidth(265);
            var flow = new HBox(12);
            for (var step : new String[][] {{"01", "Material Requirements", "Calculate requirements"}, {"02", "Production Planning", "Open production orders"}, {"03", "Quality Control", "Record inspection results"}, {"04", "Shipments", "Track shipments"}}) {
                var copy = new VBox(6, label(step[0] + " / " + step[1], "workflow-title"), label(step[2], "workflow-copy"));
                var action = button("", "workflow-launcher", () -> navigate(step[1])); action.setGraphic(copy); action.setMaxWidth(Double.MAX_VALUE); action.setMinWidth(0); HBox.setHgrow(action, Priority.ALWAYS); flow.getChildren().add(action);
            }
            content.getChildren().addAll(counts, toolbar, new HBox(16, orderPanel, side), flow); filter.run();
            content.getChildren().add(new FulfillmentScreens(this).dashboard());
        });
    }

    private HBox metrics(DesktopQueries.OrderDetail detail) {
        var row = new HBox(14, metric("Ordered", detail.ordered()), metric("Quality approved", detail.approved()), metric("Shipped", detail.shipped()), metric("Remaining", detail.remaining()));
        for (var node : row.getChildren()) HBox.setHgrow(node, Priority.ALWAYS);
        return row;
    }
    private void orders() {
        var content = page("Orders", "Search by order number, customer and status; select a row to view its details.");
        var term = new TextField(); term.setPromptText("Search order number…"); HBox.setHgrow(term, Priority.ALWAYS);
        var customer = new ComboBox<com.regulon.customers.domain.Customer>(); customer.getItems().add(null);
        customer.setConverter(new StringConverter<>() {
            @Override public String toString(com.regulon.customers.domain.Customer value) { return value == null ? "All customers" : "#" + value.id() + " · " + value.name(); }
            @Override public com.regulon.customers.domain.Customer fromString(String value) { throw new UnsupportedOperationException(); }
        });
        customer.setPromptText("All customers");
        var status = new ComboBox<OrderStatus>(); status.getItems().add(null); status.getItems().addAll(OrderStatus.values());
        status.setConverter(new StringConverter<>() {
            @Override public String toString(OrderStatus value) { return value == null ? "All statuses" : Display.status(value); }
            @Override public OrderStatus fromString(String value) { throw new UnsupportedOperationException(); }
        });
        status.setPromptText("All statuses");
        var table = orderTable();
        var count = label("", "muted");
        int[] offset = {0};
        var previous = new Button("Previous"); var next = new Button("Next");
        Runnable load = () -> {
            String search = term.getText(); OrderStatus selected = status.getValue();
            Long customerId = customer.getValue() == null ? null : customer.getValue().id();
            run(() -> queries.orders(session, search, customerId, selected, offset[0]), rows -> {
                table.setItems(FXCollections.observableArrayList(rows));
                previous.setDisable(offset[0] == 0); next.setDisable(rows.size() < DesktopQueries.PAGE_SIZE);
                count.setText(rows.isEmpty() ? "No records found" : (offset[0] + 1) + "–" + (offset[0] + rows.size()) + " records");
            });
        };
        var search = button("Search", "primary", () -> { offset[0] = 0; load.run(); });
        term.setOnAction(e -> search.fire());
        previous.setOnAction(e -> { offset[0] -= DesktopQueries.PAGE_SIZE; load.run(); });
        next.setOnAction(e -> { offset[0] += DesktopQueries.PAGE_SIZE; load.run(); });
        var open = button("Open order details  ->", "primary", () -> orderDetail(table.getSelectionModel().getSelectedItem().order().id()));
        open.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !table.getSelectionModel().isEmpty()) open.fire(); });
        var create = button("+ New order", "primary", modules::createOrder); create.setVisible(can(Permission.MANAGE_ORDERS)); create.setManaged(can(Permission.MANAGE_ORDERS));
        content.getChildren().addAll(new HBox(12, term, customer, status, search, create), panel("Order register", table), new HBox(12, previous, next, count, open));
        run(() -> DesktopQueries.all((l, o) -> backend.customers().list(session, l, o)), customers -> {
            customer.getItems().addAll(customers);
            load.run();
        });
    }

    void orderDetail(long id) {
        section = "Orders";
        navigation.forEach(b -> { b.getStyleClass().remove("nav-active"); if (b.getText().equals(section)) b.getStyleClass().add("nav-active"); });
        viewVersion++;
        var content = page("Order Details", "Review order lines, costs and shipments in one place.");
        content.getChildren().add(button("← Back to orders", "secondary", () -> navigate("Orders")));
        run(() -> queries.detail(session, id), detail -> {
            var identity = new HBox(16); identity.setAlignment(Pos.CENTER_LEFT); identity.getStyleClass().add("identity-bar");
            if (!detail.lines().isEmpty()) { var first = detail.lines().getFirst(); identity.getChildren().add(images.thumbnail(first.productId(), first.productCode(), 64)); }
            identity.getChildren().addAll(new VBox(5, label(detail.row().order().orderNumber() + " · " + detail.row().customer(), "section-title"), label(Display.number(detail.ordered()) + " units - " + detail.lines().size() + " order lines", "muted")), label(Display.status(detail.row().order().status()), "status-chip"));
            var costs = detail.costs();
            var prof = detail.profitability();
            var costPane = panel("Sales pricing, costing & profitability summary",
                    label("Net sales (excl. VAT): " + (prof.pricedLineCount() == 0 ? "Not priced" : Display.money(prof.netSalesMinor())
                            + " · VAT: " + Display.money(prof.vatMinor()) + " · Grand total (incl. VAT): " + Display.money(prof.totalSalesMinor())), "section-title"),
                    label("Sales invoice: " + (prof.invoiceIssued() ? prof.invoiceNumber() : "Not issued"), "muted"),
                    label("Estimated production cost: " + (costs.estimatedProductionCount() == 0 ? "Not recorded" : Display.money(costs.estimatedTotalMinor())), "section-title"),
                    label("Recorded actual production cost: " + (costs.materialCostedProductionCount() == 0 && costs.operationEntryCount() == 0
                            ? "Not recorded" : Display.money(costs.actualTotalMinor())), "section-title"),
                    label("Estimated gross profit (Net sales − Est. cost): "
                            + (!prof.fullyPriced() || costs.estimatedProductionCount() == 0 ? "Requires full line pricing & cost estimate"
                                    : Display.money(prof.estimatedProfitMinor())), "section-title"),
                    label("Actual gross profit (Net sales − Actual cost): "
                            + (!prof.fullyPriced() || !prof.actualCostRecorded() ? "Requires full line pricing & actual cost records"
                                    : Display.money(prof.actualProfitMinor()) + " (" + Display.percentBp(prof.actualMarginBp()) + " margin)"), "section-title"),
                    note("Priced order lines: " + prof.pricedLineCount() + " / " + prof.totalLineCount()
                            + " · Cost estimates: " + costs.estimatedProductionCount() + " / " + costs.productionCount()
                            + " production orders · Material cost records: " + costs.materialCostedProductionCount() + " / " + costs.productionCount()
                            + " production orders. Profitability uses net sales excluding VAT."));
            var shipments = table(detail.shipments(), col("Shipments", s -> s.shipmentNumber()),
                    col("Status", s -> Display.status(s.status())), col("Quantity", s -> Display.number(s.items().stream().mapToLong(i -> i.quantity()).sum())),
                    col("Posted (UTC+3)", s -> s.postedAt() == null ? "—" : Display.time(s.postedAt())));
            var history = table(detail.history(), col("Time (UTC+3)", h -> Display.time(h.occurredAt())),
                    col("Previous status", h -> h.fromStatus() == null ? "—" : Display.status(h.fromStatus())),
                    col("New status", h -> Display.status(h.toStatus())));
            var lines = lineTable(detail);
            var production = table(detail.productions(), col("Production order", p -> p.order().productionNumber()), col("Stage", p -> Display.status(p.order().status())), col("Planned", p -> Display.number(p.order().quantity())), col("Sewn", p -> Display.number(p.overview().sewingCompleted())));
            var materials = table(detail.traces(), col("Material", t -> t.materialCode()), col("Unit", t -> Display.unit(detail.units().get(t.materialId()))), col("Lot / roll", t -> t.lotCode() + " / " + t.rollCode()), col("Gross", t -> Display.quantity(t.grossQuantity())), col("Waste", t -> Display.quantity(t.wasteQuantity())));
            var quality = table(detail.productions(), col("Production", p -> p.order().productionNumber()), col("Inspected", p -> Display.number(p.overview().qualityInspected())), col("Accepted", p -> Display.number(p.overview().qualityAccepted())), col("Rejected", p -> Display.number(p.overview().qualityRejected())), col("Pending", p -> Display.number(p.overview().qualityPending())));
            var tabs = new TabPane(tab("Overview", new VBox(14, modules.orderActions(detail.row().order(), lines), panel("Order lines", lines))),
                    tab("Material", panel("Recorded material consumption", materials)), tab("Production", production), tab("Quality", quality), tab("Costing", costPane),
                    tab("Shipments", panel("Shipment register", shipments, note("Posting a shipment does not confirm delivery to the recipient. Drafts are excluded from shipped quantities."))),
                    tab("History", history));
            tabs.getTabs().add(tab("Timeline & Delivery Date", new FulfillmentScreens(this).order(id)));
            content.getChildren().addAll(identity, metrics(detail), tabs);
        });
    }

    private record ProductionDetail(com.regulon.production.domain.ProductionWip wip,
            List<com.regulon.production.domain.ProductionHistory> history) {
    }

    private void productions(int offset) {
        var content = page("Production Planning", "Planned quantities, finite-capacity scheduling, bottleneck analysis and recorded cutting, sewing and quality results.");
        run(() -> queries.productions(session, offset), rows -> {
            var table = table(rows, col("Production order", r -> "#" + r.order().id() + " · " + r.order().productionNumber()),
                    col("Stage", r -> Display.status(r.order().status())), col("Planned", r -> Display.number(r.order().quantity())),
                    col("Cut", r -> Display.number(r.overview().cutCompleted())), col("Sewn", r -> Display.number(r.overview().sewingCompleted())),
                    col("Quality approved", r -> Display.number(r.overview().qualityAccepted())),
                    col("Planned start", r -> r.order().plannedStart().toString()),
                    col("Planned end", r -> r.order().plannedEnd().toString()));
            var detailBox = new VBox(14);
            table.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                detailBox.getChildren().clear();
                if (selected == null) return;
                run(() -> new ProductionDetail(
                        backend.production().wip(session, selected.order().id()),
                        backend.production().history(session, selected.order().id())), detail -> {
                    var wip = detail.wip();
                    var wipSummary = panel("Work-in-progress (WIP) - #" + selected.order().id() + " · " + selected.order().productionNumber(),
                            label("Cutting pending: " + Display.number(wip.cuttingPending())
                                    + " · Awaiting sewing: " + Display.number(wip.awaitingSewing())
                                    + " · Sewing pending: " + Display.number(wip.sewingPending())
                                    + " · Sewing rejected: " + Display.number(wip.sewingRejected())
                                    + " · Quality pending: " + Display.number(wip.qualityPending()), "muted"));
                    var historyTable = table(detail.history(),
                            col("Entry", h -> "#" + h.id()),
                            col("Previous stage", h -> h.fromStatus() == null ? "—" : Display.status(h.fromStatus())),
                            col("New stage", h -> Display.status(h.toStatus())),
                            col("Time (UTC+3)", h -> Display.time(h.occurredAt())));
                    detailBox.getChildren().setAll(wipSummary, panel("Production stage history", historyTable));
                });
            });
            var previous = button("Previous", "secondary", () -> { viewVersion++; productions(offset - DesktopQueries.PAGE_SIZE); });
            var next = button("Next", "secondary", () -> { viewVersion++; productions(offset + DesktopQueries.PAGE_SIZE); });
            previous.setDisable(offset == 0); next.setDisable(rows.size() < DesktopQueries.PAGE_SIZE);
            content.getChildren().addAll(modules.productionActions(table), panel("Production orders", table), new HBox(12, previous, next),
                    detailBox, modules.capacityAndSchedulingPanel(),
                    note("Check completed inspections alongside the quality stage; the stage label alone does not confirm completion."));
        });
    }

    private void inventory() {
        var content = page("Inventory & Warehouses", "Material balances for the selected warehouse.");
        var warehouses = new ComboBox<Warehouse>(); warehouses.setPromptText("Select a warehouse");
        warehouses.setConverter(converter(w -> w.code() + " · " + w.name()));
        var balances = new VBox(16); int[] warehouseOffset = {0};
        var previous = new Button("Previous warehouses"); var next = new Button("Next warehouses");
        Runnable loadWarehouses = () -> run(() -> backend.warehouses().list(session, 50, warehouseOffset[0]), rows -> {
            warehouses.setItems(FXCollections.observableArrayList(rows));
            previous.setDisable(warehouseOffset[0] == 0); next.setDisable(rows.size() < 50);
            if (!rows.isEmpty()) warehouses.getSelectionModel().selectFirst();
            else balances.getChildren().setAll(note("No warehouses on this page."));
        });
        warehouses.valueProperty().addListener((obs, old, selected) -> {
            balances.getChildren().clear(); if (selected != null) loadBalances(selected, 0, balances);
        });
        previous.setOnAction(e -> { warehouseOffset[0] -= 50; loadWarehouses.run(); });
        next.setOnAction(e -> { warehouseOffset[0] += 50; loadWarehouses.run(); });
        content.getChildren().addAll(new HBox(12, warehouses, previous, next), balances);
        loadWarehouses.run();
    }

    private void loadBalances(Warehouse warehouse, int offset, VBox target) {
        run(() -> backend.reports().inventoryBalances(session, warehouse.id(), 50, offset), rows -> {
            var table = table(rows, col("Material code", r -> "#" + r.materialId() + " · " + r.materialCode()), col("Material", InventoryBalance::materialName),
                    col("Unit", r -> switch(r.unit()) { case METER -> "Meter"; case PIECE -> "Piece"; case KILOGRAM -> "Kilogram"; }),
                    col("On hand", r -> Display.quantity(r.physicalQuantity())), col("Reserved", r -> Display.quantity(r.reservedQuantity())),
                    col("Available", r -> Display.quantity(r.availableQuantity())));
            var previous = button("Previous", "secondary", () -> loadBalances(warehouse, offset - 50, target));
            var next = button("Next", "secondary", () -> loadBalances(warehouse, offset + 50, target));
            previous.setDisable(offset == 0); next.setDisable(rows.size() < 50);
            var receipt = button("+ Receive material", "primary", () -> modules.receiveStock(warehouse)); receipt.setVisible(can(Permission.MANAGE_INVENTORY)); receipt.setManaged(can(Permission.MANAGE_INVENTORY));
            var lowStockBox = new VBox(12);
            var lowStockBtn = button("Low-stock check", "secondary", () -> modules.checkLowStock(warehouse, lowStockBox));
            target.getChildren().setAll(new HBox(12, receipt, button("Lots and rolls", "secondary", () -> modules.showLots(warehouse)), lowStockBtn), panel(warehouse.name(), table), new HBox(12, previous, next), lowStockBox);
        });
    }

    private void logout() {
        var currentBackend = backend; var currentSession = session;
        run(() -> { currentBackend.auth().logout(currentSession); return true; }, ignored -> {
            session = null; backend = null; queries = null; login();
        });
    }

    /** Serial work and disabled controls prevent overlapping writes and navigation races. */
    <T> void run(Callable<T> work, Consumer<T> success) {
        long version = viewVersion;
        message.getStyleClass().setAll("label", "error");
        message.setText("");
        root.setDisable(true); stage.getScene().setCursor(javafx.scene.Cursor.WAIT);
        worker.submit(() -> {
            try {
                T value = work.call();
                Platform.runLater(() -> {
                    if (closing) return;
                    root.setDisable(false); stage.getScene().setCursor(javafx.scene.Cursor.DEFAULT);
                    if (version == viewVersion) success.accept(value);
                });
            } catch (Exception failure) {
                Platform.runLater(() -> {
                    if (closing) return;
                    root.setDisable(false); stage.getScene().setCursor(javafx.scene.Cursor.DEFAULT);
                    if (version != viewVersion) return;
                    if (failure instanceof RegulonException known && known.code() == ErrorCode.AUTHENTICATION && session != null) {
                        session = null; backend = null; queries = null; login();
                    }
                    message.setText(Display.error(failure));
                });
            }
        });
    }

    @Override public void stop() {
        closing = true;
        var currentBackend = backend; var currentSession = session;
        if (currentBackend != null && currentSession != null) worker.submit(() -> currentBackend.auth().logout(currentSession));
        worker.shutdown();
    }

    /** Hosts/tests may wait off the FX thread until the final logout has released its database. */
    boolean awaitShutdown() throws InterruptedException {
        return worker.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS);
    }

    private TableView<DesktopQueries.OrderRow> orderTable() {
        var status = new TableColumn<DesktopQueries.OrderRow, OrderStatus>("Status"); status.setMinWidth(155); status.setSortable(false);
        status.setCellValueFactory(row -> new javafx.beans.property.ReadOnlyObjectWrapper<>(row.getValue().order().status()));
        status.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(OrderStatus value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null) { setGraphic(null); return; }
                var chip = label(Display.status(value), "status-chip");
                chip.getStyleClass().add(switch (value) { case FULFILLED -> "state-done"; case CANCELLED -> "state-cancelled"; case DRAFT -> "state-draft"; default -> "state-active"; });
                setGraphic(chip);
            }
        });
        var result = table(List.<DesktopQueries.OrderRow>of(), col("Order no.", r -> r.order().orderNumber()), col("Customer", DesktopQueries.OrderRow::customer));
        result.getColumns().add(status); result.getColumns().add(col("Created (UTC+3)", r -> Display.time(r.order().createdAt()))); return result;
    }
    private TableView<DesktopQueries.LineRow> lineTable(DesktopQueries.OrderDetail detail) {
        var table = table(detail.lines(), col("Variant", DesktopQueries.LineRow::variant),
                col("Ordered", r -> Display.number(r.line().orderedQuantity())), col("Shipped", r -> Display.number(r.line().shippedQuantity())),
                col("Remaining", r -> Display.number(r.line().remainingQuantity())),
                col("Unit price", r -> r.pricing() == null ? "—" : Display.money(r.pricing().unitPriceMinor())),
                col("Disc.", r -> r.pricing() == null ? "—" : Display.percentBp(r.pricing().discountBp())),
                col("VAT", r -> r.pricing() == null ? "—" : Display.percentBp(r.pricing().vatBp())),
                col("Net (TRY)", r -> r.pricing() == null ? "—" : Display.money(r.pricing().netMinor())),
                col("Total (TRY)", r -> r.pricing() == null ? "—" : Display.money(r.pricing().totalMinor())));
        addProductColumn(table, DesktopQueries.LineRow::productId, DesktopQueries.LineRow::productCode, DesktopQueries.LineRow::product, r -> r.line().sku());
        return table;
    }

    <T> void addProductColumn(TableView<T> table, java.util.function.ToLongFunction<T> id, Function<T, String> code, Function<T, String> name, Function<T, String> caption) {
        var column = new TableColumn<T, T>("Product"); column.setMinWidth(230); column.setPrefWidth(280);
        column.setCellValueFactory(row -> new javafx.beans.property.ReadOnlyObjectWrapper<>(row.getValue())); column.setSortable(false);
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty); setText(null);
                if (empty || item == null) { setGraphic(null); return; }
                var row = new HBox(10, images.thumbnail(id.applyAsLong(item), code.apply(item), 40), new VBox(3, label(name.apply(item), "product-name"), label(caption.apply(item), "product-caption")));
                row.setAlignment(Pos.CENTER_LEFT); setGraphic(row);
            }
        });
        table.getColumns().addFirst(column); table.setFixedCellSize(62); table.setPrefHeight(48 + 62 * Math.max(2, Math.min(6, table.getItems().size())));
    }
    static Label label(String text, String style) { var label = new Label(text); label.getStyleClass().add(style); return label; }
    static Label note(String text) { var label = label(text, "note"); label.setWrapText(true); label.setMaxWidth(Double.MAX_VALUE); return label; }
    static VBox field(String title, Node input) { return new VBox(7, label(title, "field-label"), input); }
    private VBox workspaceCount(String title, long value, String destination) {
        var number = label(Display.number(value), "workspace-count");
        var icon = Icons.of(destination); icon.getStyleClass().add("stat-icon"); icon.setMinSize(34, 34); icon.setPrefSize(34, 34); icon.setMaxSize(34, 34);
        var spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        var header = new HBox(10, icon, spacer, label("↗", "stat-arrow")); header.setAlignment(Pos.CENTER_LEFT);
        var valueRow = new HBox(12, number, label(title, "stat-caption")); valueRow.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(8, header, valueRow); box.getStyleClass().addAll("workspace-stat", switch (destination) { case "Products" -> "stat-lilac"; case "Orders" -> "stat-peach"; case "Production Planning" -> "stat-mint"; default -> "stat-blue"; }); box.setMaxWidth(Double.MAX_VALUE);
        box.setOnMouseClicked(event -> navigate(destination)); box.setFocusTraversable(true);
        box.setOnKeyPressed(event -> { if (event.getCode() == javafx.scene.input.KeyCode.ENTER || event.getCode() == javafx.scene.input.KeyCode.SPACE) { navigate(destination); event.consume(); } });
        box.setAccessibleText(title + ": " + Display.number(value) + ". " + destination + " - open module."); return box;
    }
    static Button button(String text, String style, Runnable action) {
        var button = new Button(text); button.getStyleClass().add(style); button.setOnAction(e -> {
            try { action.run(); } catch (RuntimeException invalid) {
                var alert = new Alert(Alert.AlertType.WARNING, "Check the fields and selections. Do not use thousands separators.", ButtonType.OK);
                alert.setHeaderText("Unable to complete the request"); alert.showAndWait();
            }
        }); return button;
    }
    static VBox panel(String title, Node... nodes) {
        var box = new VBox(16); box.getStyleClass().add("panel"); box.getChildren().add(label(title, "section-title")); box.getChildren().addAll(nodes); return box;
    }
    static VBox metric(String title, long value) {
        String iconName = switch (title) { case "Ordered" -> "Orders"; case "Quality approved" -> "Quality Control"; case "Shipped" -> "Shipments"; default -> "Production Planning"; };
        var icon = Icons.of(iconName); icon.getStyleClass().add("metric-icon");
        var spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        var heading = new HBox(8, label(title, "muted"), spacer, icon); heading.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(12, heading, label(Display.number(value) + " units", "metric-value"));
        if (title.equals("Remaining")) box.getStyleClass().add("metric-pending");
        box.getStyleClass().add("metric"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }
    static Tab tab(String title, Node content) { var tab = new Tab(title, content); tab.setClosable(false); return tab; }
    static <T> StringConverter<T> converter(Function<T, String> display) {
        return new StringConverter<>() {
            @Override public String toString(T value) { return value == null ? "" : display.apply(value); }
            @Override public T fromString(String text) { throw new UnsupportedOperationException(); }
        };
    }
    static <T> TableColumn<T, String> col(String title, Function<T, String> display) {
        var column = new TableColumn<T, String>(title); column.setCellValueFactory(row -> new ReadOnlyStringWrapper(display.apply(row.getValue())));
        column.setSortable(false); column.setMinWidth(110); return column;
    }
    @SafeVarargs static <T> TableView<T> table(List<T> items, TableColumn<T, String>... columns) {
        var table = new TableView<T>(FXCollections.observableArrayList(items)); table.getColumns().addAll(columns);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(label("No records yet.", "muted"));
        table.setFixedCellSize(47);
        table.setPrefHeight(52 + 47 * Math.max(2, Math.min(6, items.size())));
        table.itemsProperty().addListener((obs, old, rows) -> table.setPrefHeight(52 + 47 * Math.max(2, Math.min(6, rows.size()))));
        table.setMinHeight(Region.USE_PREF_SIZE);
        return table;
    }

    Backend backend() { return backend; }
    Session session() { return session; }
    Stage window() { return stage; }
    ProductImages images() { return images; }
    boolean can(Permission permission) { return permissions.contains(permission); }
    void showNotice(String text) { message.getStyleClass().setAll("label", "notice"); message.setText(text); }
}
