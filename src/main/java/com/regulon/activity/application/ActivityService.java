package com.regulon.activity.application;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Searchable, read-only activity history across all modules. */
public final class ActivityService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ActivityRepository repository;

    public ActivityService(TransactionManager tx, Authorization auth, ActivityRepository repository) {
        this.transactions = Objects.requireNonNull(tx);
        this.authorization = Objects.requireNonNull(auth);
        this.repository = Objects.requireNonNull(repository);
    }

    public List<ActivityEvent> list(Session session, String term, String module, int limit, int offset) {
        page(limit, offset);
        String query = optional(term, "Search", 200), group = optional(module, "Module", 64);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return repository.list(c, query, group, limit, offset);
        });
    }

    public List<String> modules(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return repository.modules(c);
        });
    }
}
