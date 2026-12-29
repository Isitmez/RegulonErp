package com.regulon.suppliers.application;

import com.regulon.suppliers.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface SupplierServiceApi {
    Supplier create(Session session, String code, String name, String email, String phone);
    Supplier update(Session session, long id, String code, String name, String email, String phone);
    Supplier get(Session session, long id);
    List<Supplier> list(Session session);
    List<Supplier> list(Session session, int limit, int offset);
}
