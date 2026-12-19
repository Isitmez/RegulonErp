package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import java.util.Map;
import java.util.Optional;
import com.regulon.security.domain.Session;
import java.util.List;

public interface MaterialServiceApi {
    void setColor(Session session, long materialId, Long colorId);
    Map<Long, Long> colors(Session session);
    List<Material> generateColorways(Session session, long baseMaterialId, List<Long> colorIds);
    Material create(Session session, String code, String name, MaterialUnit unit);
    Material update(Session session, long id, String code, String name, MaterialUnit unit);
    Material get(Session session, long id);
    List<Material> list(Session session);
    List<Material> list(Session session, int limit, int offset);
    MaterialSpec saveSpec(Session session, MaterialSpec spec);
    Optional<MaterialSpec> spec(Session session, long materialId);
    Map<Long, MaterialSpec> specs(Session session);
}
