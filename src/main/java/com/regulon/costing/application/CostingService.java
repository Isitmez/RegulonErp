package com.regulon.costing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.costing.domain.CostEstimate;
import com.regulon.costing.domain.MaterialCostLine;
import com.regulon.costing.domain.MaterialCostPosting;
import com.regulon.costing.domain.MinorMoney;
import com.regulon.costing.domain.OperationCost;
import com.regulon.costing.domain.OrderCostSummary;
import com.regulon.costing.domain.ProductionCostSummary;
import com.regulon.costing.persistence.CostRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * Immutable recorded rate/quantity snapshots; no implicit current price or floating-point money.
 *
 * <p>Several {@code MinorMoney.add(...)} calls below discard their result on purpose: they are range checks that
 * throw before anything is written if a total would leave the supported money range.
 */
public final class CostingService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final CostRepository costs;

    public CostingService(TransactionManager transactions, Authorization authorization, CostRepository costs) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.costs = Objects.requireNonNull(costs);
    }

    // ------------------------------------------------------------------ recording

    /** Planned cost: BOM snapshot × production quantity × given unit rates, plus a planned operation cost. Once per production. */
    public CostEstimate estimate(Session session, String operationKey, long productionId, Map<Long, Long> unitCostsMinor, long operationCostMinor) {
        id(productionId);
        String key = required(operationKey, "Cost operation key", 128);
        var rates = rates(unitCostsMinor);
        MinorMoney.amount(operationCostMinor);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            var production = openProduction(c, productionId);
            if (costs.estimate(c, productionId).isPresent()) throw duplicate("Production estimate is already recorded");
            Map<Long, Long> quantities = new TreeMap<>();
            try {
                for (var entry : costs.snapshot(c, productionId).entrySet())
                    quantities.put(entry.getKey(), Math.multiplyExact(entry.getValue(), production.quantity()));
            } catch (ArithmeticException overflow) { throw range(overflow); }
            List<MaterialCostLine> lines = lines(quantities, rates);
            long total = total(lines);
            MinorMoney.add(total, operationCostMinor); // range check
            validateOrderCapacity(c, productionId, MinorMoney.add(total, operationCostMinor), 0);
            return costs.insertEstimate(c, key, productionId, total, operationCostMinor, actor, lines);
        });
    }

    /** Actual material cost from the gross quantities consumed by completed cutting. Once per production, after all cutting. */
    public MaterialCostPosting recordMaterialCosts(Session session, String operationKey, long productionId, Map<Long, Long> unitCostsMinor) {
        id(productionId);
        String key = required(operationKey, "Cost operation key", 128);
        var rates = rates(unitCostsMinor);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            var production = openProduction(c, productionId);
            if (costs.materialPosting(c, productionId).isPresent()) throw duplicate("Actual material costs are already recorded");
            if (costs.completedCutting(c, productionId) != production.quantity()) throw rule("Record actual material costs only after all cutting is complete");
            Map<Long, Long> quantities;
            try { quantities = costs.grossConsumption(c, productionId); }
            catch (ArithmeticException overflow) { throw range(overflow); }
            List<MaterialCostLine> lines = lines(quantities, rates);
            long materialTotal = total(lines);
            MinorMoney.add(materialTotal, operationTotal(costs.operations(c, productionId))); // range check
            validateOrderCapacity(c, productionId, 0, materialTotal);
            return costs.insertMaterialPosting(c, key, productionId, materialTotal, actor, lines);
        });
    }

    public OperationCost recordOperationCost(Session session, String operationKey, long productionId, String description, long amountMinor) {
        id(productionId);
        String key = required(operationKey, "Cost operation key", 128);
        String text = required(description, "Operation description", 200);
        MinorMoney.amount(amountMinor);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            return new OperationCostPosting(costs).record(c, actor, key, productionId, text, amountMinor);
        });
    }

    // ------------------------------------------------------------------ reading

    public CostEstimate getEstimate(Session session, long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            requireProduction(c, productionId);
            return costs.estimate(c, productionId).orElseThrow(() -> missing("Cost estimate"));
        });
    }

    public MaterialCostPosting getMaterialPosting(Session session, long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            requireProduction(c, productionId);
            return costs.materialPosting(c, productionId).orElseThrow(() -> missing("Actual material costs"));
        });
    }

    public List<OperationCost> operationHistory(Session session, long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            requireProduction(c, productionId);
            return costs.operations(c, productionId);
        });
    }

    public ProductionCostSummary productionSummary(Session session, long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            requireProduction(c, productionId);
            return summary(c, productionId);
        });
    }

    /** Sums every non-cancelled production of the order; counts show how complete the recorded costs are. */
    public OrderCostSummary orderSummary(Session session, long orderId) {
        id(orderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            if (!costs.orderExists(c, orderId)) throw missing("Order");
            long estimatedCount = 0, materialCount = 0, operationCount = 0;
            long estimatedMaterial = 0, estimatedOperations = 0, actualMaterial = 0, actualOperations = 0;
            var productions = costs.productionsForOrder(c, orderId);
            for (long production : productions) {
                var value = summary(c, production);
                if (value.estimateRecorded()) estimatedCount++;
                if (value.materialCostsRecorded()) materialCount++;
                estimatedMaterial = MinorMoney.add(estimatedMaterial, value.estimatedMaterialMinor());
                estimatedOperations = MinorMoney.add(estimatedOperations, value.estimatedOperationMinor());
                actualMaterial = MinorMoney.add(actualMaterial, value.actualMaterialMinor());
                actualOperations = MinorMoney.add(actualOperations, value.actualOperationMinor());
                operationCount = Math.addExact(operationCount, value.operationEntryCount());
            }
            MinorMoney.add(estimatedMaterial, estimatedOperations); // range checks
            MinorMoney.add(actualMaterial, actualOperations);
            return new OrderCostSummary(orderId, productions.size(), estimatedCount, materialCount, estimatedMaterial, estimatedOperations,
                    actualMaterial, actualOperations, operationCount, MinorMoney.CURRENCY);
        });
    }

    private ProductionCostSummary summary(Connection c, long production) throws SQLException {
        var estimate = costs.estimate(c, production);
        var materials = costs.materialPosting(c, production);
        var operations = costs.operations(c, production);
        long estimatedMaterial = estimate.map(CostEstimate::materialTotalMinor).orElse(0L);
        long estimatedOperation = estimate.map(CostEstimate::operationTotalMinor).orElse(0L);
        long actualMaterial = materials.map(MaterialCostPosting::totalMinor).orElse(0L);
        long actualOperation = operationTotal(operations);
        MinorMoney.add(estimatedMaterial, estimatedOperation); // range checks
        MinorMoney.add(actualMaterial, actualOperation);
        return new ProductionCostSummary(production, estimate.isPresent(), materials.isPresent(), estimatedMaterial, estimatedOperation,
                actualMaterial, actualOperation, operations.size(), MinorMoney.CURRENCY);
    }

    /** Preserve the documented order-total range before any immutable cost record is written. */
    private void validateOrderCapacity(Connection c, long productionId, long estimatedDelta, long actualDelta) throws SQLException {
        long estimated = 0, actual = 0;
        long orderId = costs.orderIdForProduction(c, productionId);
        for (long id : costs.productionsForOrder(c, orderId)) {
            var existing = summary(c, id);
            estimated = MinorMoney.add(estimated, existing.estimatedTotalMinor());
            actual = MinorMoney.add(actual, existing.actualTotalMinor());
        }
        MinorMoney.add(estimated, estimatedDelta);
        MinorMoney.add(actual, actualDelta);
    }

    // ------------------------------------------------------------------ helpers

    private CostRepository.ProductionInfo requireProduction(Connection c, long id) throws SQLException {
        return costs.production(c, id).orElseThrow(() -> missing("Production order"));
    }

    private CostRepository.ProductionInfo openProduction(Connection c, long id) throws SQLException {
        var production = requireProduction(c, id);
        if (production.status().equals("CANCELLED")) throw rule("Cancelled production cannot receive costs");
        return production;
    }

    /** Validates and copies material id → unit cost (minor units per unit of measure). */
    private static Map<Long, Long> rates(Map<Long, Long> input) {
        if (input == null || input.isEmpty() || input.size() > 1000 || input.entrySet().stream().anyMatch(e -> e.getKey() == null || e.getValue() == null))
            invalid("Material unit costs are required");
        var rates = new TreeMap<Long, Long>();
        input.forEach((material, cost) -> { id(material); MinorMoney.amount(cost); rates.put(material, cost); });
        return Map.copyOf(rates);
    }

    private static List<MaterialCostLine> lines(Map<Long, Long> quantities, Map<Long, Long> rates) {
        if (quantities.isEmpty() || !quantities.keySet().equals(rates.keySet())) invalid("Unit costs must cover exactly the production's material set");
        var result = new ArrayList<MaterialCostLine>();
        quantities.forEach((material, quantity) ->
                result.add(new MaterialCostLine(material, quantity, rates.get(material), MinorMoney.materialCost(quantity, rates.get(material)))));
        return List.copyOf(result);
    }

    private static long total(List<MaterialCostLine> lines) {
        long total = 0;
        for (var line : lines) total = MinorMoney.add(total, line.totalMinor());
        return total;
    }

    private static long operationTotal(List<OperationCost> lines) {
        long total = 0;
        for (var line : lines) total = MinorMoney.add(total, line.amountMinor());
        return total;
    }

    private static RegulonException duplicate(String message) { return new RegulonException(ErrorCode.DUPLICATE_OPERATION, message); }
    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
    private static RegulonException range(Throwable cause) { return new RegulonException(ErrorCode.BUSINESS_RULE, "Material quantity exceeds supported integer range", cause); }
}
