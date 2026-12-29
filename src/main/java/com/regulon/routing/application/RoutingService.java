package com.regulon.routing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.products.domain.GarmentType;
import com.regulon.routing.domain.*;
import com.regulon.routing.persistence.RoutingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Sewing operation library, product routings (operation lists with standard minutes) and standard templates. */
public final class RoutingService implements RoutingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final RoutingRepository repository;

    public RoutingService(TransactionManager transactions, Authorization authorization, RoutingRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    public List<SewingOperation> library(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_MASTER_DATA); return repository.library(c); });
    }

    public SewingOperation createOperation(Session session, String code, String name, Machine machine, long samMilli) {
        var draft = new SewingOperation(0, code, name, machine, samMilli);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var created = repository.insert(c, draft);
            record(c, actor, "Operations", "CREATED", created.code(), created.samMilli() + " milli-minutes");
            return created;
        });
    }

    /** Changes name, machine and SAM of a library operation; its code stays fixed. Existing routings keep their values. */
    public SewingOperation updateOperation(Session session, long operationId, String name, Machine machine, long samMilli) {
        id(operationId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var current = repository.operation(c, operationId).orElseThrow(() -> missing("Operation"));
            var value = new SewingOperation(operationId, current.code(), name, machine, samMilli);
            var updated = repository.update(c, operationId, value.name(), value.machine(), value.samMilli());
            record(c, actor, "Operations", "UPDATED", updated.code(), updated.samMilli() + " milli-minutes");
            return updated;
        });
    }

    /** The product's routing; an empty step list when none was saved. */
    public ProductRouting routing(Session session, long productId) {
        id(productId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            if (!repository.productExists(c, productId)) throw missing("Product");
            return repository.routing(c, productId);
        });
    }

    /** Replaces the product's whole routing. An empty list removes it, so labour falls back to the price list value. */
    public ProductRouting saveRouting(Session session, long productId, List<RoutingStep> steps) {
        var routing = new ProductRouting(id(productId), steps == null ? List.of() : steps);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            if (!repository.productExists(c, productId)) throw missing("Product");
            if (repository.openBundleScans(c, productId))
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "Bundles of this style are half scanned; finish or undo their scans before changing the operations");
            for (var step : routing.steps())
                if (step.operationId() != null && repository.operation(c, step.operationId()).isEmpty()) throw missing("Operation");
            repository.save(c, routing);
            record(c, actor, "Operations", "ROUTING_SAVED", "Product #" + productId, routing.steps().size() + " operation(s), " + routing.totalSamMilli() + " milli-minutes");
            return repository.routing(c, productId);
        });
    }

    /** Copies another product's routing over this product's routing. */
    public ProductRouting copyRouting(Session session, long fromProductId, long toProductId) {
        id(fromProductId); id(toProductId);
        if (fromProductId == toProductId) invalid("Choose a different product to copy from");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            if (!repository.productExists(c, fromProductId) || !repository.productExists(c, toProductId)) throw missing("Product");
            var source = repository.routing(c, fromProductId);
            if (source.steps().isEmpty()) invalid("The selected product has no operations to copy");
            repository.save(c, new ProductRouting(toProductId, source.steps()));
            record(c, actor, "Operations", "ROUTING_COPIED", "Product #" + toProductId, "From product #" + fromProductId);
            return repository.routing(c, toProductId);
        });
    }

    /** Library steps of the standard routing for a garment type (codes missing from the library are skipped). */
    public List<RoutingStep> standardRouting(Session session, GarmentType type) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            var steps = new ArrayList<RoutingStep>();
            for (var code : RoutingTemplates.codes(type)) repository.operationByCode(c, code).ifPresent(op -> steps.add(RoutingStep.of(op)));
            return List.copyOf(steps);
        });
    }

    /** Product id → total SAM in thousandths of a minute, for products with a routing. */
    public Map<Long, Long> totalSam(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            var result = new LinkedHashMap<Long, Long>();
            repository.totals(c).forEach((product, totals) -> result.put(product, totals[0]));
            return Map.copyOf(result);
        });
    }
}
