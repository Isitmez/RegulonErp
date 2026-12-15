package com.regulon.common.domain;

import java.util.Objects;

/** Stable error category for callers; database details belong in the cause, not UI messages. */
public class RegulonException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final ErrorCode code;

    public RegulonException(ErrorCode code, String message) {
        this(code, message, null);
    }

    public RegulonException(ErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = Objects.requireNonNull(code);
    }

    public ErrorCode code() {
        return code;
    }
}
