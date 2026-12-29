package com.regulon.desktop;

import com.regulon.Backend;
import com.regulon.common.infrastructure.database.*;
import com.regulon.security.domain.Role;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.util.Set;
import java.util.concurrent.*;
import java.util.prefs.Preferences;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "REGULON_TEST_FX", matches = "1")
class RoleNavigationTest {
    @Test void adminAndWarehouseSeeDifferentMenusAndCommands() throws Exception {
        var env = DatabaseConfig.defaultConfig();
        var db = new DatabaseConfig(System.getenv("REGULON_TEST_DB_URL"), env.user(), env.password(), Workspaces.newName("test_fx"));
        Workspaces.createNew(db);
        try {
            var backend = Backend.initialize(db);
            char[] password = "navigation test password".toCharArray();
            backend.auth().bootstrapAdmin("manager", password);
            var admin = backend.auth().authenticate("manager", password);
            backend.auth().createUser(admin, "warehouse", password, Set.of(Role.INVENTORY_MANAGER));
            var worker = backend.auth().authenticate("warehouse", password);
            Platform.startup(() -> Platform.setImplicitExit(false));
            for (boolean isAdmin : new boolean[]{true, false}) {
                var app = new RegulonDesktop();
                var stage = fx(() -> {
                    var window = new Stage();
                    app.open(window, db);
                    app.signIn(backend, isAdmin ? admin : worker, db, isAdmin ? "manager" : "warehouse", false);
                    return window;
                });
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    while (fx(() -> stage.getScene().getRoot().isDisabled())) {
                        assertTrue(System.nanoTime() < deadline, "Dashboard did not finish loading");
                        Thread.sleep(50);
                    }
                    fx(() -> {
                        var scene = stage.getScene();
                        scene.getRoot().applyCss();
                        scene.getRoot().layout();
                        assertEquals(isAdmin, scene.lookup("#nav-management") != null, "sidebar");
                        ((Button) scene.lookup("#command-palette")).fire();
                        var palette = (ListView<?>) scene.lookup(".palette-list");
                        assertEquals(isAdmin, palette.getItems().stream()
                                .map(CommandPalette.Entry.class::cast).anyMatch(e -> e.title().equals("Administration")), "search");
                        app.navigate("Administration");
                        scene.getRoot().applyCss();
                        scene.getRoot().layout();
                        assertEquals(isAdmin, scene.lookup("#admin-backup") != null, "direct navigation");
                        return null;
                    });
                    if (isAdmin) reportsAreNotCutOff(app, stage);
                } finally { fx(() -> { app.stop(); stage.hide(); return null; }); }
                assertTrue(app.awaitShutdown());
            }
        } finally { Platform.exit(); Workspaces.drop(db); }
    }

    /** Reports arrive after the page is laid out; the tab pane must grow with them, or the page looks empty. */
    private static void reportsAreNotCutOff(RegulonDesktop app, Stage stage) throws Exception {
        var prefs = Preferences.userNodeForPackage(RegulonDesktop.class);
        String remembered = prefs.get("tab", null);
        try {
            for (int tab : new int[]{0, 4}) { // Sales loads as a whole; Traceability fills in its table later
                prefs.putInt("tab", tab);
                fx(() -> {
                    app.navigate("Reports");
                    stage.getScene().getRoot().applyCss();
                    stage.getScene().getRoot().layout();
                    return null;
                });
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!fx(() -> {
                    var tabs = (TabPane) stage.getScene().lookup(".report-tabs");
                    boolean loaded = tabs.getSelectionModel().getSelectedItem().getContent().lookup(".table-view") != null;
                    return loaded && tabs.getHeight() >= tabs.prefHeight(tabs.getWidth()) - 1;
                })) {
                    assertTrue(System.nanoTime() < deadline, "Reports tab " + tab + " is cut off");
                    Thread.sleep(50);
                }
            }
        } finally {
            if (remembered == null) prefs.remove("tab"); else prefs.put("tab", remembered);
        }
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<T>(action);
        Platform.runLater(task);
        return task.get(60, TimeUnit.SECONDS);
    }
}
