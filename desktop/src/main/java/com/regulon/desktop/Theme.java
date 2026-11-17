package com.regulon.desktop;

import javafx.collections.ListChangeListener;
import javafx.scene.Scene;
import javafx.scene.control.DialogPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

import java.util.prefs.Preferences;

/**
 * Light / dark appearance. The base stylesheet is always present; dark mode layers {@code regulon-dark.css}
 * on top. The choice is remembered per user (java.util.prefs). Dark mode applies to the workspace and to
 * every dialog / alert opened while it is active; the sign-in flow always stays light.
 */
final class Theme {
    private static final String BASE = Theme.class.getResource("regulon.css").toExternalForm();
    private static final String DARK = Theme.class.getResource("regulon-dark.css").toExternalForm();
    private static final Preferences PREFS = Preferences.userNodeForPackage(Theme.class);
    private static boolean dark = PREFS.getBoolean("dark", false);
    private static boolean workspace;
    private static boolean installed;

    private Theme() { }

    static boolean dark() { return dark; }

    /** Styles every dialog / alert window that opens from now on (they do not inherit the main scene's sheets). */
    static void install() {
        if (installed) return;
        installed = true;
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) if (change.wasAdded()) for (Window window : change.getAddedSubList())
                if (window instanceof Stage) {
                    window.addEventHandler(WindowEvent.WINDOW_SHOWING, e -> styleDialog(window.getScene()));
                    styleDialog(window.getScene());
                }
        });
    }

    private static void styleDialog(Scene scene) {
        if (scene == null || !(scene.getRoot() instanceof DialogPane pane)) return;
        if (!pane.getStylesheets().contains(BASE)) pane.getStylesheets().add(BASE);
        pane.getStylesheets().remove(DARK);
        if (dark && workspace) pane.getStylesheets().add(DARK);
    }

    /** Called when the workspace opens ({@code true}) or the sign-in screen is shown ({@code false}). */
    static void workspace(Scene scene, boolean open) {
        workspace = open;
        apply(scene);
    }

    static void toggle(Scene scene) {
        dark = !dark;
        PREFS.putBoolean("dark", dark);
        apply(scene);
    }

    private static void apply(Scene scene) {
        if (scene == null) return;
        scene.getStylesheets().remove(DARK);
        if (dark && workspace) scene.getStylesheets().add(DARK);
    }
}
