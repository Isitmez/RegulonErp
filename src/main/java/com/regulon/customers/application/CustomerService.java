package com.regulon.customers.application;

import com.regulon.customers.domain.*;
import com.regulon.customers.persistence.CustomerRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class CustomerService implements CustomerServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final CustomerRepository repository;

    public CustomerService(TransactionManager transactions, Authorization authorization, CustomerRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    public Customer create(Session session, String code, String name, String email, String phone) {
        var draft = new Customer(0, code, name, email, phone);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_CUSTOMERS);
            var result=repository.insert(connection, draft);
            record(connection,actor,"Customers","CREATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Customer update(Session session, long id, String code, String name, String email, String phone) {
        var value = new Customer(id(id), code, name, email, phone);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_CUSTOMERS);
            var result=repository.update(connection, value);
            record(connection,actor,"Customers","UPDATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Customer get(Session session, long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.find(connection, id).orElseThrow(() -> missing("Customer"));
        });
    }

    public List<Customer> list(Session session) {
        return list(session, 100, 0);
    }

    public List<Customer> list(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.list(connection, limit, offset);
        });
    }
}

