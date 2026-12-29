package com.regulon.desktop;

import com.regulon.common.infrastructure.database.DatabaseConfig;

import java.util.Optional;
import java.util.prefs.Preferences;

/** The PostgreSQL server as typed under "Server…" on the sign-in screen; {@link #config} checks the values. */
record ServerSettings(String host, String port, String database, String user, String password) {
    /** The server on this computer: the same one as {@link DatabaseConfig#DEFAULT_URL}. */
    static final ServerSettings DEFAULTS = new ServerSettings("localhost", "5433", "regulon",
            DatabaseConfig.DEFAULT_USER, DatabaseConfig.DEFAULT_PASSWORD);

    /** REGULON_DB_URL (developers, tests) wins over the saved server, which wins over the server on this computer. */
    static DatabaseConfig resolve(Preferences prefs, String environmentUrl, String schema) {
        if (environmentUrl == null || environmentUrl.isBlank()) {
            var saved = load(prefs);
            if (saved.isPresent()) try { return saved.get().config(schema); } catch (IllegalArgumentException damaged) { /* the app must still open */ }
        }
        return DatabaseConfig.forSchema(schema);
    }

    /** Throws {@link IllegalArgumentException} with a message for the user; the URL never holds the credentials. */
    DatabaseConfig config(String schema) {
        // Letters of any language: Windows computer names may contain them. Two colons or more: an IPv6 address.
        boolean ipv6 = host.matches("[0-9A-Fa-f]*:[0-9A-Fa-f]*:[0-9A-Fa-f:.]*");
        if (!ipv6 && !host.matches("[\\p{L}\\p{N}._-]+"))
            throw new IllegalArgumentException("Server address: enter only a computer name or an IP address, for example 192.168.1.20.");
        if (!port.matches("[0-9]{1,5}") || Integer.parseInt(port) < 1 || Integer.parseInt(port) > 65535)
            throw new IllegalArgumentException("Port: enter a number from 1 to 65535.");
        if (!database.matches("[A-Za-z0-9_.-]+"))
            throw new IllegalArgumentException("Database: use only letters, digits, dots, - and _.");
        if (user.isBlank()) throw new IllegalArgumentException("Enter the database user name.");
        return new DatabaseConfig("jdbc:postgresql://" + (ipv6 ? "[" + host + "]" : host) + ":" + port + "/" + database, user, password, schema);
    }

    static Optional<ServerSettings> load(Preferences prefs) {
        return prefs.get("host", null) == null ? Optional.empty() : Optional.of(new ServerSettings(prefs.get("host", ""),
                prefs.get("port", ""), prefs.get("database", ""), prefs.get("user", ""), prefs.get("password", "")));
    }

    void save(Preferences prefs) {
        prefs.put("host", host); prefs.put("port", port); prefs.put("database", database); prefs.put("user", user);
        prefs.put("password", password); // plain text, readable by this Windows user (HKCU): accepted for this project
    }

    static void forget(Preferences prefs) {
        for (String key : new String[] {"host", "port", "database", "user", "password"}) prefs.remove(key);
    }

    /** Without the password. */
    @Override public String toString() { return "ServerSettings[" + host + ":" + port + "/" + database + "]"; }
}
