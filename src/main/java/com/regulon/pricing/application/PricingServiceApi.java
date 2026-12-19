package com.regulon.pricing.application;

import com.regulon.pricing.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface PricingServiceApi {
    MaterialCost setMaterialCost(Session session, long materialId, long unitCostMinor);
    Map<Long, MaterialCost> materialCosts(Session session);
    ProductPricing savePricing(Session session, ProductPricing pricing);
    Optional<ProductPricing> pricing(Session session, long productId);
    Map<Long, ProductPricing> pricings(Session session);
    PricingSheet sheet(Session session, long productId);
    BulkPriceResult bulkReprice(Session session, List<Long> productIds, BulkPriceRule rule);
    CostSettings costSettings(Session session);
    CostSettings saveCostSettings(Session session, CostSettings settings);
    CommercialSummary commercialSummary(Session session, java.time.LocalDate from, java.time.LocalDate to);
    com.regulon.reporting.domain.SalesReport salesReport(Session session, java.time.LocalDate from, java.time.LocalDate to);
    OrderProfit orderProfit(Session session, long orderId);
    Map<Long, Long> suggestedUnitCosts(Session session, long productionId);
}
