package com.regulon.costing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.costing.domain.CostEstimate;
import com.regulon.costing.domain.CostOverview;
import com.regulon.costing.domain.CostRow;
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
public final class CostingService implements CostingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final CostRepository costs;
    private final com.regulon.costing.persistence.CostAnalysisRepository analysis;
    private final com.regulon.pricing.persistence.PricingRepository pricing;

    public CostingService(TransactionManager transactions, Authorization authorization, CostRepository costs,
                          com.regulon.costing.persistence.CostAnalysisRepository analysis, com.regulon.pricing.persistence.PricingRepository pricing) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.costs = Objects.requireNonNull(costs);
        this.analysis = Objects.requireNonNull(analysis);
        this.pricing = Objects.requireNonNull(pricing);
    }

    // ------------------------------------------------------------------ recording

    /** Planned cost: BOM snapshot × production quantity × given unit rates, plus a planned operation cost. Once per production. */
    public CostEstimate estimate(Session session, String operationKey, long productionId, Map<Long, Long> unitCostsMinor, long operationCostMinor) {
        id(productionId);
        String key = required(operationKey, "Cost operation key", 128);
        var rates = rates(unitCostsMinor);
        MinorMoney.amount(operationCostMinor);
        return transactions.inTransaction(c -> estimateIn(c, authorization.require(c, session, Permission.MANAGE_COSTING), key, productionId, rates, operationCostMinor));
    }

    private CostEstimate estimateIn(Connection c, long actor, String key, long productionId, Map<Long, Long> rates, long operationCostMinor) throws SQLException {
        {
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
        }
    }

    /** Actual material cost from the gross quantities consumed by completed cutting. Once per production, after all cutting. */
    public MaterialCostPosting recordMaterialCosts(Session session, String operationKey, long productionId, Map<Long, Long> unitCostsMinor) {
        id(productionId);
        String key = required(operationKey, "Cost operation key", 128);
        var rates = rates(unitCostsMinor);
        return transactions.inTransaction(c -> materialIn(c, authorization.require(c, session, Permission.MANAGE_COSTING), key, productionId, rates));
    }

    private MaterialCostPosting materialIn(Connection c, long actor, String key, long productionId, Map<Long, Long> rates) throws SQLException {
        {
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
        }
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

    // ------------------------------------------------------------------ plan versus actual

    /** Plan versus actual for every non-cancelled work order, with totals and a roll-up per customer order. */
    public CostOverview overview(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var context = new Context(pricing.materialCosts(c), pricing.costSettings(c));
            var rows = new ArrayList<CostRow>();
            for (var production : analysis.productions(c)) rows.add(row(c, context, production));
            long planned = 0, actual = 0, progress = 0, withoutPlan = 0, ready = 0;
            var orders = new java.util.LinkedHashMap<Long, List<CostRow>>();
            for (var row : rows) {
                orders.computeIfAbsent(row.orderId(), k -> new ArrayList<>()).add(row);
                if (row.plannedMinor() == null) { withoutPlan++; continue; }
                planned = MinorMoney.add(planned, row.plannedMinor());
                actual = MinorMoney.add(actual, row.actualMinor());
                progress = MinorMoney.add(progress, row.plannedForProgressMinor());
                if (row.readyForMaterial() || row.readyForLabour()) ready++;
            }
            for (var row : rows) if (row.plannedMinor() == null && (row.readyForMaterial() || row.readyForLabour())) ready++;
            var rollup = new ArrayList<CostOverview.OrderCost>();
            for (var group : orders.values()) {
                var first = group.getFirst();
                boolean complete = group.stream().allMatch(r -> r.plannedMinor() != null);
                boolean priced = group.stream().allMatch(r -> r.revenueMinor() != null);
                long groupActual = 0, groupPlanned = 0, groupProgress = 0, groupProjected = 0, groupRevenue = 0;
                for (var row : group) {
                    groupActual = MinorMoney.add(groupActual, row.actualMinor());
                    if (complete) { groupPlanned += row.plannedMinor(); groupProgress += row.plannedForProgressMinor(); groupProjected += row.projectedMinor(); }
                    if (priced) groupRevenue += row.revenueMinor();
                }
                rollup.add(new CostOverview.OrderCost(first.orderId(), first.orderNumber(), first.customer(), group.size(), complete ? groupPlanned : null,
                        groupActual, complete ? groupProgress : null, complete ? groupProjected : null, priced ? groupRevenue : null));
            }
            return new CostOverview(planned, actual, progress, withoutPlan, ready, rows, rollup);
        });
    }

    /**
     * Records the planned cost (estimate) of every work order that has none, from current material costs and labour
     * from standard minutes, in one transaction. Work orders with a material without a cost are left out.
     */
    public CostOverview.Run recordPlannedCosts(Session session) {
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            var context = new Context(pricing.materialCosts(c), pricing.costSettings(c));
            int recorded = 0; var skipped = new java.util.LinkedHashMap<String, String>();
            for (var production : analysis.productions(c)) {
                if (costs.estimate(c, production.id()).isPresent()) continue;
                var supplied = context.supplied(c, production.customerId());
                var rates = new TreeMap<Long, Long>(); String missingCost = null;
                for (long material : costs.snapshot(c, production.id()).keySet()) {
                    if (supplied.contains(material)) { rates.put(material, 0L); continue; }
                    var cost = context.costs().get(material);
                    if (cost == null) { missingCost = analysis.materialCode(c, material); break; }
                    rates.put(material, cost.unitCostMinor());
                }
                if (missingCost != null) { skipped.put(production.number(), "No cost for " + missingCost); continue; }
                long labour = Math.multiplyExact(context.labour(c, production.productId()), production.quantity());
                estimateIn(c, actor, "PLAN:" + production.id(), production.id(), rates, labour);
                recorded++;
            }
            com.regulon.activity.persistence.ActivityRepository.record(c, actor, "Costing", "PLANNED_COSTS_RECORDED", recorded + " work order(s)", skipped.size() + " skipped");
            return new CostOverview.Run(recorded, skipped);
        });
    }

    /**
     * Posts the actual costs that are final, in one transaction: material cost of every work order whose cutting is
     * complete (consumed quantities at current costs) and sewing labour of every work order whose sewing is complete
     * (pieces sewn × labour per piece, once, as an operation cost keyed {@code LABOUR:<work order>}).
     */
    public CostOverview.Run postActualCosts(Session session) {
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            var context = new Context(pricing.materialCosts(c), pricing.costSettings(c));
            int recorded = 0; var skipped = new java.util.LinkedHashMap<String, String>();
            for (var production : analysis.productions(c)) {
                if (production.quantity() > 0 && production.cut() == production.quantity() && costs.materialPosting(c, production.id()).isEmpty()) {
                    var supplied = context.supplied(c, production.customerId());
                    var rates = new TreeMap<Long, Long>(); String missingCost = null;
                    for (long material : costs.grossConsumption(c, production.id()).keySet()) {
                        if (supplied.contains(material)) { rates.put(material, 0L); continue; }
                        var cost = context.costs().get(material);
                        if (cost == null) { missingCost = analysis.materialCode(c, material); break; }
                        rates.put(material, cost.unitCostMinor());
                    }
                    if (missingCost != null) skipped.put(production.number(), "No cost for " + missingCost);
                    else if (!rates.isEmpty()) { materialIn(c, actor, "ACTUAL:" + production.id(), production.id(), rates); recorded++; }
                }
                boolean labourPosted = costs.operations(c, production.id()).stream().anyMatch(o -> o.operationKey().equals("LABOUR:" + production.id()));
                long labour = context.labour(c, production.productId());
                if (!labourPosted && labour > 0 && production.quantity() > 0 && production.sewn() == production.quantity()) {
                    new OperationCostPosting(costs).record(c, actor, "LABOUR:" + production.id(), production.id(),
                            "Sewing labour · " + production.sewn() + " pcs", Math.multiplyExact(labour, production.sewn()));
                    recorded++;
                }
            }
            com.regulon.activity.persistence.ActivityRepository.record(c, actor, "Costing", "ACTUAL_COSTS_POSTED", recorded + " record(s)", skipped.size() + " skipped");
            return new CostOverview.Run(recorded, skipped);
        });
    }

    /** Current material costs, cost settings and per-call caches of customer-supplied materials and labour per product. */
    private final class Context {
        private final Map<Long, com.regulon.pricing.domain.MaterialCost> costs;
        private final com.regulon.pricing.domain.CostSettings settings;
        private final Map<Long, java.util.Set<Long>> supplied = new java.util.HashMap<>();
        private final Map<Long, Long> labour = new java.util.HashMap<>();
        Context(Map<Long, com.regulon.pricing.domain.MaterialCost> costs, com.regulon.pricing.domain.CostSettings settings) { this.costs = costs; this.settings = settings; }
        Map<Long, com.regulon.pricing.domain.MaterialCost> costs() { return costs; }
        java.util.Set<Long> supplied(Connection c, long customer) throws SQLException {
            var known = supplied.get(customer);
            if (known == null) { known = new java.util.HashSet<>(pricing.customerSuppliedMaterials(c, customer)); supplied.put(customer, known); }
            return known;
        }
        /** Labour per garment: standard minutes × minute cost ÷ efficiency, else the price list's labour, else 0. */
        long labour(Connection c, long product) throws SQLException {
            var known = labour.get(product);
            if (known == null) {
                var sam = pricing.routingSam(c, product);
                known = sam.isPresent() ? settings.labourMinor(sam.get()) : pricing.pricing(c, product).map(com.regulon.pricing.domain.ProductPricing::labourCostMinor).orElse(0L);
                labour.put(product, known);
            }
            return known;
        }
    }

    private CostRow row(Connection c, Context context, com.regulon.costing.persistence.CostAnalysisRepository.ProductionRow p) throws SQLException {
        var supplied = context.supplied(c, p.customerId());
        long labourPerPiece = context.labour(c, p.productId());
        var estimate = costs.estimate(c, p.id());
        Long plannedMaterial; long plannedLabour;
        if (estimate.isPresent()) { plannedMaterial = estimate.get().materialTotalMinor(); plannedLabour = estimate.get().operationTotalMinor(); }
        else {
            long total = 0; boolean complete = true;
            for (var component : costs.snapshot(c, p.id()).entrySet()) {
                if (supplied.contains(component.getKey())) continue;
                var cost = context.costs().get(component.getKey());
                if (cost == null) { complete = false; break; }
                total = MinorMoney.add(total, MinorMoney.materialCost(Math.multiplyExact(component.getValue(), p.quantity()), cost.unitCostMinor()));
            }
            plannedMaterial = complete ? total : null;
            plannedLabour = Math.multiplyExact(labourPerPiece, p.quantity());
        }
        var posting = costs.materialPosting(c, p.id());
        long actualMaterial = 0; boolean materialComplete = true;
        if (posting.isPresent()) actualMaterial = posting.get().totalMinor();
        else for (var consumed : costs.grossConsumption(c, p.id()).entrySet()) {
            if (supplied.contains(consumed.getKey())) continue;
            var cost = context.costs().get(consumed.getKey());
            if (cost == null) { materialComplete = false; continue; }
            actualMaterial = MinorMoney.add(actualMaterial, MinorMoney.materialCost(consumed.getValue(), cost.unitCostMinor()));
        }
        long labourActual = Math.multiplyExact(labourPerPiece, p.sewn()), other = 0; boolean labourPosted = false;
        for (var operation : costs.operations(c, p.id())) {
            if (operation.operationKey().equals("LABOUR:" + p.id())) { labourActual = operation.amountMinor(); labourPosted = true; }
            else other = MinorMoney.add(other, operation.amountMinor());
        }
        Long progress = plannedMaterial == null || p.quantity() == 0 ? null
                : MinorMoney.add(Math.multiplyExact(plannedMaterial, p.cut()) / p.quantity(), Math.multiplyExact(plannedLabour, p.sewn()) / p.quantity());
        Long revenue = p.unitPriceMinor() == null || p.rateMicros() == null ? null
                : com.regulon.pricing.domain.Money.toBase(com.regulon.pricing.domain.Money.times(p.unitPriceMinor(), p.quantity()), p.rateMicros());
        return new CostRow(p.id(), p.number(), p.status(), p.orderId(), p.orderNumber(), p.customer(), p.productCode(), p.productName(), p.sku(), p.size(),
                p.colour(), p.quantity(), p.cut(), p.sewn(), plannedMaterial, plannedLabour, estimate.isPresent(), actualMaterial, posting.isPresent(),
                materialComplete, labourActual, labourPosted, other, progress, revenue);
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
