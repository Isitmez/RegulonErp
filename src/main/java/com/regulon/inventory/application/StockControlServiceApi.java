package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.security.domain.Session;
import java.util.*;

public interface StockControlServiceApi {
    InventoryOverview overview(Session session);
    List<StockLotRow> lots(Session session, long materialId);
    List<StockMovementRow> movements(Session session, long materialId, int limit);
    Map<Long, Long> levels(Session session);
    Map<Long, Long> saveLevels(Session session, Map<Long, Long> minimums);
    StockCount startCount(Session session, long warehouseId, String note);
    StockCount saveCounts(Session session, long countId, Map<Long, Long> counted);
    StockCount postCount(Session session, long countId);
    StockCount cancelCount(Session session, long countId);
    StockCount count(Session session, long countId);
    List<StockCount> counts(Session session);
}
