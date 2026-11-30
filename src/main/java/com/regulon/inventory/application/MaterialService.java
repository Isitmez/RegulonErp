package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.MaterialRepository;
import com.regulon.inventory.persistence.MaterialSpecRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.util.Map;
import java.util.Optional;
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
    private final MaterialSpecRepository specs;

    public MaterialService(TransactionManager transactions, Authorization authorization, MaterialRepository repository,
                           MaterialSpecRepository specs) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
        this.specs = Objects.requireNonNull(specs);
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
            var spec = specs.find(connection, id);
            if (value.unit() == MaterialUnit.PIECE && spec.isPresent() && spec.get().category() == MaterialCategory.FABRIC) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "A fabric must be measured in metres or kilograms");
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

    /** Inserts or replaces the textile card of a material. Fabrics must use metres or kilograms. */
    public MaterialSpec saveSpec(Session session, MaterialSpec spec) {
        Objects.requireNonNull(spec, "spec");
        return transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var material = repository.find(connection, spec.materialId()).orElseThrow(() -> missing("Material"));
            if (spec.category() == MaterialCategory.FABRIC && material.unit() == MaterialUnit.PIECE)
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "A fabric must be measured in metres or kilograms");
            specs.save(connection, spec);
            record(connection, actor, "Materials", "SPEC_SAVED", material.code(), spec.category().name());
            return specs.find(connection, spec.materialId()).orElseThrow();
        });
    }

    public Optional<MaterialSpec> spec(Session session, long materialId) {
        id(materialId);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return specs.find(connection, materialId);
        });
    }

    /** All textile cards keyed by material id. */
    public Map<Long, MaterialSpec> specs(Session session) {
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return specs.all(connection);
        });
    }
}
