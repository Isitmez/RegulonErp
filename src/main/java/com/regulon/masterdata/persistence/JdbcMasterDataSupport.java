package com.regulon.masterdata.persistence;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

/** Shared repository errors. Statement execution itself lives in {@link com.regulon.common.infrastructure.database.Sql}. */
public final class JdbcMasterDataSupport {
    private JdbcMasterDataSupport() {}

    public static RegulonException missing(String type) {
        return new RegulonException(ErrorCode.NOT_FOUND, type + " was not found");
    }
}
