package com.regulon.desktop;

import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.prefs.Preferences;

import static org.junit.jupiter.api.Assertions.*;

/** The "Server…" setting of the sign-in screen: validation, URL, precedence and storage. */
class ServerSettingsTest {
    private Preferences prefs;

    @BeforeEach void throwawayNode() { prefs = Preferences.userRoot().node("regulon-test-" + System.nanoTime()); }
    @AfterEach void removeNode() throws Exception { prefs.removeNode(); }

    private static ServerSettings at(String host, String port, String database, String user) {
        return new ServerSettings(host, port, database, user, "s3cret?&");
    }

    @Test
    void buildsAUrlWithoutCredentials() {
        var config = at("192.168.1.20", "5433", "regulon", "ayşe").config("regulon");
        assertEquals(new DatabaseConfig("jdbc:postgresql://192.168.1.20:5433/regulon", "ayşe", "s3cret?&", "regulon"), config);
        assertEquals("jdbc:postgresql://Çağrı-PC:1/regulon_2", at("Çağrı-PC", "1", "regulon_2", "u").config("regulon").url());
        assertEquals("jdbc:postgresql://[fe80::1]:65535/regulon", at("fe80::1", "65535", "regulon", "u").config("regulon").url());
        assertFalse(at("pc", "1", "regulon", "u").toString().contains("s3cret"));
    }

    @Test
    void refusesValuesThatWouldChangeTheUrl() {
        for (String host : new String[] {"", "my pc", "pc/other", "pc?ssl=true", "pc&x", "pc:5433", "a,b", "pc%20", "pc#", "http://pc", "u@pc", "[::1]"})
            assertThrows(IllegalArgumentException.class, () -> at(host, "5433", "regulon", "u").config("regulon"), host);
        for (String port : new String[] {"", "0", "65536", "-1", "54 33", "99999999999", "5433/x"})
            assertThrows(IllegalArgumentException.class, () -> at("pc", port, "regulon", "u").config("regulon"), port);
        for (String database : new String[] {"", "a/b", "a?b", "a&b", "a b", "a%b"})
            assertThrows(IllegalArgumentException.class, () -> at("pc", "5433", database, "u").config("regulon"), database);
        assertThrows(IllegalArgumentException.class, () -> at("pc", "5433", "regulon", " ").config("regulon"));
    }

    @Test
    void environmentWinsOverSavedWinsOverDefault() {
        var standard = DatabaseConfig.forSchema("other");
        assertEquals(standard, ServerSettings.resolve(prefs, null, "other"));
        var saved = at("pc", "5433", "regulon", "u");
        saved.save(prefs);
        assertEquals(saved, ServerSettings.load(prefs).orElseThrow());
        assertEquals(saved.config("other"), ServerSettings.resolve(prefs, " ", "other"));
        assertEquals(standard, ServerSettings.resolve(prefs, "jdbc:postgresql://dev/regulon", "other"));
        prefs.put("port", "damaged");
        assertEquals(standard, ServerSettings.resolve(prefs, null, "other"), "a damaged setting must not stop the app from opening");
        ServerSettings.forget(prefs);
        assertTrue(ServerSettings.load(prefs).isEmpty());
        assertNull(prefs.get("password", null));
    }

    @Test
    void defaultsAreTheServerOnThisComputer() {
        assertEquals(new DatabaseConfig(DatabaseConfig.DEFAULT_URL, DatabaseConfig.DEFAULT_USER, DatabaseConfig.DEFAULT_PASSWORD, "regulon"),
                ServerSettings.DEFAULTS.config("regulon"));
    }

    @Test
    void photosOfAnotherServerDoNotMixWithThisComputers() {
        var here = ProductImages.workspaceDirectory(ServerSettings.DEFAULTS.config("regulon"));
        assertEquals("regulon.images", here.getFileName().toString(), "existing photos stay where they are");
        assertEquals("regulon@pc_5433_regulon.images",
                ProductImages.workspaceDirectory(at("pc", "5433", "regulon", "u").config("regulon")).getFileName().toString());
    }

    @Test
    void connectionProblemsAreExplained() {
        assertTrue(error("08001").startsWith("Cannot reach the database server"));
        assertTrue(error("28P01").contains("user name or password"));
        assertTrue(error("3D000").contains("no database with this name"));
        assertTrue(error("28000").contains("does not accept"));
        assertTrue(error("55P03").startsWith("Cannot access data"), "other database errors keep the general message");
    }

    private static String error(String state) {
        return Display.error(new DatabaseException("internal detail", new SQLException("internal detail", state)));
    }
}
