package com.regulon.sewing.application;

import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.LineBalance;

public interface BalanceServiceApi {
    LineBalance balance(Session session, long lineId, Long productId);
}
