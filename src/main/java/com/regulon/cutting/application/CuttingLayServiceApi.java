package com.regulon.cutting.application;

import com.regulon.cutting.domain.*;
import com.regulon.security.domain.Session;
import java.util.*;

public interface CuttingLayServiceApi {
    CuttingOverview overview(Session session);
    List<LayGroup> worklist(Session session);
    CuttingLay get(Session session, long layId);
    LayResult create(Session session, LayInput input);
    LayResult allocate(Session session, long layId);
    CuttingLay complete(Session session, String operationKey, long layId, Map<Long, Long> returned);
    CuttingLay cancel(Session session, long layId);
}
