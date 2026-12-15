package com.regulon.common.infrastructure.database;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

public record DatabaseConfig(Path file, int busyTimeoutMillis) {
    public DatabaseConfig {
        Objects.requireNonNull(file, "Database file is required");
        file = file.toAbsolutePath().normalize();
        if (file.getParent() == null || file.getFileName() == null) {
            throw new IllegalArgumentException("Database path must name a file, not a filesystem root");
        }
        if (busyTimeoutMillis < 1 || busyTimeoutMillis > 60_000) {
            throw new IllegalArgumentException("Busy timeout must be between 1 and 60000 milliseconds");
        }
    }

    public static DatabaseConfig defaultConfig() {
        return new DatabaseConfig(defaultFile(System.getenv(), System.getProperty("user.home")), 5_000);
    }

    static Path defaultFile(Map<String, String> environment, String userHome) {
        String local = environment.get("LOCALAPPDATA");
        Path directory = local != null && !local.isBlank()
                ? Path.of(local) : Path.of(userHome, ".local", "share");
        // "regulon-v2.db" since 1.2.0: version 1.1.0 (another branch) kept a schema this version cannot open in
        // regulon.db, so a new file starts clean and leaves that one untouched.
        return directory.resolve("Regulon").resolve("regulon-v2.db");
    }
}
