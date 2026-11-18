package com.regulon.desktop;

/**
 * Classpath-friendly entry point for packaged desktop builds and jpackage app-images.
 * Delegating to RegulonDesktop avoids the JVM requirement that the Main-Class itself
 * must not extend javafx.application.Application when JavaFX jars are loaded from the app directory.
 */
public final class DesktopLauncher {
    private DesktopLauncher() { }

    public static void main(String[] args) {
        RegulonDesktop.main(args);
    }
}
