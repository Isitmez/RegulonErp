package com.regulon.security.domain;

import java.util.Objects;

/** Opaque local bearer credential. Issuance and validity are checked by Authorization. */
public record Session(String token) {
    public Session {
        Objects.requireNonNull(token);
    }

    @Override public String toString() {
        return "Session[REDACTED]";
    }
}
