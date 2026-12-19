package com.regulon.masterdata.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.masterdata.domain.Color;
import com.regulon.masterdata.domain.SizeSet;
import com.regulon.masterdata.persistence.ReferenceDataRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Textile reference data: colour palette and size sets. */
public final class ReferenceDataService implements ReferenceDataServiceApi {
    private static final String MODULE = "Master Data";
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ReferenceDataRepository repository;

    public ReferenceDataService(TransactionManager transactions, Authorization authorization, ReferenceDataRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    public Color createColor(Session session, String code, String name, String pantone, String hex) {
        var draft = new Color(0, code, name, pantone, hex);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var result = repository.insertColor(c, draft);
            record(c, actor, MODULE, "COLOR_CREATED", result.code(), result.name());
            return result;
        });
    }

    public Color updateColor(Session session, long colorId, String code, String name, String pantone, String hex) {
        var value = new Color(id(colorId), code, name, pantone, hex);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var result = repository.updateColor(c, value);
            record(c, actor, MODULE, "COLOR_UPDATED", result.code(), result.name());
            return result;
        });
    }

    public List<Color> colors(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return repository.colors(c);
        });
    }

    public SizeSet createSizeSet(Session session, String code, String name, List<String> sizes) {
        var draft = new SizeSet(0, code, name, sizes);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var result = repository.insertSizeSet(c, draft);
            record(c, actor, MODULE, "SIZE_SET_CREATED", result.code(), String.join(" ", result.sizes()));
            return result;
        });
    }

    /** Labels can change only while no product card uses the set; code and name can always change. */
    public SizeSet updateSizeSet(Session session, long sizeSetId, String code, String name, List<String> sizes) {
        var value = new SizeSet(id(sizeSetId), code, name, sizes);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var previous = repository.sizeSet(c, sizeSetId).orElseThrow(() -> missing("Size set"));
            boolean relabel = !previous.sizes().equals(value.sizes());
            if (relabel && repository.sizeSetInUse(c, sizeSetId))
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "Size labels cannot change while products use this size set");
            var result = repository.updateSizeSet(c, value, relabel);
            record(c, actor, MODULE, "SIZE_SET_UPDATED", result.code(), String.join(" ", result.sizes()));
            return result;
        });
    }

    public SizeSet sizeSet(Session session, long sizeSetId) {
        id(sizeSetId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return repository.sizeSet(c, sizeSetId).orElseThrow(() -> missing("Size set"));
        });
    }

    public List<SizeSet> sizeSets(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return repository.sizeSets(c);
        });
    }
}
