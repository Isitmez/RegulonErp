package com.regulon.returns.domain;
/** A physical replacement dispatch never increments the original order's fulfilled quantity. */
public record ReplacementDispatch(long id,String number,long releaseId,long quantity,String receiver,String address,
        long dispatchedBy,String dispatchedAt,Long deliveredBy,String deliveredAt) {
    public boolean delivered(){return deliveredAt!=null;}
}