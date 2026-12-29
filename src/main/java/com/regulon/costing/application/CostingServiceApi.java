package com.regulon.costing.application;

import com.regulon.costing.domain.CostEstimate;
import com.regulon.costing.domain.CostOverview;
import com.regulon.costing.domain.MaterialCostPosting;
import com.regulon.costing.domain.OperationCost;
import com.regulon.costing.domain.OrderCostSummary;
import com.regulon.costing.domain.ProductionCostSummary;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Map;

public interface CostingServiceApi {
    CostEstimate estimate(Session session, String operationKey, long productionId, Map<Long, Long> unitCostsMinor, long operationCostMinor);
    MaterialCostPosting recordMaterialCosts(Session session, String operationKey, long productionId, Map<Long, Long> unitCostsMinor);
    OperationCost recordOperationCost(Session session, String operationKey, long productionId, String description, long amountMinor);
    CostOverview overview(Session session);
    CostOverview.Run recordPlannedCosts(Session session);
    CostOverview.Run postActualCosts(Session session);
    CostEstimate getEstimate(Session session, long productionId);
    MaterialCostPosting getMaterialPosting(Session session, long productionId);
    List<OperationCost> operationHistory(Session session, long productionId);
    ProductionCostSummary productionSummary(Session session, long productionId);
    OrderCostSummary orderSummary(Session session, long orderId);
}
