package com.regulon.customers.application;

import com.regulon.customers.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface CustomerServiceApi {
    Customer create(Session session, String code, String name, String email, String phone);
    Customer update(Session session, long id, String code, String name, String email, String phone);
    Customer get(Session session, long id);
    List<Customer> list(Session session);
    List<Customer> list(Session session, int limit, int offset);
}
