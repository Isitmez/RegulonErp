package com.regulon.materials.application;

import com.regulon.materials.domain.MaterialRequirement;
import com.regulon.materials.domain.OrderRequirement;
import com.regulon.materials.domain.RequirementsOverview;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Map;

public interface MaterialRequirementsServiceApi {
    RequirementsOverview overview(Session session);
    OrderRequirement order(Session session,long orderId,Map<Long,Long> recipes);
    List<MaterialRequirement> calculate(Session session,long orderId,Map<Long,Long> lineBomVersions,long warehouseId);
}
