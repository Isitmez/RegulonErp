package com.regulon.cutting.application;

import com.regulon.cutting.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface CuttingServiceApi {
    CuttingRecord create(Session session, String cuttingNumber, long productionId, long plannedQty);
    CuttingAllocation allocate(Session session, long cuttingId, long lotId, long quantity);
    CuttingAllocation allocateMixedShade(Session session, long cuttingId, long lotId, long quantity, String reason);
    java.util.Optional<ShadeConflict> shadeConflict(Session session, long cuttingId, long lotId);
    List<ShadeApproval> shadeApprovals(Session session, long productionOrderId);
    AutoAllocation autoAllocate(Session session, long cuttingId);
    AutoAllocation autoAllocate(Session session, long cuttingId, int wasteAllowanceBp);
    ConsumptionSuggestion suggestConsumption(Session session, long cuttingId);
    CuttingRecord complete(Session session, String operationKey, long cuttingId, long completedQty,
                                  List<CuttingConsumptionInput> inputs);
    CuttingRecord cancel(Session session, long cuttingId);
    CuttingRecord get(Session session, long cuttingId);
    List<CuttingRecord> list(Session session, long productionId);
    List<CuttingRecord> list(Session session, long productionId, int limit, int offset);
}
