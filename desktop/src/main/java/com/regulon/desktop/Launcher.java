package com.regulon.desktop;

/**
 * Entry point for the packaged application (jpackage). JavaFX refuses to start when the main class extends
 * {@link javafx.application.Application} and JavaFX is loaded from the class path, so the installer starts here.
 */
public final class Launcher {
    private Launcher() { }

    public static void main(String[] args) { RegulonDesktop.main(args); }
}
