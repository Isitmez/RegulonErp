package com.regulon.common.infrastructure.database;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

public final class DatabaseException extends RegulonException {
    private static final long serialVersionUID = 1L;
    public DatabaseException(String message, Throwable cause) {
        super(ErrorCode.DATABASE, message, cause);
    }
}
