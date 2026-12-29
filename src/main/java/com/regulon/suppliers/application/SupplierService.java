package com.regulon.suppliers.application;

import com.regulon.suppliers.domain.*;
import com.regulon.suppliers.persistence.SupplierRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class SupplierService implements SupplierServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SupplierRepository repository;

    public SupplierService(TransactionManager transactions, Authorization authorization, SupplierRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    public Supplier create(Session session, String code, String name, String email, String phone) {
        var draft = new Supplier(0, code, name, email, phone);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_SUPPLIERS);
            var result=repository.insert(connection, draft);
            record(connection,actor,"Suppliers","CREATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Supplier update(Session session, long id, String code, String name, String email, String phone) {
        var value = new Supplier(id(id), code, name, email, phone);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_SUPPLIERS);
            var result=repository.update(connection, value);
            record(connection,actor,"Suppliers","UPDATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Supplier get(Session session, long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.find(connection, id).orElseThrow(() -> missing("Supplier"));
        });
    }

    public List<Supplier> list(Session session) {
        return list(session, 100, 0);
    }

    public List<Supplier> list(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.list(connection, limit, offset);
        });
    }
}

