package com.regulon.desktop;

import com.regulon.Backend;
import com.regulon.common.infrastructure.database.*;
import com.regulon.security.domain.Role;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.util.Set;
import java.util.concurrent.*;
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
                } finally { fx(() -> { app.stop(); stage.hide(); return null; }); }
                assertTrue(app.awaitShutdown());
            }
        } finally { Platform.exit(); Workspaces.drop(db); }
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<T>(action);
        Platform.runLater(task);
        return task.get(60, TimeUnit.SECONDS);
    }
}
