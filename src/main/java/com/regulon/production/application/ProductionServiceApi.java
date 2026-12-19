package com.regulon.production.application;

import com.regulon.production.domain.*;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.List;

public interface ProductionServiceApi {
    ProductionOrder create(Session session,String number,long orderLineId,long bomVersionId,long quantity,LocalDate start,LocalDate end);
    List<BoardItem> board(Session session);
    CapacitySettings capacity(Session session);
    CapacitySettings saveCapacity(Session session,CapacitySettings settings);
    ProductionPlan previewPlan(Session session,long orderId,LocalDate start);
    ProductionPlan planOrder(Session session,long orderId,LocalDate start);
    LocalDate suggestEnd(Session session,long orderLineId,long quantity,LocalDate start);
    ProductionOrder start(Session session,long productionId);
    ProductionOrder cancel(Session session,long productionId);
    ProductionOrder get(Session session,long id);
    List<ProductionOrder> list(Session session);
    List<ProductionOrder> list(Session session,int limit,int offset);
    List<ProductionMaterial> materials(Session session,long id);
    List<ProductionHistory> history(Session session,long id);
    ProductionWip wip(Session session,long id);
}
