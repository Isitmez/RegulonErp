package com.regulon.common.infrastructure.database;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Trusted, bundled SQL only. Separate statements with a line containing -- @statement. */
public record Migration(int version, String description, String sql) {
    public Migration {
        if (version < 1) throw new IllegalArgumentException("Migration version must be positive");
        Objects.requireNonNull(description);
        Objects.requireNonNull(sql);
        if (description.isBlank() || sql.isBlank()) throw new IllegalArgumentException("Empty migration");
    }

    public String checksum() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sql.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
