package com.regulon.materials.application;

import com.regulon.materials.domain.*;
import java.util.Map;
import com.regulon.security.domain.Session;
import java.util.List;

public interface BomServiceApi {
    BomVersion createVersion(Session session,long variantId,String version,List<BomComponentInput> input);
    BomVersion get(Session session,long versionId);
    List<BomVersion> list(Session session,long variantId);
    List<BomVersion> list(Session session,long variantId,int limit,int offset);
    List<BomVersion> generateForProduct(Session session,long productId,String version,Map<String,Long> fabricPerSize,
                                               List<BomComponentInput> shared);
}
