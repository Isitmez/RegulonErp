package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.MaterialRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class MaterialService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final MaterialRepository repository;

    public MaterialService(TransactionManager transactions, Authorization authorization, MaterialRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    public Material create(Session session, String code, String name, MaterialUnit unit) {
        var draft = new Material(0, code, name, unit);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var result=repository.insert(connection, draft);
            record(connection,actor,"Materials","CREATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Material update(Session session, long id, String code, String name, MaterialUnit unit) {
        var value = new Material(id(id), code, name, unit);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var previous = repository.find(connection, id).orElseThrow(() -> missing("Material"));
            if (previous.unit() != value.unit() && repository.hasUsage(connection,id)) {
                throw new com.regulon.common.domain.RegulonException(com.regulon.common.domain.ErrorCode.BUSINESS_RULE,
                        "Material unit cannot change after use in stock, BOM or purchasing");
            }
            var result=repository.update(connection, value);
            record(connection,actor,"Materials","UPDATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Material get(Session session, long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.find(connection, id).orElseThrow(() -> missing("Material"));
        });
    }

    public List<Material> list(Session session) {
        return list(session, 100, 0);
    }

    public List<Material> list(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.list(connection, limit, offset);
        });
    }
}

