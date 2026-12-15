package com.regulon.sewing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** One row of a daily output entry: pieces finished and rejected on a sewing record; rejections need a reason. */
public record SewingOutputInput(long recordId, long completed, long rejected, String reason) {
    public SewingOutputInput {
        id(recordId);
        if (completed < 0 || completed > 1_000_000_000L || rejected < 0 || rejected > 1_000_000_000L) invalid("Sewing quantity must be a supported whole-piece amount");
        if (completed + rejected == 0) invalid("Sewing progress must process at least one piece");
        reason = optional(reason, "Rejection reason", 500);
        if (rejected > 0 && reason == null) invalid("A rejection reason is required");
        if (rejected == 0) reason = null;
    }
}
