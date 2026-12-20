package com.regulon.desktop;

import com.regulon.security.application.AuthService;
import com.regulon.common.domain.RegulonException;
import com.regulon.security.domain.*;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Administration: users with status, roles and last sign-in; creating users, changing roles, resetting passwords,
 * unlocking and deactivating; the role and permission matrix; backups; and the security log with names.
 */
final class AdministrationScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(AdministrationScreens.class);
    private final RegulonDesktop app;
    AdministrationScreens(RegulonDesktop app) { this.app = app; }

    private record Data(List<UserAccount> users, SecuritySummary summary, List<SecurityLogEntry> log) { }

    /** Plain-language summary of each role. */
    static String describe(Role role) {
        return switch (role) {
            case ADMIN -> "Everything, including users, security and backups";
            case PRODUCTION_MANAGER -> "Customers, products, orders, recipes, planning, cutting, sewing, costing, shipments";
            case INVENTORY_MANAGER -> "Materials, warehouses, stock, counts, transfers and shipments";
            case PURCHASING_STAFF -> "Suppliers and purchase orders";
            case QUALITY_INSPECTOR -> "Quality inspections and decisions";
            case ACCOUNTING_STAFF -> "Invoices, collections, payments and current accounts";
            case VIEWER -> "Reads operational records across departments";
        };
    }

    void show() {
        var content = app.page("Administration", "Users and roles, sign-in security and database backups.");
        var create = button("+ New user", "primary", this::createUser); create.setId("admin-new-user");
        var backup = button("Create backup", "secondary", this::backup); backup.setId("admin-backup");
        visible(app.can(com.regulon.security.domain.Permission.MANAGE_USERS), create);
        visible(app.can(com.regulon.security.domain.Permission.MANAGE_BACKUPS), backup);
        app.headerActions(content, backup, create);
        var b = app.backend(); var s = app.session();
        app.run(() -> new Data(b.auth().accounts(s), b.auth().securitySummary(s), b.auth().securityLog(s, 300, 0)), data -> render(content, data));
    }

    private void reload() { app.navigate("Administration"); }

    private void render(VBox content, Data data) {
        var s = data.summary();
        content.getChildren().add(kpis(kpi("Users", Integer.toString(s.users()), s.activeUsers() + " active · " + (s.users() - s.activeUsers()) + " inactive"),
                kpi("Locked accounts", Integer.toString(s.lockedAccounts()), "after 5 failed attempts, for 15 min"),
                kpi("Last backup", s.lastBackupMillis() == null ? "Never" : ago(s.lastBackupMillis()),
                        s.lastBackupMillis() == null ? "create one before important work" : "by " + Objects.toString(s.lastBackupBy(), "unknown") + " · " + time(s.lastBackupMillis()))));
        content.getChildren().addAll(usersPanel(data.users()), matrixAndBackups(data), logPanel(data.log()));
    }

    // ------------------------------------------------------------------ users

    private Node usersPanel(List<UserAccount> users) {
        var table = new TableView<UserAccount>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(fixed(col("User", UserAccount::username), 170));
        table.getColumns().add(fixed(chip("Status", u -> u.locked() ? "Locked" : u.active() ? "Active" : "Inactive",
                u -> u.locked() ? "badge-late" : u.active() ? "state-done" : "state-cancelled"), 110));
        var roles = col("Roles", (UserAccount u) -> String.join(", ", u.roles().stream().sorted().map(Display::role).toList())); roles.setPrefWidth(300);
        table.getColumns().add(roles);
        table.getColumns().add(col("Last sign-in", u -> u.lastSignInMillis() == null ? "Never" : time(u.lastSignInMillis())));
        table.getColumns().add(col("Added", u -> u.addedMillis() == null ? "—" : time(u.addedMillis())));
        table.getColumns().add(col("Failed attempts", u -> u.failedAttempts() == 0 ? "—" : Integer.toString(u.failedAttempts())));
        table.getItems().setAll(users);
        table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, users.size())));
        var editRoles = action("Edit roles", (UserAccount u) -> true, this::editRoles, table); primary(editRoles); editRoles.setId("admin-roles");
        var reset = action("Reset password", (UserAccount u) -> true, this::resetPassword, table); reset.setId("admin-reset");
        var unlock = action("Unlock", UserAccount::locked, u -> app.run(() -> { app.backend().auth().unlock(app.session(), u.id()); return true; },
                ok -> { app.showNotice(u.username() + " can sign in again."); reload(); }), table);
        var deactivate = action("Deactivate", UserAccount::active, u -> {
            if (confirm(app, "Deactivate " + u.username() + "?", "The user can no longer sign in; their history is kept. You can activate them again later."))
                app.run(() -> { app.backend().auth().setActive(app.session(), u.id(), false); return true; }, ok -> { app.showNotice(u.username() + " deactivated."); reload(); });
        }, table);
        var activate = action("Activate", (UserAccount u) -> !u.active(), u -> app.run(() -> { app.backend().auth().setActive(app.session(), u.id(), true); return true; },
                ok -> { app.showNotice(u.username() + " activated."); reload(); }), table);
        if (!users.isEmpty()) table.getSelectionModel().selectFirst();
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !editRoles.isDisabled()) editRoles.fire(); });
        return panel("Users · " + users.size(), FloorKit.actions(editRoles, reset, unlock, deactivate, activate), table,
                note("Changing roles, deactivating or resetting a password ends that user's open sessions. The last active administrator cannot lose the role."));
    }

    /** Role checkboxes with a description of what each role allows. */
    private static VBox roleChoices(Map<Role, CheckBox> boxes, Set<Role> current) {
        var list = new VBox(8);
        for (var role : Role.values()) {
            var box = new CheckBox(Display.role(role)); box.setSelected(current.contains(role)); box.setMinWidth(170);
            boxes.put(role, box);
            var row = new HBox(10, box, label(describe(role), "form-hint")); row.setAlignment(Pos.CENTER_LEFT);
            list.getChildren().add(row);
        }
        return list;
    }

    private static Set<Role> chosen(Map<Role, CheckBox> boxes) {
        var roles = EnumSet.noneOf(Role.class);
        boxes.forEach((role, box) -> { if (box.isSelected()) roles.add(role); });
        return roles;
    }

    private void createUser() {
        var dialog = dialog(app, "New user");
        var save = new ButtonType("Create user", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var username = new TextField(); username.setPromptText("e.g. ayse.yilmaz"); username.setId("admin-username");
        var password = new PasswordField(); var confirm = new PasswordField();
        var boxes = new EnumMap<Role, CheckBox>(Role.class);
        var error = label("", "error"); error.setWrapText(true);
        var form = new GridPane(); form.setHgap(12); form.setVgap(10);
        form.addRow(0, label("Username", "field-label"), username); form.addRow(1, label("Password", "field-label"), password); form.addRow(2, label("Repeat password", "field-label"), confirm);
        username.setPrefWidth(300);
        var content = new VBox(14, form, hint("3–64 lowercase letters, digits, dots, underscores or hyphens. Passwords need 12 to 128 characters; there are no default passwords."),
                label("Roles", "section-title"), roleChoices(boxes, Set.of(Role.VIEWER)), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(680);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                AuthService.normalizeUsername(username.getText());
            } catch (RegulonException invalidName) {
                error.setText(username.getText().isBlank() ? "Enter a username." : Display.error(invalidName));
                event.consume();
                username.requestFocus();
                return;
            }
            String problem = password.getText().length() < 12 ? "The password needs at least 12 characters."
                    : !password.getText().equals(confirm.getText()) ? "The passwords do not match." : chosen(boxes).isEmpty() ? "Choose at least one role." : null;
            if (problem != null) { error.setText(problem); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        String name = username.getText(); char[] secret = password.getText().toCharArray(); var roles = Set.copyOf(chosen(boxes));
        password.clear(); confirm.clear();
        app.run(() -> { try { return app.backend().auth().createUser(app.session(), name, secret, roles); } finally { Arrays.fill(secret, '\0'); } },
                user -> { app.showNotice("User " + user.username() + " created."); reload(); });
    }

    private void editRoles(UserAccount user) {
        var dialog = dialog(app, "Roles - " + user.username());
        var save = new ButtonType("Save roles", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var boxes = new EnumMap<Role, CheckBox>(Role.class);
        var error = label("", "error");
        var content = new VBox(14, label(user.username(), "section-title"), roleChoices(boxes, user.roles()),
                hint("A user may hold several roles; permissions add up. Saving ends the user's open sessions so the change applies immediately."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(680);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (chosen(boxes).isEmpty()) { error.setText("Choose at least one role."); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var roles = Set.copyOf(chosen(boxes));
        app.run(() -> { app.backend().auth().setRoles(app.session(), user.id(), roles); return true; }, ok -> { app.showNotice("Roles of " + user.username() + " saved."); reload(); });
    }

    private void resetPassword(UserAccount user) {
        var dialog = dialog(app, "Reset password - " + user.username());
        var save = new ButtonType("Set password", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var password = new PasswordField(); var confirm = new PasswordField(); password.setPrefWidth(300);
        var error = label("", "error");
        var form = new GridPane(); form.setHgap(12); form.setVgap(10);
        form.addRow(0, label("New password", "field-label"), password); form.addRow(1, label("Repeat password", "field-label"), confirm);
        var content = new VBox(14, form, hint("12 to 128 characters. The user's open sessions end and a sign-in lock is cleared. Tell the user the new password in person."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(560);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            String problem = password.getText().length() < 12 ? "The password needs at least 12 characters." : !password.getText().equals(confirm.getText()) ? "The passwords do not match." : null;
            if (problem != null) { error.setText(problem); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        char[] secret = password.getText().toCharArray(); password.clear(); confirm.clear();
        app.run(() -> { try { app.backend().auth().resetPassword(app.session(), user.id(), secret); return true; } finally { Arrays.fill(secret, '\0'); } },
                ok -> { app.showNotice("Password of " + user.username() + " reset."); reload(); });
    }

    // ------------------------------------------------------------------ roles and backups

    private record Capability(String name, List<com.regulon.security.domain.Permission> permissions) { }

    private static final List<Capability> CAPABILITIES = List.of(
            new Capability("Read operational records", List.of(com.regulon.security.domain.Permission.READ_OPERATIONS)),
            new Capability("Customers & products", List.of(com.regulon.security.domain.Permission.MANAGE_CUSTOMERS, com.regulon.security.domain.Permission.MANAGE_PRODUCTS)),
            new Capability("Orders, recipes & planning", List.of(com.regulon.security.domain.Permission.MANAGE_ORDERS, com.regulon.security.domain.Permission.MANAGE_BOM,
                    com.regulon.security.domain.Permission.MANAGE_PRODUCTION)),
            new Capability("Invoices & accounts", List.of(com.regulon.security.domain.Permission.MANAGE_ACCOUNTS)),
            new Capability("Costing", List.of(com.regulon.security.domain.Permission.MANAGE_COSTING)),
            new Capability("Materials & warehouses", List.of(com.regulon.security.domain.Permission.MANAGE_MATERIALS, com.regulon.security.domain.Permission.MANAGE_WAREHOUSES)),
            new Capability("Stock & counts", List.of(com.regulon.security.domain.Permission.MANAGE_INVENTORY)),
            new Capability("Reserve materials", List.of(com.regulon.security.domain.Permission.RESERVE_MATERIALS)),
            new Capability("Suppliers & purchasing", List.of(com.regulon.security.domain.Permission.MANAGE_SUPPLIERS, com.regulon.security.domain.Permission.MANAGE_PURCHASING)),
            new Capability("Quality", List.of(com.regulon.security.domain.Permission.MANAGE_QUALITY)),
            new Capability("Shipments", List.of(com.regulon.security.domain.Permission.MANAGE_SHIPMENTS)),
            new Capability("Users & security", List.of(com.regulon.security.domain.Permission.MANAGE_USERS)),
            new Capability("Backups", List.of(com.regulon.security.domain.Permission.MANAGE_BACKUPS)));

    private Node matrixAndBackups(Data data) {
        var grid = new GridPane(); grid.setHgap(10); grid.setVgap(7);
        grid.add(label("Can …", "chart-head"), 0, 0);
        var roles = Role.values();
        for (int c = 0; c < roles.length; c++) {
            String shortName = switch (roles[c]) { case ADMIN -> "Admin"; case PRODUCTION_MANAGER -> "Production"; case INVENTORY_MANAGER -> "Inventory";
                case PURCHASING_STAFF -> "Purchasing"; case QUALITY_INSPECTOR -> "Quality"; case ACCOUNTING_STAFF -> "Accounts"; case VIEWER -> "Viewer"; };
            var head = label(shortName, "chart-head"); head.setMinWidth(Region.USE_PREF_SIZE); head.setTooltip(new Tooltip(Display.role(roles[c]) + ": " + describe(roles[c])));
            var holder = new StackPane(head); holder.setMinWidth(72); grid.add(holder, c + 1, 0);
        }
        for (int r = 0; r < CAPABILITIES.size(); r++) {
            var capability = CAPABILITIES.get(r);
            var name = label(capability.name(), "defect-name"); name.setMinWidth(Region.USE_PREF_SIZE);
            grid.add(name, 0, r + 1);
            for (int c = 0; c < roles.length; c++) {
                boolean allowed = AuthService.permissionsOf(roles[c]).containsAll(capability.permissions());
                var mark = label(allowed ? "✓" : "—", allowed ? "plan-ok" : "muted"); mark.setStyle(allowed ? "-fx-font-weight: bold; -fx-font-size: 14px;" : "");
                var cell = new StackPane(mark); cell.setMinWidth(72);
                grid.add(cell, c + 1, r + 1);
            }
        }
        var matrix = panel("Roles and what they allow", grid, hint("Every action is checked again against the user's saved roles; hidden buttons are not the security boundary."));
        matrix.setPrefWidth(700); matrix.setMinWidth(0); HBox.setHgrow(matrix, Priority.ALWAYS);

        var backups = data.log().stream().filter(e -> e.event().equals("BACKUP_REQUESTED")).limit(5).toList();
        var list = new VBox(8);
        if (backups.isEmpty()) list.getChildren().add(label("No backup has been made yet.", "badge-risk"));
        for (var entry : backups) {
            var row = new HBox(8, label(time(entry.occurredAtMillis()), "grid-total"), label("by " + Objects.toString(entry.actor(), "unknown"), "muted")); row.setAlignment(Pos.CENTER_LEFT);
            list.getChildren().add(row);
        }
        var create = button("Create backup now", "primary", this::backup);
        visible(app.can(com.regulon.security.domain.Permission.MANAGE_BACKUPS), create);
        var side = panel("Backups", list, create, hint(app.central() ? "Encrypted backups include shared product photos and are stored on the ERP server." : "A backup is an encrypted, complete copy of the database in a new file, made while you keep working; product photos are "
                + "copied beside it. Restore it with \"Restore backup…\" on the sign-in screen and the backup password."));
        side.setPrefWidth(420); side.setMinWidth(360); HBox.setHgrow(side, Priority.ALWAYS);
        var row = new HBox(16, matrix, side); row.setAlignment(Pos.TOP_LEFT);
        return row;
    }

    /**
     * Writes an encrypted, consistent copy of the workspace to a new file with the product photos beside it. The backup
     * password (12–128 characters) is needed to restore it from the sign-in screen; the arrays are cleared after use.
     */
    private void backup() {
        new EntryForm(app.window(), "New encrypted backup")
                .note("The backup file is encrypted (AES-256). It cannot be restored without this password, so keep it safe.")
                .secret("password", "Backup password (12–128 characters)").secret("confirm", "Confirm backup password")
                .show().ifPresent(v -> {
                    char[] password = v.secret("password"), confirm = v.secret("confirm");
                    boolean same = Arrays.equals(password, confirm);
                    Arrays.fill(confirm, '\0');
                    if (!same) { Arrays.fill(password, '\0'); app.showNotice("The backup passwords do not match."); return; }
                    if (app.central()) {
                        app.run(() -> {
                            try { return app.backend().backups().createManaged(app.session(), password); }
                            finally { Arrays.fill(password, '\0'); }
                        }, file -> { app.showNotice("Encrypted backup saved on server: " + file); reload(); });
                        return;
                    }
                    var chooser = new FileChooser(); chooser.setTitle("New REGULON backup");
                    chooser.setInitialFileName("regulon-" + LocalDate.now() + "-" + System.currentTimeMillis() + com.regulon.maintenance.application.BackupService.EXTENSION);
                    var selected = chooser.showSaveDialog(app.window());
                    if (selected == null) { Arrays.fill(password, '\0'); return; }
                    var images = app.images();
                    app.run(() -> {
                        try {
                            var created = ((com.regulon.Backend) app.backend()).backups().create(app.session(), selected.toPath(), password);
                            images.exportTo(created); // "Restore backup…" on the sign-in screen copies these back
                            return created;
                        } finally { Arrays.fill(password, '\0'); }
                    }, path -> { app.showNotice("Encrypted backup and product photos saved: " + path.getFileName()); reload(); });
                });
    }

    // ------------------------------------------------------------------ security log

    private Node logPanel(List<SecurityLogEntry> all) {
        var holder = new HBox(4); var group = views(holder, PREFS.node("log"), List.of("All", "Sign-ins", "Changes"));
        var table = new TableView<SecurityLogEntry>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(44);
        table.getColumns().add(fixed(col("Time", e -> time(e.occurredAtMillis())), 150));
        table.getColumns().add(chip("Event", e -> Display.audit(e.event()), e -> switch (e.event()) {
            case "LOGIN_FAILED", "ACCOUNT_LOCKED" -> "badge-late"; case "LOGIN_SUCCEEDED", "LOGOUT" -> "state-draft"; default -> "state-active"; }));
        table.getColumns().add(col("By", e -> Objects.toString(e.actor(), "—")));
        table.getColumns().add(col("User affected", e -> Objects.toString(e.subject(), "—")));
        table.setPlaceholder(label("No security events in this view.", "form-hint"));
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            table.getItems().setAll(all.stream().filter(e -> switch (view) {
                case "Sign-ins" -> e.event().startsWith("LOGIN") || e.event().equals("LOGOUT") || e.event().equals("ACCOUNT_LOCKED");
                case "Changes" -> !(e.event().startsWith("LOGIN") || e.event().equals("LOGOUT"));
                default -> true; }).toList());
            table.setPrefHeight(50 + 44 * Math.max(3, Math.min(10, table.getItems().size())));
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        filter.run();
        var export = ExportActions.buttons(app, "Security log", () -> {
            var rows = new ArrayList<List<String>>();
            rows.add(List.of("Time (UTC+3)", "Event", "By", "User affected"));
            for (var e : table.getItems()) rows.add(List.of(time(e.occurredAtMillis()), Display.audit(e.event()), Objects.toString(e.actor(), ""), Objects.toString(e.subject(), "")));
            return rows;
        });
        var box = new VBox(14, heading("Security log · latest " + all.size(), holder, export), table); box.getStyleClass().add("panel");
        return box;
    }

    // ------------------------------------------------------------------ helpers

    private static String time(long millis) { return Display.time(Instant.ofEpochMilli(millis).toString()); }

    private static String ago(long millis) {
        long minutes = Duration.between(Instant.ofEpochMilli(millis), Instant.now()).toMinutes();
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + " min ago";
        if (minutes < 60 * 24) return (minutes / 60) + " h ago";
        return (minutes / 60 / 24) + " days ago";
    }
}
