package com.regulon.routing.application;

import com.regulon.products.domain.GarmentType;
import com.regulon.routing.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Map;

public interface RoutingServiceApi {
    List<SewingOperation> library(Session session);
    SewingOperation createOperation(Session session, String code, String name, Machine machine, long samMilli);
    SewingOperation updateOperation(Session session, long operationId, String name, Machine machine, long samMilli);
    ProductRouting routing(Session session, long productId);
    ProductRouting saveRouting(Session session, long productId, List<RoutingStep> steps);
    ProductRouting copyRouting(Session session, long fromProductId, long toProductId);
    List<RoutingStep> standardRouting(Session session, GarmentType type);
    Map<Long, Long> totalSam(Session session);
}
