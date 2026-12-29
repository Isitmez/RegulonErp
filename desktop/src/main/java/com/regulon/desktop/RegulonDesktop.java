package com.regulon.desktop;

import com.regulon.Workspace;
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
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.PauseTransition;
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
import javafx.util.Duration;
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
    private Workspace backend;
    private java.net.URI server;
    boolean central() { return server != null; }
    private DesktopQueries queries;
    private Session session;
    private DatabaseConfig config;
    /** The real workspace: demos are created beside it and signing out of a demo returns to it. */
    private DatabaseConfig home;
    /** Workspace chosen at start (--database); choosing another server opens the same one there. */
    private String startSchema;
    private static final java.util.prefs.Preferences SERVER_PREFS = java.util.prefs.Preferences.userNodeForPackage(RegulonDesktop.class).node("server");
    /** What the Server dialog shows: the values typed last, so that a failed attempt can be corrected. */
    private ServerSettings databaseServer;
    private String username;
    private boolean demo;
    private boolean closing;
    private boolean introShown;
    private String section;
    private long viewVersion;
    private Set<Permission> permissions = Set.of();
    private ProductImages images;
    private ModuleScreens modules;
    private ProductCatalog catalog;
    private final List<Button> navigation = new ArrayList<>();
    private NavIndicator rail;
    private CommandPalette palette;
    private Region busyBar;
    private javafx.animation.Timeline busySweep;
    private int busy;
    private boolean entranceRunning;
    private final List<NavGroup> navGroups = new ArrayList<>();
    private static final String[][] NAV_GROUPS = {
            {"OVERVIEW", "Home", "Products", "Orders"},
            {"SUPPLY CHAIN", "Material Requirements", "Purchasing", "Inventory & Warehouses", "Warehouse Transfers"},
            {"PRODUCTION", "Production Planning", "Cutting", "Sewing", "Shop Floor", "Quality Control", "Subcontracting", "Costing"},
            {"DELIVERY", "Shipments", "Delivery Tracking", "Returns & Rework"},
            {"FINANCE", "Invoices & Accounts"},
            {"WORKSPACE", "Reports", "Model & Collections", "Activity History", "Master Data", "Administration"}};

    /** Section shown above the page title (the sidebar group the module belongs to). */
    private static String groupOf(String name) {
        for (String[] group : NAV_GROUPS) for (int i = 1; i < group.length; i++) if (group[i].equals(name)) return group[0];
        return "WORKSPACE";
    }

    /** A collapsible sidebar group; its open/closed state is remembered between sessions. */
    private static final class NavGroup {
        private static final java.util.prefs.Preferences PREFS = java.util.prefs.Preferences.userNodeForPackage(NavGroup.class).node("nav");
        final String name; final VBox body; final Label chevron; boolean open;
        NavGroup(String name, VBox body, Label chevron) {
            this.name = name; this.body = body; this.chevron = chevron;
            open = PREFS.getBoolean(name, true);
            body.setMinHeight(0);
            var clip = new javafx.scene.shape.Rectangle(); clip.widthProperty().bind(body.widthProperty()); clip.heightProperty().bind(body.heightProperty());
            body.setClip(clip);
            if (!open) { body.setMaxHeight(0); body.setOpacity(0); chevron.setRotate(-90); }
        }
        void toggle() { set(!open); }
        void set(boolean value) {
            if (value == open) return;
            open = value; PREFS.putBoolean(name, open);
            double target = open ? body.prefHeight(body.getWidth()) : 0;
            if (Motion.reduced()) { body.setMaxHeight(open ? Region.USE_COMPUTED_SIZE : 0); body.setOpacity(open ? 1 : 0); chevron.setRotate(open ? 0 : -90); return; }
            body.setMaxHeight(body.getHeight());
            var t = new javafx.animation.Timeline(new javafx.animation.KeyFrame(Duration.millis(open ? 320 : 240),
                    new javafx.animation.KeyValue(body.maxHeightProperty(), target, Motion.EASE_OUT),
                    new javafx.animation.KeyValue(body.opacityProperty(), open ? 1 : 0, Motion.EASE_OUT),
                    new javafx.animation.KeyValue(chevron.rotateProperty(), open ? 0 : -90, Motion.EASE_OUT)));
            t.setOnFinished(e -> { if (open) body.setMaxHeight(Region.USE_COMPUTED_SIZE); });
            t.play();
        }
    }

    public static void main(String[] args) { launch(args); }

    @Override public void start(Stage stage) {
        String address = System.getenv("REGULON_SERVER_URL");
        if (address != null && !address.isBlank()) server = java.net.URI.create(address.strip());
        var database = getParameters().getNamed().getOrDefault("database", System.getenv().getOrDefault("REGULON_DATABASE", ""));
        open(stage, ServerSettings.resolve(SERVER_PREFS, System.getenv("REGULON_DB_URL"), database.isBlank() ? DatabaseConfig.DEFAULT_SCHEMA : database.strip()));
    }

    void open(Stage stage, DatabaseConfig configuration) { open(stage, configuration, 1440, 900); }

    /** Opens the sign-in screen in a scene of the given size (dev tools render 16:9 frames). */
    void open(Stage stage, DatabaseConfig configuration, double width, double height) {
        this.stage = stage;
        config = configuration; home = configuration; startSchema = configuration.schema();
        images = new ProductImages(config);
        stage.setTitle("REGULON - Textile Production Management");
        stage.setMinWidth(1120); stage.setMinHeight(740);
        for (String w : List.of("Regular", "SemiBold", "Bold", "ExtraBold"))
            try (var font = RegulonDesktop.class.getResourceAsStream("fonts/PlusJakartaSans-" + w + ".ttf")) { if (font != null) javafx.scene.text.Font.loadFont(font, 13); } catch (java.io.IOException ignored) { }
        stage.getIcons().setAll(Icons.appIcons());
        root = new StackPane();
        var scene = new Scene(root, width, height);
        scene.getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        Theme.install();
        scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.K && e.isShortcutDown() && palette != null && session != null) {
                if (palette.isOpen()) palette.close(); else palette.open();
                e.consume();
            }
        });
        stage.setScene(scene);
        login();
        stage.show();
    }

    private void login() {
        viewVersion++;
        palette = null; rail = null; busyBar = null; busy = 0;
        if (busySweep != null) { busySweep.stop(); busySweep = null; }
        if (stage.getScene() != null) Theme.workspace(stage.getScene(), false);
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
        var repeatSlot = LoginTransitions.collapsible(repeat); // animates the field and its gap in/out
        var hint = label("Choose Initial setup to create a new workspace.", "form-hint");
        hint.setWrapText(true); hint.setMinHeight(Region.USE_PREF_SIZE); // at the minimum window size the card scrolls instead of cutting the text
        var submit = button("Sign in", "primary", () -> {
            boolean create = setup.isSelected(), example = sample.isSelected();
            if ((create || example) && !password.getText().equals(repeat.getText())) {
                message.setText("Passwords do not match."); return;
            }
            String account = example ? ErpDemo.ADMIN_USERNAME : user.getText().strip();
            char[] secret = password.getText().toCharArray();
            password.clear(); repeat.clear();
            DatabaseConfig selected = example
                    ? home.withSchema(com.regulon.common.infrastructure.database.Workspaces.newName("demo"))
                    : config;
            Callable<LoginResult> work = () -> {
                try {
                    if (example) ErpDemo.run(selected, secret);
                    Workspace connected = central() ? com.regulon.central.RemoteWorkspace.connect(server) : Backend.initialize(selected);
                    if (create && !central()) ((Backend) connected).auth().bootstrapAdmin(account, secret);
                    var active = connected.auth().authenticate(account, secret);
                    return new LoginResult(connected, active, selected, account, example || demo, connected.auth().permissions(active));
                } finally { Arrays.fill(secret, '\0'); }
            };
            Consumer<LoginResult> signedIn = this::adopt;
            if (skipIntro()) { // automated runs: no loading screen, no entrance
                run(work, result -> { signedIn.accept(result); openShell(false); });
                return;
            }
            var loading = LoadingScreen.create(example ? "Building your demo workspace…" : create ? "Creating your administrator account…" : "Signing in…");
            var slowDemo = new PauseTransition(Duration.millis(1500));
            slowDemo.setOnFinished(e -> loading.setStatus("Generating sample orders and production data…"));
            LoginPresentation.showLoading(password, loading);
            if (example) slowDemo.play();
            run(work, result -> {
                slowDemo.stop();
                signedIn.accept(result);
                loading.finish(() -> { if (!closing) openShell(true); });
            }, failure -> {
                slowDemo.stop();
                loading.cancel(() -> LoginPresentation.hideLoading(password, loading, null));
            }, false); // input is blocked by the loading screen; disabling the root would dim it
        });
        submit.setId("login-submit"); submit.setDefaultButton(true); submit.setMaxWidth(Double.MAX_VALUE);
        modes.selectedToggleProperty().addListener((obs, old, selected) -> {
            boolean example = sample.isSelected(), first = setup.isSelected();
            if (selected == null) { signIn.setSelected(true); return; }
            LoginTransitions.swapText(title, example ? "Explore the demo" : first ? "Create your administrator" : "Welcome back");
            user.setDisable(example); user.setText(example ? ErpDemo.ADMIN_USERNAME : "");
            password.clear(); repeat.clear();
            LoginTransitions.reveal(repeat, example || first);
            LoginTransitions.swapText(submit, example ? "Create demo workspace" : first ? "Create administrator account" : "Sign in");
            LoginTransitions.swapText(hint, example ? "A sample 500-shirt workflow will be created in a separate workspace. Choose a password with 12–128 characters."
                    : first ? "For the first administrator account only. Choose a password with 12–128 characters."
                    : "Enter your existing username and password.");
            message.setText("");
        });
        message = label("", "error"); message.setWrapText(true); message.setMinHeight(Region.USE_PREF_SIZE);
        var location = label("Workspace - " + config.schema(), "path-label"); location.setTooltip(new Tooltip(config.describe()));
        // Restoring a backup needs no sign-in: it creates a NEW workspace (with its product photos) and switches to it.
        var restore = button("Restore backup…", "secondary", () -> restoreFromLogin(location)); restore.setId("login-restore");
        var serverButton = button("Server…", "secondary", () -> chooseServer(location)); serverButton.setId("login-server");
        var workspaceSpace = new Region(); HBox.setHgrow(workspaceSpace, Priority.ALWAYS);
        var workspaceBar = new HBox(10, location, workspaceSpace, serverButton, restore); workspaceBar.setAlignment(Pos.CENTER_LEFT);
        var tabs = SegmentedSlider.create(new HBox(4, signIn, setup, sample), modes);
        if (central()) {
            location.setText(server.getHost());
            location.setTooltip(new Tooltip(server.toString()));
            tabs.setVisible(false); tabs.setManaged(false);
            restore.setVisible(false); restore.setManaged(false);
            serverButton.setVisible(false); serverButton.setManaged(false);
            hint.setText("Use the account provided by your administrator.");
        }
        var form = new VBox(16, label("SIGN IN TO YOUR WORKSPACE", "eyebrow"), title, subtitle, tabs,
                field("Username", user), field("Password", password), repeatSlot, hint, submit, message, workspaceBar);
        form.setMaxWidth(540); form.setMaxHeight(Region.USE_PREF_SIZE); form.setPadding(new Insets(32, 40, 32, 40));
        boolean intro = !introShown && !skipIntro(); introShown = true;
        root.getChildren().setAll(LoginPresentation.create(form, intro));
    }

    /** Which PostgreSQL server this computer uses; stored only after a successful connection. */
    private void chooseServer(Label locationLabel) {
        if (!System.getenv().getOrDefault("REGULON_DB_URL", "").isBlank()) {
            showNotice("The REGULON_DB_URL environment variable sets the server on this computer. Remove it to choose a server here."); return;
        }
        if (databaseServer == null) databaseServer = ServerSettings.load(SERVER_PREFS).orElse(ServerSettings.DEFAULTS);
        new EntryForm(stage, "Database server")
                .note("One computer runs the database and the others connect to it over the network. Leave the password empty to keep the current one.")
                .check("local", "Default server on this computer (Docker, port 5433; ignores the fields below)", false)
                .text("host", "Server address", databaseServer.host()).text("port", "Port", databaseServer.port())
                .text("database", "Database", databaseServer.database()).text("user", "User name", databaseServer.user()).secret("password", "Password")
                .show().ifPresent(v -> {
                    if (v.checked("local")) {
                        ServerSettings.forget(SERVER_PREFS); databaseServer = null;
                        openWorkspace(DatabaseConfig.forSchema(startSchema), locationLabel);
                        showNotice("Using the default server on this computer (Docker, port 5433)."); return;
                    }
                    var password = new String(v.secret("password"));
                    var typed = new ServerSettings(v.text("host"), v.text("port"), v.text("database"), v.text("user"), password.isEmpty() ? databaseServer.password() : password);
                    databaseServer = typed;
                    DatabaseConfig target;
                    try { target = typed.config(startSchema); } catch (IllegalArgumentException invalid) { message.setText(invalid.getMessage()); return; }
                    run(() -> com.regulon.common.infrastructure.database.Workspaces.exists(target), ignored -> {
                        typed.save(SERVER_PREFS);
                        openWorkspace(target, locationLabel);
                        showNotice("Connected to " + typed.host() + ". Sign in with an account from that server.");
                    });
                });
    }

    /** Makes a workspace the real one while the sign-in screen is open. */
    private void openWorkspace(DatabaseConfig workspace, Label locationLabel) {
        config = workspace; home = config;
        images = new ProductImages(config);
        demo = false;
        locationLabel.setText("Workspace - " + config.schema());
        locationLabel.setTooltip(new Tooltip(config.describe()));
    }

    private void restoreFromLogin(Label locationLabel) {
        var openChooser = new javafx.stage.FileChooser();
        openChooser.setTitle("Select REGULON backup to restore");
        openChooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("REGULON backup (*.regulon-backup)", "*.regulon-backup"));
        openChooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("All files", "*.*"));
        var sourceFile = openChooser.showOpenDialog(stage);
        if (sourceFile == null) return;
        Path backupPath = sourceFile.toPath();
        var destination = home.withSchema(com.regulon.common.infrastructure.database.Workspaces.newName("restored"));
        boolean encrypted;
        try { encrypted = com.regulon.maintenance.infrastructure.BackupEncryption.isEncrypted(backupPath); }
        catch (java.io.IOException unreadable) { showNotice("The selected backup file cannot be read."); return; }
        if (!encrypted) { restore(backupPath, destination, null, locationLabel); return; } // refused with a clear message (e.g. an old SQLite backup)
        new EntryForm(stage, "Restore encrypted backup")
                .note("Enter the password that was chosen when this backup was created.")
                .secret("password", "Backup password")
                .show().ifPresent(v -> restore(backupPath, destination, v.secret("password"), locationLabel));
    }

    private void restore(Path backupPath, DatabaseConfig destination, char[] password, Label locationLabel) {
        run(() -> {
            try {
                DatabaseConfig restored = com.regulon.maintenance.application.BackupService.restore(backupPath, password, destination);
                ProductImages.copyAssets(backupPath, restored);
                return restored;
            } finally { if (password != null) Arrays.fill(password, '\0'); }
        }, restored -> {
            openWorkspace(restored, locationLabel);
            showNotice("Backup and product photos restored to workspace " + restored.schema() + ". Sign in with an account from that backup.");
        });
    }

    /** Opt-out for automated runs: -Dregulon.skipIntro=true or REGULON_SKIP_INTRO=1|true. */
    private static boolean skipIntro() {
        String env = System.getenv().getOrDefault("REGULON_SKIP_INTRO", "").strip();
        return Boolean.getBoolean("regulon.skipIntro") || env.equals("1") || env.equalsIgnoreCase("true");
    }

    private record LoginResult(Workspace backend, Session session, DatabaseConfig config, String username, boolean demo, Set<Permission> permissions) { }

    /** Takes over a signed-in session (FX thread); the shell is opened separately. */
    private void adopt(LoginResult result) {
        backend = result.backend(); session = result.session(); config = result.config();
        username = result.username(); demo = result.demo(); queries = new DesktopQueries(backend); permissions = result.permissions();
        images = central() ? new ProductImages(backend.products(), session) : new ProductImages(config); modules = new ModuleScreens(this); catalog = new ProductCatalog(this);
    }

    /** Dev tools (screenshot/video tours): adopt an already authenticated session and open the shell without the entrance. */
    void signIn(Workspace backend, Session session, DatabaseConfig config, String username, boolean demo) {
        adopt(new LoginResult(backend, session, config, username, demo, backend.auth().permissions(session)));
        openShell(false);
    }

    /** With {@code entrance} (post-sign-in only) the shell fades in and {@link ShellEntrance} animates it. */
    private void openShell(boolean entrance) {
        shell = new BorderPane();
        var nav = new VBox(10); nav.getStyleClass().add("sidebar"); nav.setPrefWidth(256); nav.setMinWidth(256);
        var logo = new HBox(10, Icons.brand(34), new VBox(2, label("REGULON", "logo"), label("Your production workspace", "logo-caption"))); logo.setAlignment(Pos.CENTER_LEFT);
        VBox.setMargin(logo, new Insets(2, 0, 10, 0));
        nav.getChildren().add(logo);
        var items = new VBox(4); navigation.clear(); navGroups.clear();
        for (String[] group : NAV_GROUPS) {
            var body = new VBox(2);
            for (int i = 1; i < group.length; i++) {
                String name = group[i];
                if (!canOpen(name)) continue;
                var item = button(name, "nav-button", () -> navigate(name)); item.setMaxWidth(Double.MAX_VALUE); item.setGraphic(Icons.of(name)); item.setGraphicTextGap(11);
                item.setId(switch (name) { case "Home" -> "nav-home"; case "Orders" -> "nav-orders"; case "Production Planning" -> "nav-production"; case "Inventory & Warehouses" -> "nav-inventory"; case "Model & Collections" -> "nav-collections"; case "Warehouse Transfers" -> "nav-transfers"; case "Returns & Rework" -> "nav-returns"; case "Subcontracting" -> "nav-subcontract"; case "Delivery Tracking" -> "nav-delivery"; case "Activity History" -> "nav-activity"; case "Invoices & Accounts" -> "nav-accounts"; case "Shop Floor" -> "nav-shopfloor"; default -> "nav-" + ModuleScreens.key(name); });
                body.getChildren().add(item); navigation.add(item);
            }
            var section = new VBox(2);
            if (group[0].equals("OVERVIEW")) section.getChildren().addAll(label("OVERVIEW", "nav-group"), body);
            else {
                var chevron = label("⌄", "nav-chevron");
                var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
                var head = new HBox(6, label(group[0], "nav-group-label"), space, chevron); head.setAlignment(Pos.CENTER_LEFT);
                var toggle = new Button(); toggle.setGraphic(head); toggle.getStyleClass().add("nav-group-toggle"); toggle.setMaxWidth(Double.MAX_VALUE);
                head.prefWidthProperty().bind(toggle.widthProperty().subtract(24));
                var navGroup = new NavGroup(group[0], body, chevron);
                toggle.setOnAction(e -> navGroup.toggle());
                section.getChildren().addAll(toggle, body);
                navGroups.add(navGroup);
            }
            items.getChildren().add(section);
        }
        rail = new NavIndicator(items);
        var navScroll = new ScrollPane(rail); navScroll.setFitToWidth(true); navScroll.getStyleClass().add("nav-scroll"); VBox.setVgrow(navScroll, Priority.ALWAYS);
        var signOut = button("Sign out", "nav-button", this::logout); signOut.setGraphic(Icons.of("Sign out")); signOut.setGraphicTextGap(11); signOut.setMaxWidth(Double.MAX_VALUE);
        var workspaceTag = new HBox(8, label("", "live-dot"), label(demo ? "DEMO WORKSPACE" : central() ? "SHARED WORKSPACE" : "LIVE WORKSPACE", "brand-caption")); workspaceTag.setAlignment(Pos.CENTER_LEFT); workspaceTag.setPadding(new Insets(0, 0, 0, 12));
        nav.getChildren().addAll(navScroll, new Separator(), workspaceTag, signOut);
        shell.setLeft(nav);
        // Top bar: greeting, command palette trigger (Ctrl+K), theme switch and account.
        var istanbul = java.time.ZoneId.of("Europe/Istanbul");
        int hour = java.time.LocalTime.now(istanbul).getHour();
        var greeting = label((hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening") + ", " + username, "topbar-greeting");
        var today = label(java.time.LocalDate.now(istanbul).format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", java.util.Locale.ENGLISH)), "topbar-title");
        var hello = new VBox(1, greeting, today);
        var searchIcon = Icons.search(); searchIcon.getStyleClass().add("command-icon");
        var commandText = label("Search or jump to…", "command-text"); var commandSpace = new Region(); HBox.setHgrow(commandSpace, Priority.ALWAYS);
        var command = new HBox(10, searchIcon, commandText, commandSpace, label("Ctrl K", "kbd")); command.setAlignment(Pos.CENTER_LEFT);
        var jump = new Button(); jump.setGraphic(command); jump.getStyleClass().add("command-trigger"); jump.setPrefWidth(320); jump.setId("command-palette");
        jump.setOnAction(e -> palette.open()); Motion.pressable(jump);
        command.prefWidthProperty().bind(jump.widthProperty().subtract(30));
        var themeIcon = new StackPane(Icons.of(Theme.dark() ? "Sun" : "Moon"));
        var theme = new Button(); theme.setGraphic(themeIcon); theme.getStyleClass().add("icon-button"); theme.setTooltip(new Tooltip("Switch light / dark theme")); theme.setId("theme-toggle");
        Runnable switchTheme = () -> Motion.crossfade(root, () -> { Theme.toggle(stage.getScene()); themeIcon.getChildren().setAll(Icons.of(Theme.dark() ? "Sun" : "Moon")); spin(themeIcon); });
        theme.setOnAction(e -> switchTheme.run()); Motion.pressable(theme);
        var topSpace = new Region(); HBox.setHgrow(topSpace, Priority.ALWAYS);
        var avatar = label(username.substring(0, 1).toUpperCase(java.util.Locale.ROOT), "avatar");
        var account = new HBox(10, avatar, new VBox(0, label(username, "topbar-user"), label(demo ? "Demo administrator" : "Signed in", "topbar-role"))); account.setAlignment(Pos.CENTER_LEFT); account.getStyleClass().add("account-chip");
        var topbar = new HBox(14, hello, topSpace, jump, theme, account);
        topbar.setAlignment(Pos.CENTER_LEFT); topbar.getStyleClass().add("topbar");
        busyBar = new Region(); busyBar.getStyleClass().add("busy-bar"); busyBar.setManaged(false); busyBar.setOpacity(0); busyBar.setMouseTransparent(true);
        var topHolder = new StackPane(topbar, busyBar); topHolder.setAlignment(Pos.BOTTOM_LEFT);
        var bar = busyBar;
        // Clip horizontally: the sweeping bar would otherwise stretch the work area's bounds over the sidebar and
        // swallow clicks meant for the navigation (vertical slack keeps the bar's glow visible).
        var topClip = new javafx.scene.shape.Rectangle(); topHolder.setClip(topClip);
        topHolder.layoutBoundsProperty().addListener((o, a, b) -> {
            bar.resizeRelocate(0, b.getHeight() - 2.5, b.getWidth() * .32, 2.5);
            topClip.setY(-20); topClip.setWidth(b.getWidth()); topClip.setHeight(b.getHeight() + 40);
        });
        var workArea = new BorderPane(); workArea.setTop(topHolder); var frame = new BorderPane(); frame.setLeft(nav); frame.setCenter(workArea); shell = workArea;
        var commands = new ArrayList<CommandPalette.Entry>();
        for (var b : navigation) commands.add(new CommandPalette.Entry(b.getText(), "Go to module", b.getText(), () -> navigate(b.getText())));
        if (can(Permission.MANAGE_ORDERS)) commands.add(new CommandPalette.Entry("New order", "Create a customer order", "Orders", () -> { navigate("Orders"); modules.createOrder(); }));
        if (can(Permission.MANAGE_PRODUCTS)) commands.add(new CommandPalette.Entry("New product", "Add a product with a photo", "Products", () -> catalog.editor(null)));
        commands.add(new CommandPalette.Entry("Toggle dark mode", "Switch between light and dark appearance", "Moon", () -> {
            var later = new PauseTransition(Duration.millis(200)); later.setOnFinished(e -> switchTheme.run()); later.play(); }));
        commands.add(new CommandPalette.Entry("Sign out", "End this session", "Sign out", this::logout));
        palette = new CommandPalette(root, frame, commands);
        Theme.workspace(stage.getScene(), true);
        message = label("", "error"); message.setWrapText(true); message.getStyleClass().add("error-banner"); message.setMaxWidth(Double.MAX_VALUE);
        BorderPane.setMargin(message, new Insets(0, 28, 16, 28));
        message.managedProperty().bind(message.textProperty().isNotEmpty()); message.visibleProperty().bind(message.managedProperty());
        var banner = message;
        message.textProperty().addListener((o, a, text) -> {
            if (text == null || text.isEmpty() || Motion.reduced()) return;
            banner.setOpacity(0); banner.setTranslateY(12);
            new javafx.animation.Timeline(new javafx.animation.KeyFrame(Duration.millis(320),
                    new javafx.animation.KeyValue(banner.opacityProperty(), 1, Motion.EASE_OUT), new javafx.animation.KeyValue(banner.translateYProperty(), 0, Motion.EASE_OUT))).play();
        });
        shell.setBottom(message);
        // With the entrance, the shell fades in ON TOP of the sign-in backdrop (blobs) and the backdrop is removed
        // afterwards, so the loading screen hands over without a blank frame in between.
        if (entrance) { frame.setOpacity(0); root.getChildren().add(frame); }
        else root.getChildren().setAll(frame);
        entranceRunning = entrance;
        navigate("Home");
        entranceRunning = false;
        if (entrance) {
            var fade = new FadeTransition(Duration.millis(240), frame);
            fade.setToValue(1); fade.setInterpolator(Interpolator.EASE_OUT);
            fade.setOnFinished(e -> { frame.setOpacity(1); if (root.getChildren().contains(frame)) root.getChildren().setAll(frame); });
            fade.play();
            ShellEntrance.play(nav, topbar, workArea);
        }
    }

    private boolean canOpen(String name) {
        return !name.equals("Administration") || can(Permission.MANAGE_USERS);
    }

    void navigate(String name) {
        if (!canOpen(name)) return;
        section = name; viewVersion++; message.setText("");
        markActive(name);
        switch (name) {
            case "Activity History" -> new ActivityScreens(this).show();
            case "Reports" -> new ReportsScreens(this).show();
            case "Home" -> dashboard();
            case "Orders" -> new OrdersScreens(this).show();
            case "Production Planning" -> new ProductionBoard(this).show();
            case "Inventory & Warehouses" -> new InventoryScreens(this).show();
            case "Products" -> catalog.show();
            case "Model & Collections" -> new CollectionsScreens(this).show();
            case "Warehouse Transfers" -> new TransferScreens(this).show();
            case "Returns & Rework" -> new ReturnsScreens(this).show();
            case "Subcontracting" -> new SubcontractScreens(this).show();
            case "Delivery Tracking" -> new DeliveryScreens(this).show();
            case "Invoices & Accounts" -> new AccountsScreens(this).show();
            case "Shop Floor" -> new ShopFloorScreens(this).show();
            default -> modules.show(name);
        }
    }

    private void markActive(String name) {
        Button active = null;
        for (var b : navigation) { b.getStyleClass().remove("nav-active"); if (b.getText().equals(name)) { b.getStyleClass().add("nav-active"); active = b; } }
        for (var group : navGroups) if (active != null && active.getParent() == group.body) group.set(true);
        if (rail != null) rail.select(active);
    }

    private static void spin(Node node) {
        if (Motion.reduced()) return;
        node.setRotate(-90); node.setScaleX(.6); node.setScaleY(.6);
        new javafx.animation.Timeline(new javafx.animation.KeyFrame(Duration.millis(520),
                new javafx.animation.KeyValue(node.rotateProperty(), 0, Motion.SPRING),
                new javafx.animation.KeyValue(node.scaleXProperty(), 1, Motion.SPRING), new javafx.animation.KeyValue(node.scaleYProperty(), 1, Motion.SPRING))).play();
    }

    /**
     * Blocks mouse and keyboard input while a service call runs. Done with an event filter instead of
     * disabling the root: toggling :disabled re-styled the whole scene twice per call (dropped frames) and dimmed the UI.
     */
    private int locks;
    private final javafx.event.EventHandler<javafx.scene.input.InputEvent> inputBlocker = e -> {
        if (!(e instanceof javafx.scene.input.MouseEvent m) || m.getEventType() != javafx.scene.input.MouseEvent.MOUSE_MOVED) e.consume();
    };
    private void lock(boolean on) {
        int before = locks;
        locks = Math.max(0, locks + (on ? 1 : -1));
        if (before == 0 && locks > 0) root.addEventFilter(javafx.scene.input.InputEvent.ANY, inputBlocker);
        else if (before > 0 && locks == 0) root.removeEventFilter(javafx.scene.input.InputEvent.ANY, inputBlocker);
    }

    /** Thin indeterminate bar under the top bar while background work runs longer than a moment. */
    private void busy(boolean on) {
        busy = Math.max(0, busy + (on ? 1 : -1));
        if (busyBar == null || Motion.reduced()) return;
        if (busy > 0 && busySweep == null) {
            if (!(busyBar.getParent() instanceof Region host)) return;
            double w = host.getWidth();
            busySweep = new javafx.animation.Timeline(
                    new javafx.animation.KeyFrame(Duration.ZERO, new javafx.animation.KeyValue(busyBar.translateXProperty(), -w * .32)),
                    new javafx.animation.KeyFrame(Duration.millis(1100), new javafx.animation.KeyValue(busyBar.translateXProperty(), w, Interpolator.EASE_BOTH)));
            busySweep.setCycleCount(javafx.animation.Animation.INDEFINITE);
            busySweep.play();
            var fade = new FadeTransition(Duration.millis(200), busyBar); fade.setDelay(Duration.millis(160)); fade.setToValue(1); fade.play();
            busyBar.getProperties().put("fade", fade);
        } else if (busy == 0 && busySweep != null) {
            var sweep = busySweep; busySweep = null;
            if (busyBar.getProperties().remove("fade") instanceof FadeTransition f) f.stop();
            var fade = new FadeTransition(Duration.millis(220), busyBar); fade.setToValue(0); var bar = busyBar; fade.setOnFinished(e -> { sweep.stop(); bar.setTranslateX(0); }); fade.play();
        }
    }

    /** Adds buttons to the right side of the page header created by {@link #page}. */
    /** The page's actions: one primary button, the rest under "More" (see {@link FloorKit#actions}). */
    void headerActions(VBox content, Node... actions) {
        for (var action : actions) if (action instanceof Region region) region.setMinWidth(Region.USE_PREF_SIZE); // labels never truncate
        if (content.getChildren().getFirst() instanceof HBox header) header.getChildren().add(FloorKit.actions(actions));
    }

    VBox page(String title, String description) {
        var heading = new VBox(4, label(groupOf(section), "eyebrow"), label(title, "page-title"), FloorKit.brief(description, "page-subtitle"));
        var spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        var refresh = button("", "icon-button", () -> navigate(section)); refresh.setGraphic(Icons.of("Refresh")); refresh.setTooltip(new Tooltip("Refresh this page")); refresh.getStyleClass().add("refresh-button");
        var header = new HBox(10, heading, spacer, refresh); header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("page-header");
        var content = new VBox(20, header); content.setPadding(new Insets(28, 32, 32, 32));
        var scroll = new ScrollPane(content); scroll.setFitToWidth(true); scroll.getStyleClass().add("workspace");
        shell.setCenter(scroll);
        if (!entranceRunning) ShellEntrance.page(shell);
        return content;
    }

    private void dashboard() { new Dashboard(this).show(); }

    private HBox metrics(DesktopQueries.OrderDetail detail) {
        var row = new HBox(14, metric("Ordered", detail.ordered()), metric("Quality approved", detail.approved()), metric("Shipped", detail.shipped()), metric("Remaining", detail.remaining()));
        for (var node : row.getChildren()) HBox.setHgrow(node, Priority.ALWAYS);
        return row;
    }
    void productionDetail(long id) {
        section = "Production Planning";
        markActive(section);
        viewVersion++;
        new ProductionCard(this).show(id);
    }

    void orderDetail(long id) {
        section = "Orders";
        markActive(section);
        viewVersion++;
        var content = page("Order Details", "Review order lines, costs and shipments in one place.");
        content.getChildren().add(button("← Back to orders", "secondary", () -> navigate("Orders")));
        run(() -> queries.detail(session, id), detail -> {
            var identity = new HBox(16); identity.setAlignment(Pos.CENTER_LEFT); identity.getStyleClass().add("identity-bar");
            if (!detail.lines().isEmpty()) { var first = detail.lines().getFirst(); identity.getChildren().add(images.thumbnail(first.productId(), first.productCode(), 64)); }
            identity.getChildren().addAll(new VBox(5, label(detail.row().order().orderNumber() + " · " + detail.row().customer(), "section-title"), label(Display.number(detail.ordered()) + " units - " + detail.lines().size() + " order lines", "muted")), label(Display.status(detail.row().order().status()), "status-chip"));
            var costs = detail.costs();
            var costPane = panel("Cost summary",
                    label("Estimated: " + (costs.estimatedProductionCount() == 0 ? "Not recorded" : Display.money(costs.estimatedTotalMinor())), "section-title"),
                    label("Recorded actual costs: " + (costs.materialCostedProductionCount() == 0 && costs.operationEntryCount() == 0
                            ? "Not recorded" : Display.money(costs.actualTotalMinor())), "section-title"),
                    note("Cost estimates: " + costs.estimatedProductionCount() + " / " + costs.productionCount() + " production orders - Material cost records: "
                            + costs.materialCostedProductionCount() + " / " + costs.productionCount() + " production orders. Incomplete records do not represent the total cost."));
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
                    tab("Pricing & margin", new CommercialScreens(this).orderPricing(id)),
                    tab("Material", panel("Recorded material consumption", materials)), tab("Production", production), tab("Quality", quality), tab("Costing", costPane),
                    tab("Shipments", panel("Shipment register", shipments, note("Posting a shipment does not confirm delivery to the recipient. Drafts are excluded from shipped quantities."))),
                    tab("History", history));
            tabs.getTabs().add(tab("Timeline & Delivery Date", new FulfillmentScreens(this).order(id)));
            content.getChildren().addAll(identity, metrics(detail), tabs);
        });
    }

    private void productions(int offset) {
        var content = page("Production Planning", "Planned quantities and recorded cutting, sewing and quality results.");
        run(() -> queries.productions(session, offset), rows -> {
            var table = table(rows, col("Production order", r -> r.order().productionNumber()),
                    col("Stage", r -> Display.status(r.order().status())), col("Planned", r -> Display.number(r.order().quantity())),
                    col("Cut", r -> Display.number(r.overview().cutCompleted())), col("Sewn", r -> Display.number(r.overview().sewingCompleted())),
                    col("Quality approved", r -> Display.number(r.overview().qualityAccepted())),
                    col("Planned end", r -> r.order().plannedEnd().toString()));
            var previous = button("Previous", "secondary", () -> { viewVersion++; productions(offset - DesktopQueries.PAGE_SIZE); });
            var next = button("Next", "secondary", () -> { viewVersion++; productions(offset + DesktopQueries.PAGE_SIZE); });
            previous.setDisable(offset == 0); next.setDisable(rows.size() < DesktopQueries.PAGE_SIZE);
            content.getChildren().addAll(modules.productionActions(table), panel("Production orders", table), new HBox(12, previous, next),
                    note("Check completed inspections alongside the quality stage; the stage label alone does not confirm completion."));
        });
    }

    private void logout() {
        var currentBackend = backend; var currentSession = session;
        run(() -> { currentBackend.auth().logout(currentSession); return true; }, ignored -> {
            session = null; backend = null; queries = null;
            if (demo) { config = home; images = new ProductImages(home); demo = false; } // back to the real workspace
            login();
        });
    }

    /** Serial work and disabled controls prevent overlapping writes and navigation races. */
    <T> void run(Callable<T> work, Consumer<T> success) { run(work, success, null); }

    /** As {@link #run(Callable, Consumer)}; {@code failure} runs after the error message has been shown. */
    <T> void run(Callable<T> work, Consumer<T> success, Consumer<Exception> failure) { run(work, success, failure, true); }

    private <T> void run(Callable<T> work, Consumer<T> success, Consumer<Exception> onFailure, boolean lockRoot) {
        long version = viewVersion;
        message.getStyleClass().setAll("label", "error");
        message.setText("");
        boolean locked = lockRoot; if (locked) lock(true);
        stage.getScene().setCursor(javafx.scene.Cursor.WAIT);
        busy(true);
        worker.submit(() -> {
            try {
                T value = work.call();
                Platform.runLater(() -> {
                    if (closing) return;
                    if (locked) lock(false); stage.getScene().setCursor(javafx.scene.Cursor.DEFAULT); busy(false);
                    if (version == viewVersion) success.accept(value);
                });
            } catch (Exception failure) {
                Platform.runLater(() -> {
                    if (closing) return;
                    if (locked) lock(false); stage.getScene().setCursor(javafx.scene.Cursor.DEFAULT); busy(false);
                    if (version != viewVersion) return;
                    if (failure instanceof RegulonException known && known.code() == ErrorCode.AUTHENTICATION && session != null) {
                        session = null; backend = null; queries = null; login();
                    }
                    message.setText(Display.error(failure));
                    if (onFailure != null) onFailure.accept(failure);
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

    TableView<DesktopQueries.OrderRow> orderTable() {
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
                col("Remaining", r -> Display.number(r.line().remainingQuantity())));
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
    static Button button(String text, String style, Runnable action) {
        var button = new Button(text); button.getStyleClass().add(style); if (!style.equals("nav-button")) Motion.pressable(button); button.setOnAction(e -> {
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
        var valueLabel = label(Display.number(value) + " units", "metric-value");
        Motion.countUp(valueLabel, value, v -> Display.number(v) + " units");
        var box = new VBox(12, heading, valueLabel); Motion.hoverLift(box);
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
        var table = new TableView<T>(FXCollections.observableArrayList(items)); for (var column : columns) table.getColumns().add(column);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(Dashboard.empty("Reports", "No records yet", "Records appear here as soon as they are created."));
        table.setFixedCellSize(47);
        table.setPrefHeight(52 + 47 * Math.max(2, Math.min(6, items.size())));
        table.itemsProperty().addListener((obs, old, rows) -> table.setPrefHeight(52 + 47 * Math.max(2, Math.min(6, rows.size()))));
        table.setMinHeight(Region.USE_PREF_SIZE);
        return table;
    }

    Workspace backend() { return backend; }
    DesktopQueries queries() { return queries; }
    ProductCatalog catalog() { return catalog; }
    ModuleScreens modules() { return modules; }
    Session session() { return session; }
    Stage window() { return stage; }
    ProductImages images() { return images; }
    boolean can(Permission permission) { return permissions.contains(permission); }
    void showNotice(String text) { message.setText(""); Toast.show(root, text); }
}
