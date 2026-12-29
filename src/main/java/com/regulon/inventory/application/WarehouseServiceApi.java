package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface WarehouseServiceApi {
    Warehouse create(Session session, String code, String name);
    Warehouse update(Session session, long id, String code, String name);
    void setOwner(Session session, long warehouseId, Long customerId);
    java.util.Optional<Long> owner(Session session, long warehouseId);
    java.util.Map<Long, Long> owners(Session session);
    Warehouse get(Session session, long id);
    List<Warehouse> list(Session session);
    List<Warehouse> list(Session session, int limit, int offset);
}
