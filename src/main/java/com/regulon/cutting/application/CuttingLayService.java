package com.regulon.cutting.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.cutting.domain.*;
import com.regulon.cutting.persistence.LayRepository;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockQuantities;
import com.regulon.inventory.persistence.StockRepository;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.production.application.ProductionService;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * Cutting lays (pastal): several sizes of one product and colour cut together. A lay is a group of ordinary cutting
 * batches, one per size, so every cutting rule still applies to each batch; creating, completing and cancelling a lay
 * each run in one transaction.
 */
public final class CuttingLayService implements CuttingLayServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final CuttingService cutting;
    private final LayRepository lays;
    private final ProductionRepository production;
    private final ProductionService productions;
    private final StockRepository stock;

    public CuttingLayService(TransactionManager transactions, Authorization authorization, CuttingService cutting, LayRepository lays,
                             ProductionRepository production, ProductionService productions, StockRepository stock) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.cutting = Objects.requireNonNull(cutting);
        this.lays = Objects.requireNonNull(lays);
        this.production = Objects.requireNonNull(production);
        this.productions = Objects.requireNonNull(productions);
        this.stock = Objects.requireNonNull(stock);
    }

    // ------------------------------------------------------------------ reading

    /** Everything the cutting room screen shows, in one read. */
    public CuttingOverview overview(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var recent = new ArrayList<CuttingLay>();
            for (long id : lays.recent(c, 60)) recent.add(lay(c, id));
            long[] waste = lays.wasteSince(c, 30);
            Integer wasteBp = waste[1] == 0 ? null : (int) Math.round(waste[0] * 10_000.0 / waste[1]);
            return new CuttingOverview(lays.piecesWaiting(c), lays.openCount(c), lays.cutSince(c, 7), wasteBp, worklist(c), recent);
        });
    }

    /** Sizes that still have pieces to cut, grouped by order, product and colour. */
    public List<LayGroup> worklist(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return worklist(c); });
    }

    public CuttingLay get(Session session, long layId) {
        id(layId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return lay(c, layId); });
    }

    // ------------------------------------------------------------------ writing

    /**
     * Creates a lay: starts planned work orders, creates one cutting batch per size (ratio × plies pieces) and reserves
     * material: the main fabric for the marker (at least the recipe), the other metre/kilogram materials for the recipe
     * plus the allowance, pieces exactly. What cannot be reserved is reported, not refused.
     */
    public LayResult create(Session session, LayInput input) {
        Objects.requireNonNull(input, "input");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var rows = new ArrayList<LayRepository.OpenProduction>();
            for (long id : input.ratios().keySet()) rows.add(lays.openProduction(c, id).orElseThrow(() -> missing("Production order")));
            var first = rows.getFirst();
            long pieces = 0;
            for (var row : rows) {
                if (row.status() != ProductionStatus.PLANNED && row.status() != ProductionStatus.MATERIAL_PREPARATION && row.status() != ProductionStatus.CUTTING)
                    throw rule(row.number() + " is not open for cutting");
                if (row.orderId() != first.orderId() || row.productId() != first.productId() || !row.colour().equalsIgnoreCase(first.colour()))
                    throw rule("A lay cuts one product and colour of one order");
                long quantity = (long) input.ratios().get(row.id()) * input.plies(), open = row.quantity() - row.plannedCut();
                if (quantity > open) throw rule("Size " + row.size() + ": the lay cuts " + quantity + " but only " + open + " are open");
                pieces += quantity;
            }
            var main = lays.mainFabric(c, first.id(), first.productId()).orElse(null);
            Long fabric = main == null ? null : main.fabric().materialId();
            if (fabric != null) for (var row : rows)
                if (lays.perPiece(c, row.id(), fabric) == 0) throw rule("Size " + row.size() + " is made from a different fabric; lay it separately");
            String number = input.layNumber() != null ? input.layNumber() : Numbering.next(c, DocumentType.LAY, 0);
            long layId = lays.insert(c, number, first.orderId(), first.productId(), first.colour(), fabric, input.markerLengthMm(), input.plies(),
                    input.endAllowanceMm(), input.allowanceBp(), actor);
            for (var row : rows) {
                if (row.status() == ProductionStatus.PLANNED) productions.startIn(c, actor, row.id());
                var batch = cutting.createIn(c, actor, Numbering.next(c, DocumentType.CUTTING, 0), row.id(), (long) input.ratios().get(row.id()) * input.plies());
                lays.insertSize(c, layId, batch.id(), input.ratios().get(row.id()));
            }
            var shortages = allocateIn(c, actor, layId);
            ActivityRepository.record(c, actor, "Cutting", "LAY_CREATED", number, rows.size() + " size(s); " + pieces + " pieces; " + input.plies() + " plies");
            return new LayResult(lay(c, layId), shortages);
        });
    }

    /** Reserves what the lay's planned batches still miss, e.g. after fabric arrived. */
    public LayResult allocate(Session session, long layId) {
        id(layId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var lay = lay(c, layId);
            if (lay.status() != LayStatus.PLANNED) throw rule("Only a planned lay can be allocated");
            var shortages = allocateIn(c, actor, layId);
            ActivityRepository.record(c, actor, "Cutting", "LAY_ALLOCATED", lay.layNumber(), shortages.size() + " material(s) short");
            return new LayResult(lay(c, layId), shortages);
        });
    }

    /**
     * Completes every planned batch of the lay in one transaction: reserved material is consumed, what exceeds the
     * recipe is booked as waste, and {@code returned} (material id → thousandths, e.g. roll ends) goes back to stock
     * out of that surplus. Fails without changes when any batch lacks reserved material.
     */
    public CuttingLay complete(Session session, String operationKey, long layId, Map<Long, Long> returned) {
        String key = required(operationKey, "Cutting operation key", 100); id(layId);
        var back = new LinkedHashMap<Long, Long>();
        if (returned != null) for (var entry : returned.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) invalid("Returned quantities are required");
            id(entry.getKey());
            if (entry.getValue() < 0 || entry.getValue() > StockQuantities.MAXIMUM) invalid("Returned quantity is out of range");
            if (entry.getValue() > 0) back.put(entry.getKey(), entry.getValue());
        }
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var lay = lay(c, layId);
            var planned = lay.batches().stream().filter(b -> b.status() == CuttingStatus.PLANNED).toList();
            if (planned.isEmpty()) throw rule("The lay has no planned batches");
            var records = new LinkedHashMap<Long, CuttingRecord>();
            var inputs = new LinkedHashMap<Long, List<CuttingConsumptionInput>>();
            var materialOf = new HashMap<Long, Long>();
            var shortages = new LinkedHashMap<Long, Long>();
            for (var batch : planned) {
                var record = cutting.record(c, batch.cuttingId());
                records.put(record.id(), record);
                for (var allocation : record.allocations())
                    materialOf.put(allocation.id(), stock.findLot(c, allocation.lotId()).orElseThrow(() -> missing("Stock lot")).materialId());
                var suggestion = cutting.suggestIn(c, record);
                inputs.put(record.id(), new ArrayList<>(suggestion.inputs()));
                suggestion.shortages().forEach((material, quantity) -> shortages.merge(material, quantity, Long::sum));
            }
            if (!shortages.isEmpty()) {
                var missingText = new ArrayList<String>();
                for (var entry : shortages.entrySet()) missingText.add(lays.materialCode(c, entry.getKey()).orElse("#" + entry.getKey()));
                throw rule("Not enough material reserved for " + String.join(", ", missingText) + ". Reserve the missing material first.");
            }
            for (var entry : back.entrySet()) {
                long material = entry.getKey(), remaining = entry.getValue(), surplus = 0;
                var slots = new ArrayList<long[]>(); // {cuttingId, index}
                for (var batch : inputs.entrySet()) for (int i = 0; i < batch.getValue().size(); i++) {
                    var input = batch.getValue().get(i);
                    if (materialOf.get(input.allocationId()) == material) { slots.add(new long[]{batch.getKey(), i}); surplus += input.wasteQty(); }
                }
                if (remaining > surplus) throw rule("Returned " + lays.materialCode(c, material).orElse("material") + " exceeds the reserved surplus of "
                        + java.math.BigDecimal.valueOf(surplus, 3).stripTrailingZeros().toPlainString());
                for (int s = slots.size() - 1; s >= 0 && remaining > 0; s--) { // roll ends: the last rolls go back first
                    var list = inputs.get(slots.get(s)[0]); int index = (int) slots.get(s)[1];
                    var input = list.get(index);
                    long take = Math.min(input.wasteQty(), remaining);
                    if (take == 0) continue;
                    list.set(index, new CuttingConsumptionInput(input.allocationId(), input.grossQty() - take, input.wasteQty() - take));
                    remaining -= take;
                }
            }
            for (var entry : records.entrySet()) {
                var byAllocation = new HashMap<Long, CuttingConsumptionInput>();
                for (var input : inputs.get(entry.getKey())) byAllocation.put(input.allocationId(), input);
                cutting.completeIn(c, actor, key + ":" + entry.getKey(), entry.getValue(), entry.getValue().plannedQuantity(), byAllocation);
            }
            var done = lay(c, layId);
            ActivityRepository.record(c, actor, "Cutting", "LAY_COMPLETED", done.layNumber(), done.pieces() + " pieces cut");
            return done;
        });
    }

    /** Cancels the lay's planned batches and releases their reservations. */
    public CuttingLay cancel(Session session, long layId) {
        id(layId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var lay = lay(c, layId);
            var planned = lay.batches().stream().filter(b -> b.status() == CuttingStatus.PLANNED).toList();
            if (planned.isEmpty()) throw rule("Only a planned lay can be cancelled");
            for (var batch : planned) cutting.cancelIn(c, actor, cutting.record(c, batch.cuttingId()));
            ActivityRepository.record(c, actor, "Cutting", "LAY_CANCELLED", lay.layNumber(), planned.size() + " batch(es)");
            return lay(c, layId);
        });
    }

    // ------------------------------------------------------------------ internals

    /**
     * Reservation targets of every planned batch: the main fabric gets its recipe plus a share of what the marker needs
     * beyond the recipe (shared in proportion to the recipe), other metre/kilogram materials the recipe plus the lay's
     * allowance, pieces the recipe.
     */
    private Map<Long, Long> allocateIn(Connection c, long actor, long layId) throws SQLException {
        var lay = lay(c, layId);
        var active = lay.batches().stream().filter(b -> b.status() != CuttingStatus.CANCELLED).toList();
        var fabric = lay.fabric();
        long recipe = active.stream().mapToLong(CuttingLay.Batch::recipeFabric).sum();
        long extra = fabric != null && fabric.convertible() ? Math.max(0, lay.plannedFabric() - recipe) : 0;
        var plannedBatches = active.stream().filter(b -> b.status() == CuttingStatus.PLANNED).toList();
        long shared = 0;
        var shortages = new LinkedHashMap<Long, Long>();
        for (int i = 0; i < plannedBatches.size(); i++) {
            var batch = plannedBatches.get(i);
            var record = cutting.record(c, batch.cuttingId());
            var targets = new LinkedHashMap<Long, Long>();
            for (var material : production.snapshot(c, record.productionOrderId())) {
                long need;
                try {
                    need = Math.multiplyExact(material.quantityPerUnit(), record.plannedQuantity());
                    boolean main = fabric != null && material.materialId() == fabric.materialId();
                    if (main && fabric.convertible()) {
                        long share = recipe == 0 ? 0 : i == plannedBatches.size() - 1 && plannedBatches.size() == active.size()
                                ? extra - shared : Math.multiplyExact(extra, batch.recipeFabric()) / recipe;
                        shared += share; need = Math.addExact(need, share);
                    } else if (stock.materialUnit(c, material.materialId()).orElseThrow(() -> missing("Material")) != MaterialUnit.PIECE && lay.allowanceBp() > 0) {
                        need = Math.addExact(need, Math.ceilDiv(Math.multiplyExact(need, (long) lay.allowanceBp()), 10_000L));
                    }
                } catch (ArithmeticException overflow) { throw rule("Material requirement exceeds the supported range"); }
                targets.put(material.materialId(), need);
            }
            cutting.allocateTargets(c, actor, record, targets).forEach((material, quantity) -> shortages.merge(material, quantity, Long::sum));
        }
        return shortages;
    }

    private List<LayGroup> worklist(Connection c) throws SQLException {
        var groups = new LinkedHashMap<String, List<LayRepository.OpenProduction>>();
        for (var row : lays.openProductions(c)) {
            if (row.quantity() - row.plannedCut() <= 0) continue;
            groups.computeIfAbsent(row.orderId() + "|" + row.productId() + "|" + row.colour().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(row);
        }
        var result = new ArrayList<LayGroup>();
        for (var rows : groups.values()) {
            var first = rows.getFirst();
            var main = lays.mainFabric(c, first.id(), first.productId()).orElse(null);
            var sizes = new ArrayList<LayGroup.Size>();
            for (var row : rows) sizes.add(new LayGroup.Size(row.id(), row.number(), row.size(), row.status(), row.quantity(), row.quantity() - row.plannedCut(),
                    row.cut(), main == null ? 0 : lays.perPiece(c, row.id(), main.fabric().materialId())));
            result.add(new LayGroup(first.orderId(), first.orderNumber(), first.customer(), first.productId(), first.productCode(), first.productName(),
                    first.colour(), first.due(), main == null ? null : main.fabric(),
                    main == null ? 0 : lays.available(c, main.fabric().materialId(), first.customerId()), sizes));
        }
        return result;
    }

    private CuttingLay lay(Connection c, long layId) throws SQLException {
        var head = lays.head(c, layId).orElseThrow(() -> missing("Cutting lay"));
        Long fabric = head.fabric() == null ? null : head.fabric().materialId();
        var batches = lays.batches(c, layId, fabric);
        LayStatus status = batches.stream().allMatch(b -> b.status() == CuttingStatus.CANCELLED) ? LayStatus.CANCELLED
                : batches.stream().anyMatch(b -> b.status() == CuttingStatus.PLANNED) ? LayStatus.PLANNED : LayStatus.COMPLETED;
        long planned = head.fabric() == null ? 0 : head.fabric().fromMetres(LayMath.fabricMetres(head.markerMm(), head.endMm(), head.plies()));
        return new CuttingLay(head.id(), head.number(), head.orderId(), head.orderNumber(), head.customer(), head.productId(), head.productCode(),
                head.productName(), head.colour(), head.fabric(), head.markerMm(), head.plies(), head.endMm(), head.allowanceBp(), planned, status,
                head.createdAt(), status == LayStatus.COMPLETED ? lays.completedAt(c, layId).orElse(null) : null, batches, lays.rolls(c, layId, fabric));
    }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
}
