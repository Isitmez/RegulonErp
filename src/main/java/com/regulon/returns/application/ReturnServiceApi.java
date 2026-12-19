package com.regulon.returns.application;

import com.regulon.returns.domain.ReplacementDispatch;
import com.regulon.returns.domain.ReturnRecord;
import com.regulon.returns.domain.ReturnRelease;
import com.regulon.returns.domain.ReturnView;
import com.regulon.returns.domain.ReturnableItem;
import com.regulon.security.domain.Session;
import java.util.List;

public interface ReturnServiceApi {
    ReturnRecord create(Session s, String number, long shipmentItemId, long quantity, String reason);
    ReturnRecord receive(Session s, String number, long shipmentItemId, long quantity, String reason);
    ReturnRecord get(Session s, long id);
    List<ReturnRecord> list(Session s, int limit, int offset);
    ReturnRecord startRework(Session s, long id, String notes);
    ReturnRecord resolve(Session s, long id, boolean scrapped, String notes);
    ReturnRelease release(Session s, long returnId, long warehouseId, long accepted, long rejected, String notes);
    List<ReturnRelease> releases(Session s, int limit, int offset);
    ReplacementDispatch dispatchReplacement(Session s, long releaseId, String number, long quantity, String receiver, String address);
    ReplacementDispatch markReplacementDelivered(Session s, long dispatchId);
    List<ReturnView> views(Session s);
    List<ReturnableItem> returnable(Session s);
    List<ReplacementDispatch> replacements(Session s, int limit, int offset);
}
