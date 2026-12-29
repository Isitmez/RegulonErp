package com.regulon.cutting.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.cutting.domain.*;
import com.regulon.cutting.persistence.CuttingRepository;
import com.regulon.inventory.application.StockPosting;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockQuantities;
import com.regulon.inventory.persistence.StockRepository;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Cutting quantity, waste and stock settlement share one application-owned transaction. */
public final class CuttingService implements CuttingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final CuttingRepository cutting;
    private final ProductionRepository production;
    private final StockPosting posting;
    private final StockRepository stock;

    public CuttingService(TransactionManager transactions, Authorization authorization, CuttingRepository cutting,
                          ProductionRepository production, StockPosting posting, StockRepository stock) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.cutting = Objects.requireNonNull(cutting);
        this.production = Objects.requireNonNull(production);
        this.posting = Objects.requireNonNull(posting);
        this.stock = Objects.requireNonNull(stock);
    }

    public CuttingRecord create(Session session, String cuttingNumber, long productionId, long plannedQty) {
        String number = code(cuttingNumber); id(productionId); units(plannedQty);
        return transactions.inTransaction(c -> createIn(c, authorization.require(c, session, Permission.MANAGE_PRODUCTION), number, productionId, plannedQty));
    }

    /** Creates a planned batch inside the caller's transaction; the caller has authorized {@code actor}. */
    CuttingRecord createIn(Connection c, long actor, String number, long productionId, long plannedQty) throws SQLException {
        units(plannedQty);
        ProductionOrder order = production(c, productionId);
        if (order.status() != ProductionStatus.MATERIAL_PREPARATION && order.status() != ProductionStatus.CUTTING) {
            throw rule("Production is not open for cutting planning");
        }
        if (plannedQty > order.quantity() - cutting.plannedQuantity(c, productionId)) {
            throw rule("Cutting plans exceed the production quantity");
        }
        long id = cutting.insert(c, number, productionId, plannedQty, actor);
        if (order.status() == ProductionStatus.MATERIAL_PREPARATION) {
            production.status(c, productionId, ProductionStatus.CUTTING);
            production.history(c, productionId, order.status(), ProductionStatus.CUTTING, actor);
        }
        return record(c, id);
    }

    public CuttingAllocation allocate(Session session, long cuttingId, long lotId, long quantity) {
        id(cuttingId); id(lotId); StockQuantities.positive(quantity);
        return transactions.inTransaction(c -> allocate(c, authorization.require(c, session, Permission.MANAGE_PRODUCTION), cuttingId, lotId, quantity, null));
    }

    /**
     * Allocates a lot whose shade differs from what the customer order already cuts for that material; the approval,
     * its reason (1–500 characters) and the approving user are recorded and cannot change.
     */
    public CuttingAllocation allocateMixedShade(Session session, long cuttingId, long lotId, long quantity, String reason) {
        id(cuttingId); id(lotId); StockQuantities.positive(quantity); String why = required(reason, "Mixed shade reason", 500);
        return transactions.inTransaction(c -> allocate(c, authorization.require(c, session, Permission.MANAGE_PRODUCTION), cuttingId, lotId, quantity, why));
    }

    /** Present when allocating the lot would mix shades of one material within the customer order. */
    public java.util.Optional<ShadeConflict> shadeConflict(Session session, long cuttingId, long lotId) {
        id(cuttingId); id(lotId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            record(c, cuttingId);
            return conflict(c, cuttingId, stock.findLot(c, lotId).orElseThrow(() -> missing("Stock lot")));
        });
    }

    /** Mixed-shade approvals of a production order's cutting batches, readable before cutting completes. */
    public List<ShadeApproval> shadeApprovals(Session session, long productionOrderId) {
        id(productionOrderId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return cutting.shadeApprovals(c, productionOrderId); });
    }

    private java.util.Optional<ShadeConflict> conflict(Connection c, long cuttingId, com.regulon.inventory.domain.StockLot lot) throws SQLException {
        if (lot.shade().isEmpty() || cutting.shadeExempt(c, lot.materialId())) return java.util.Optional.empty();
        var used = cutting.usedShades(c, cuttingId, lot.materialId());
        if (used.isEmpty() || used.stream().anyMatch(u -> u.equalsIgnoreCase(lot.shade()))) return java.util.Optional.empty();
        return java.util.Optional.of(new ShadeConflict(lot.materialId(), stock.materialCode(c, lot.materialId()).orElse("Material"), lot.shade(), used));
    }

    private CuttingAllocation allocate(Connection c, long actor, long cuttingId, long lotId, long quantity, String approvalReason) throws SQLException {
        CuttingRecord batch = record(c, cuttingId); planned(batch);
        if (batch.allocations().size() >= 1000) invalid("A cutting batch supports at most 1000 allocations");
        var lot = stock.findLot(c, lotId).orElseThrow(() -> missing("Stock lot"));
        if (production.snapshot(c, batch.productionOrderId()).stream().noneMatch(m -> m.materialId() == lot.materialId())) {
            throw rule("Allocated material is not in the production BOM snapshot");
        }
        var owner = stock.warehouseOwner(c, lot.warehouseId());
        if (owner.isPresent() && !owner.equals(stock.productionCustomer(c, batch.productionOrderId()))) {
            throw rule("This lot is customer-owned fabric and can be cut only for that customer's orders");
        }
        if (batch.allocations().stream().anyMatch(a -> a.lotId() == lotId)) {
            throw duplicate("Lot is already allocated to this cutting batch");
        }
        var conflict = conflict(c, cuttingId, lot);
        if (conflict.isPresent()) {
            var found = conflict.get();
            if (approvalReason == null) {
                throw rule("Material " + found.materialCode() + " is already cut in shade " + String.join(", ", found.usedShades())
                        + " for this order; approve a mixed shade to use shade " + found.requestedShade());
            }
            cutting.approveMixedShade(c, cuttingId, lotId, approvalReason, actor);
            ActivityRepository.record(c, actor, "Cutting", "MIXED_SHADE_APPROVED", batch.cuttingNumber(),
                    found.materialCode() + " · lot " + lot.lotCode() + " · shade " + found.requestedShade() + " vs " + String.join(", ", found.usedShades()) + " · " + approvalReason);
        }
        var reservation = posting.reserve(c, actor, "CUT_ALLOC:" + cuttingId + ":" + lotId,
                "CUTTING:" + cuttingId, lotId, quantity);
        long allocation = cutting.allocate(c, cuttingId, lotId, reservation.id(), quantity);
        ActivityRepository.record(c,actor,"Cutting","MATERIAL_ALLOCATED",batch.cuttingNumber(),stock.materialCode(c,lot.materialId()).orElse("Material")+" · "
                +lot.lotCode()+(lot.rollCode().isEmpty()?"":" / "+lot.rollCode())+(lot.shade().isEmpty()?"":" · shade "+lot.shade())+" · "
                +StockQuantities.describe(quantity,stock.materialUnit(c,lot.materialId()).orElseThrow(() -> missing("Material"))));
        return cutting.allocations(c, cuttingId).stream().filter(a -> a.id() == allocation).findFirst().orElseThrow();
    }

    public AutoAllocation autoAllocate(Session session, long cuttingId) { return autoAllocate(session, cuttingId, 0); }

    /**
     * Allocates every material a planned batch still needs (BOM quantity × batch units, minus what is allocated), from the
     * production customer's own stock first and then the oldest company lots. Metre and kilogram materials get
     * {@code wasteAllowanceBp} extra (e.g. 300 = 3 %) for cutting waste; pieces are allocated exactly. Allocates what is
     * available and reports the rest as shortage instead of failing.
     */
    public AutoAllocation autoAllocate(Session session, long cuttingId, int wasteAllowanceBp) {
        id(cuttingId);
        if (wasteAllowanceBp < 0 || wasteAllowanceBp > 3_000) invalid("Waste allowance must be 0% to 30%");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            CuttingRecord batch = record(c, cuttingId); planned(batch);
            var targets = new java.util.LinkedHashMap<Long, Long>();
            for (var material : production.snapshot(c, batch.productionOrderId())) {
                boolean pieces = stock.materialUnit(c, material.materialId()).orElseThrow(() -> missing("Material")) == MaterialUnit.PIECE;
                try {
                    long need = Math.multiplyExact(material.quantityPerUnit(), batch.plannedQuantity());
                    if (!pieces && wasteAllowanceBp > 0) need = Math.addExact(need, Math.ceilDiv(Math.multiplyExact(need, (long) wasteAllowanceBp), 10_000L));
                    targets.put(material.materialId(), need);
                } catch (ArithmeticException overflow) { throw rule("Material requirement exceeds the supported range"); }
            }
            int before = batch.allocations().size();
            var shortages = allocateTargets(c, actor, batch, targets);
            var all = cutting.allocations(c, cuttingId);
            var created = all.subList(before, all.size());
            ActivityRepository.record(c, actor, "Cutting", "AUTO_ALLOCATED", batch.cuttingNumber(), created.size() + " lot(s); " + shortages.size() + " material(s) short");
            return new AutoAllocation(created, shortages);
        });
    }

    /**
     * Reserves lots until each material's allocation reaches its target (thousandths), from the production customer's
     * own stock first and then the oldest company lots; pieces are reserved in whole units. Fabric keeps one shade per
     * customer order: lots of another shade are skipped (a mixed shade needs a manual, approved allocation), lots without
     * a shade are always usable. Returns what is still missing per material. Runs inside the caller's transaction.
     */
    Map<Long, Long> allocateTargets(Connection c, long actor, CuttingRecord batch, Map<Long, Long> targets) throws SQLException {
        Long customer = stock.productionCustomer(c, batch.productionOrderId()).orElse(null);
        var allocated = new HashMap<Long, Long>(); var usedLots = new HashSet<Long>();
        for (var existing : batch.allocations()) {
            var lot = stock.findLot(c, existing.lotId()).orElseThrow(() -> missing("Stock lot"));
            allocated.merge(lot.materialId(), existing.quantity(), Long::sum); usedLots.add(existing.lotId());
        }
        int count = batch.allocations().size();
        var shortages = new java.util.LinkedHashMap<Long, Long>();
        for (var target : targets.entrySet()) {
            boolean pieces = stock.materialUnit(c, target.getKey()).orElseThrow(() -> missing("Material")) == MaterialUnit.PIECE;
            long required = target.getValue() - allocated.getOrDefault(target.getKey(), 0L);
            boolean shaded = !cutting.shadeExempt(c, target.getKey());
            var used = shaded ? cutting.usedShades(c, batch.id(), target.getKey()) : List.<String>of();
            String shade = used.size() == 1 ? used.getFirst() : null; // several shades: only shade-less lots are added
            for (var lot : stock.allocatableLots(c, target.getKey(), customer)) {
                if (required <= 0) break;
                if (usedLots.contains(lot.id())) continue;
                if (shaded && !lot.shade().isEmpty()) {
                    if (used.size() > 1 || (shade != null && !shade.equalsIgnoreCase(lot.shade()))) continue;
                    if (shade == null) shade = lot.shade();
                }
                if (++count > 1000) invalid("A cutting batch supports at most 1000 allocations");
                long take = Math.min(required, lot.availableQuantity());
                if (pieces) take -= take % 1_000;
                if (take <= 0) { count--; continue; }
                var reservation = posting.reserve(c, actor, "CUT_ALLOC:" + batch.id() + ":" + lot.id(), "CUTTING:" + batch.id(), lot.id(), take);
                cutting.allocate(c, batch.id(), lot.id(), reservation.id(), take);
                usedLots.add(lot.id()); required -= take;
            }
            if (required > 0) shortages.put(target.getKey(), required);
        }
        return shortages;
    }

    /**
     * Completion inputs that consume every allocation in full and book what exceeds the recipe as waste, so the useful
     * quantity matches the BOM exactly. Lower a gross quantity to return unused stock instead. Materials whose
     * allocation is below the recipe are reported as shortage (the batch cannot be completed until they are allocated).
     */
    public ConsumptionSuggestion suggestConsumption(Session session, long cuttingId) {
        id(cuttingId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return suggestIn(c, record(c, cuttingId));
        });
    }

    ConsumptionSuggestion suggestIn(Connection c, CuttingRecord batch) throws SQLException {
        var byMaterial = new java.util.LinkedHashMap<Long, java.util.List<CuttingAllocation>>();
        for (var allocation : batch.allocations())
            byMaterial.computeIfAbsent(stock.findLot(c, allocation.lotId()).orElseThrow(() -> missing("Stock lot")).materialId(), k -> new java.util.ArrayList<>()).add(allocation);
        var inputs = new java.util.ArrayList<CuttingConsumptionInput>(); var shortages = new java.util.LinkedHashMap<Long, Long>();
        for (var material : production.snapshot(c, batch.productionOrderId())) {
            long remaining = Math.multiplyExact(material.quantityPerUnit(), batch.plannedQuantity());
            for (var allocation : byMaterial.getOrDefault(material.materialId(), java.util.List.of())) {
                long useful = Math.min(allocation.quantity(), remaining);
                inputs.add(new CuttingConsumptionInput(allocation.id(), allocation.quantity(), allocation.quantity() - useful));
                remaining -= useful;
            }
            if (remaining > 0) shortages.put(material.materialId(), remaining);
        }
        return new ConsumptionSuggestion(inputs, shortages);
    }

    public CuttingRecord complete(Session session, String operationKey, long cuttingId, long completedQty,
                                  List<CuttingConsumptionInput> inputs) {
        String key = required(operationKey, "Cutting operation key", 128); id(cuttingId); units(completedQty);
        if (inputs == null || inputs.isEmpty() || inputs.size() > 1000 || inputs.stream().anyMatch(Objects::isNull)) {
            invalid("Cutting completion requires 1 to 1000 allocation inputs");
        }
        List<CuttingConsumptionInput> checked = List.copyOf(inputs);
        Map<Long, CuttingConsumptionInput> byAllocation = new HashMap<>();
        for (var input : checked) {
            if (byAllocation.put(input.allocationId(), input) != null) invalid("Allocation input is duplicated");
        }
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            return completeIn(c, actor, key, record(c, cuttingId), completedQty, byAllocation);
        });
    }

    /** Posts a batch's consumption, waste and released stock inside the caller's transaction. */
    CuttingRecord completeIn(Connection c, long actor, String key, CuttingRecord batch, long completedQty,
                             Map<Long, CuttingConsumptionInput> byAllocation) throws SQLException {
        long cuttingId = batch.id();
        if (cutting.operationExists(c, key) || batch.status() == CuttingStatus.COMPLETED) {
            throw duplicate("Cutting completion was already posted");
        }
        planned(batch);
        if (completedQty != batch.plannedQuantity()) throw rule("A cutting batch must complete its planned quantity");
        ProductionOrder order = production(c, batch.productionOrderId());
        if (order.status() != ProductionStatus.CUTTING) throw rule("Production is not in cutting");
        validateConsumption(c, batch, completedQty, byAllocation);
        for (var allocation : batch.allocations()) {
            var input = byAllocation.get(allocation.id());
            if (input.grossQty() > 0) {
                posting.settle(c, actor, "CUT_CONSUME:" + cuttingId + ":" + allocation.id(),
                        allocation.reservationId(), input.grossQty(), true);
            }
            long unused = allocation.quantity() - input.grossQty();
            if (unused > 0) {
                posting.settle(c, actor, "CUT_RELEASE:" + cuttingId + ":" + allocation.id(),
                        allocation.reservationId(), unused, false);
            }
            cutting.consumption(c, cuttingId, allocation.id(), input.grossQty(), input.wasteQty());
        }
        cutting.complete(c, cuttingId, completedQty, key);
        cutting.completedNow(c, cuttingId);
        ActivityRepository.record(c,actor,"Cutting","COMPLETED",batch.cuttingNumber(),"Completed units: "+completedQty);
        if (cutting.completedQuantity(c, order.id()) == order.quantity()) {
            production.status(c, order.id(), ProductionStatus.SEWING);
            production.history(c, order.id(), order.status(), ProductionStatus.SEWING, actor);
        }
        return record(c, cuttingId);
    }

    private void validateConsumption(Connection c, CuttingRecord batch, long completed,
                                     Map<Long, CuttingConsumptionInput> inputs) throws SQLException {
        var expectedIds = new HashSet<Long>();
        batch.allocations().forEach(a -> expectedIds.add(a.id()));
        if (!expectedIds.equals(inputs.keySet())) invalid("Inputs must cover exactly this cutting batch's allocations");
        var useful = new HashMap<Long, Long>();
        try {
            for (var allocation : batch.allocations()) {
                var input = inputs.get(allocation.id());
                if (input.grossQty() > allocation.quantity()) throw rule("Consumption exceeds the fabric allocation");
                var reservation = stock.reservation(c, allocation.reservationId()).orElseThrow(() -> missing("Reservation"));
                if (!reservation.status().equals("ACTIVE") || reservation.remainingQuantity() != allocation.quantity()) {
                    throw rule("Cutting allocation reservation has already been changed");
                }
                var lot = stock.findLot(c, allocation.lotId()).orElseThrow(() -> missing("Stock lot"));
                MaterialUnit unit = stock.materialUnit(c, lot.materialId()).orElseThrow(() -> missing("Material"));
                if (unit == MaterialUnit.PIECE && (input.grossQty() % 1000 != 0 || input.wasteQty() % 1000 != 0)) {
                    invalid("Piece consumption and waste must be whole units");
                }
                useful.merge(lot.materialId(), input.usefulQuantity(), Math::addExact);
            }
            var snapshot = production.snapshot(c, batch.productionOrderId());
            var expectedMaterials = new HashSet<Long>();
            for (var material : snapshot) {
                expectedMaterials.add(material.materialId());
                long required = Math.multiplyExact(material.quantityPerUnit(), completed);
                if (useful.getOrDefault(material.materialId(), 0L) != required) {
                    throw rule("Useful cutting consumption must exactly match the production BOM snapshot");
                }
            }
            if (!expectedMaterials.containsAll(useful.keySet())) throw rule("Consumption includes a material outside the production snapshot");
        } catch (ArithmeticException overflow) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "Cutting quantity exceeds the supported integer range", overflow);
        }
    }

    public CuttingRecord cancel(Session session, long cuttingId) {
        id(cuttingId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            return cancelIn(c, actor, record(c, cuttingId));
        });
    }

    /** Releases a planned batch's reservations and cancels it inside the caller's transaction. */
    CuttingRecord cancelIn(Connection c, long actor, CuttingRecord batch) throws SQLException {
        planned(batch);
        for (var allocation : batch.allocations()) {
            var reservation = stock.reservation(c, allocation.reservationId()).orElseThrow(() -> missing("Reservation"));
            if (reservation.remainingQuantity() != allocation.quantity() || !reservation.status().equals("ACTIVE")) {
                throw rule("Cutting allocation reservation has already been changed");
            }
            posting.settle(c, actor, "CUT_CANCEL:" + batch.id() + ":" + allocation.id(),
                    allocation.reservationId(), allocation.quantity(), false);
        }
        cutting.cancel(c, batch.id());
        ActivityRepository.record(c,actor,"Cutting","CANCELLED",batch.cuttingNumber(),"Cutting batch #"+batch.id()); return record(c, batch.id());
    }

    public CuttingRecord get(Session session, long cuttingId) {
        id(cuttingId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return record(c, cuttingId); });
    }

    public List<CuttingRecord> list(Session session, long productionId) { return list(session, productionId, 100, 0); }
    public List<CuttingRecord> list(Session session, long productionId, int limit, int offset) {
        id(productionId); page(limit, offset);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS); production(c, productionId);
            return cutting.list(c, productionId, limit, offset);
        });
    }

    CuttingRecord record(Connection c, long id) throws SQLException { return cutting.find(c, id).orElseThrow(() -> missing("Cutting record")); }
    private ProductionOrder production(Connection c, long id) throws SQLException { return production.find(c, id).orElseThrow(() -> missing("Production order")); }
    static void planned(CuttingRecord record) { if (record.status() != CuttingStatus.PLANNED) throw rule("Only a planned cutting batch can be changed"); }
    static void units(long quantity) { if (quantity <= 0 || quantity > 1_000_000_000L) invalid("Cutting units must be 1 to 1000000000 whole units"); }
    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
    private static RegulonException duplicate(String message) { return new RegulonException(ErrorCode.DUPLICATE_OPERATION, message); }
}
