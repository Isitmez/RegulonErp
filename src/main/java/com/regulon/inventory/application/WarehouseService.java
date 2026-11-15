package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.WarehouseRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class WarehouseService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final WarehouseRepository repository;

    public WarehouseService(TransactionManager transactions, Authorization authorization, WarehouseRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    public Warehouse create(Session session, String code, String name) {
        var draft = new Warehouse(0, code, name);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_WAREHOUSES);
            var result=repository.insert(connection, draft);
            record(connection,actor,"Warehouses","CREATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Warehouse update(Session session, long id, String code, String name) {
        var value = new Warehouse(id(id), code, name);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_WAREHOUSES);
            var result=repository.update(connection, value);
            record(connection,actor,"Warehouses","UPDATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Warehouse get(Session session, long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.find(connection, id).orElseThrow(() -> missing("Warehouse"));
        });
    }

    public List<Warehouse> list(Session session) {
        return list(session, 100, 0);
    }

    public List<Warehouse> list(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.list(connection, limit, offset);
        });
    }
}

