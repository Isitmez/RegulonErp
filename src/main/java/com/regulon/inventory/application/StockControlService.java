package com.regulon.inventory.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.costing.domain.MinorMoney;
import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.StockControlRepository;
import com.regulon.inventory.persistence.StockRepository;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.purchasing.persistence.PurchasePlanningRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Stock overview across warehouses, lots and movements per material, minimum levels and stock counts. */
public final class StockControlService implements StockControlServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final StockControlRepository control;
    private final StockRepository stock;
    private final StockPosting posting;
    private final PurchasePlanningRepository planning;

    public StockControlService(TransactionManager transactions, Authorization authorization, StockControlRepository control, StockRepository stock,
                               StockPosting posting, PurchasePlanningRepository planning) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.control = Objects.requireNonNull(control);
        this.stock = Objects.requireNonNull(stock);
        this.posting = Objects.requireNonNull(posting);
        this.planning = Objects.requireNonNull(planning);
    }

    // ------------------------------------------------------------------ overview

    /** Every material with company stock, value, open purchases, open production need, minimum level and a state. */
    public InventoryOverview overview(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var needed = new HashMap<Long, Long>();
            var supplied = planning.customerSupplied(c);
            for (var need : planning.needs(c)) {
                if (supplied.contains(need.customerId() + ":" + need.materialId())) continue; // the customer brings it
                needed.merge(need.materialId(), Math.max(0, need.gross() - need.reserved()), Long::sum);
            }
            var materials = new ArrayList<InventoryOverview.MaterialStock>();
            long value = 0, below = 0, shortCount = 0, lots = 0;
            for (var row : control.materials(c)) {
                long available = row.onHand() - row.reserved(), need = needed.getOrDefault(row.id(), 0L);
                Long rowValue = row.unitCost() == null ? null : row.onHand() <= 0 ? 0L : MinorMoney.materialCost(row.onHand(), row.unitCost());
                var state = available <= 0 && (need > 0 || row.minimum() != null) ? InventoryOverview.State.OUT
                        : need > available + row.onOrder() ? InventoryOverview.State.SHORT
                        : row.minimum() != null && available < row.minimum() ? InventoryOverview.State.LOW : InventoryOverview.State.OK;
                if (rowValue != null) value = MinorMoney.add(value, rowValue);
                if (row.minimum() != null && available < row.minimum()) below++;
                if (state == InventoryOverview.State.OUT || state == InventoryOverview.State.SHORT) shortCount++;
                lots += row.lots();
                materials.add(new InventoryOverview.MaterialStock(row.id(), row.code(), row.name(), row.unit(), row.category(), row.onHand(), row.reserved(),
                        available, row.customerOwned(), row.unitCost(), rowValue, row.minimum(), row.onOrder(), need, row.lots(), state));
            }
            materials.sort(Comparator.comparing(InventoryOverview.MaterialStock::state).thenComparing(InventoryOverview.MaterialStock::code));
            return new InventoryOverview(value, below, shortCount, lots, materials);
        });
    }

    /** Lots and rolls of a material with stock, oldest first, with their age in days. */
    public List<StockLotRow> lots(Session session, long materialId) {
        id(materialId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            if (!control.materialExists(c, materialId)) throw missing("Material");
            var now = Instant.now(); var result = new ArrayList<StockLotRow>();
            for (var lot : control.lots(c, materialId)) {
                Integer age = lot.receivedAt() == null ? null : (int) Duration.between(Instant.parse(lot.receivedAt()), now).toDays();
                result.add(new StockLotRow(lot.lotId(), lot.lotCode(), lot.rollCode(), lot.shade(), lot.warehouseId(), lot.warehouse(), lot.owner(), lot.onHand(),
                        lot.reserved(), lot.receivedAt(), age));
            }
            return List.copyOf(result);
        });
    }

    /** The latest movements of a material, newest first. */
    public List<StockMovementRow> movements(Session session, long materialId, int limit) {
        id(materialId);
        if (limit < 1 || limit > 500) invalid("Limit must be 1 to 500");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            if (!control.materialExists(c, materialId)) throw missing("Material");
            return control.movements(c, materialId, limit);
        });
    }

    // ------------------------------------------------------------------ minimum levels

    public Map<Long, Long> levels(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return control.levels(c); });
    }

    /** Sets minimum stock per material (thousandths); null or zero removes the minimum. Materials not listed keep theirs. */
    public Map<Long, Long> saveLevels(Session session, Map<Long, Long> minimums) {
        if (minimums == null || minimums.isEmpty() || minimums.size() > 5_000) invalid("Enter 1 to 5000 minimum levels");
        for (var entry : minimums.entrySet()) {
            if (entry.getKey() == null) invalid("Material is required");
            id(entry.getKey());
            if (entry.getValue() != null && (entry.getValue() < 0 || entry.getValue() > StockQuantities.MAXIMUM)) invalid("Minimum stock is out of range");
        }
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_INVENTORY);
            for (var entry : minimums.entrySet()) {
                var unit = stock.materialUnit(c, entry.getKey()).orElseThrow(() -> missing("Material"));
                if (unit == MaterialUnit.PIECE && entry.getValue() != null && entry.getValue() % StockQuantities.SCALE != 0) invalid("Piece minimums must be whole units");
                control.setLevel(c, entry.getKey(), entry.getValue());
            }
            ActivityRepository.record(c, actor, "Inventory", "MINIMUMS_SAVED", minimums.size() + " material(s)", "");
            return control.levels(c);
        });
    }

    // ------------------------------------------------------------------ stock counts

    /** Starts a count of a warehouse: every lot with stock is listed with its current quantity. One open count per warehouse. */
    public StockCount startCount(Session session, long warehouseId, String note) {
        id(warehouseId);
        String text = optional(note, "Note", 500);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_INVENTORY);
            if (!stock.warehouseExists(c, warehouseId)) throw missing("Warehouse");
            if (control.openCount(c, warehouseId).isPresent()) throw rule("This warehouse already has an open count; finish or cancel it first");
            String number = Numbering.next(c, DocumentType.COUNT, 0);
            long id = control.insertCount(c, number, warehouseId, text, actor);
            var count = count(c, id);
            if (count.lines().isEmpty()) throw rule("The warehouse has no stock to count");
            ActivityRepository.record(c, actor, "Inventory", "COUNT_STARTED", number, count.lines().size() + " lot(s) in " + count.warehouse());
            return count;
        });
    }

    /** Enters counted quantities (lot id → thousandths; null clears a line) on an open count. */
    public StockCount saveCounts(Session session, long countId, Map<Long, Long> counted) {
        id(countId);
        if (counted == null || counted.isEmpty() || counted.size() > 10_000) invalid("Enter 1 to 10000 counted quantities");
        for (var entry : counted.entrySet()) {
            if (entry.getKey() == null) invalid("Lot is required");
            id(entry.getKey());
            if (entry.getValue() != null && (entry.getValue() < 0 || entry.getValue() > StockQuantities.MAXIMUM)) invalid("Counted quantity is out of range");
        }
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.MANAGE_INVENTORY);
            var count = draft(c, countId);
            var units = new HashMap<Long, MaterialUnit>();
            for (var line : count.lines()) units.put(line.lotId(), line.unit());
            for (var entry : counted.entrySet()) {
                var unit = units.get(entry.getKey());
                if (unit == null) throw rule("Lot #" + entry.getKey() + " is not part of this count");
                if (unit == MaterialUnit.PIECE && entry.getValue() != null && entry.getValue() % StockQuantities.SCALE != 0) invalid("Pieces must be counted in whole units");
                control.setCounted(c, countId, entry.getKey(), entry.getValue());
            }
            return count(c, countId);
        });
    }

    /**
     * Posts a count: every counted line that differs from its expected quantity becomes a stock adjustment, all in one
     * transaction. Refused when stock of a counted lot moved after the count started, or a count goes below reservations.
     */
    public StockCount postCount(Session session, long countId) {
        id(countId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_INVENTORY);
            var count = draft(c, countId);
            if (count.countedLines() == 0) throw rule("Enter at least one counted quantity before posting");
            var moved = count.lines().stream().filter(l -> l.isCounted() && l.moved()).map(l -> l.materialCode() + " " + l.lotCode()
                    + (l.rollCode().isEmpty() ? "" : "/" + l.rollCode())).toList();
            if (!moved.isEmpty()) throw rule("Stock moved during the count for " + String.join(", ", moved) + "; start a new count for these lots");
            int adjusted = 0;
            for (var line : count.lines()) {
                if (line.difference() == 0) continue;
                posting.adjust(c, actor, "COUNT:" + countId + ":" + line.lotId(), line.lotId(), line.difference());
                adjusted++;
            }
            control.status(c, countId, StockCount.Status.POSTED, actor);
            ActivityRepository.record(c, actor, "Inventory", "COUNT_POSTED", count.countNumber(), adjusted + " adjustment(s); value "
                    + java.math.BigDecimal.valueOf(count.differenceValueMinor(), 2).toPlainString() + " TRY");
            return count(c, countId);
        });
    }

    public StockCount cancelCount(Session session, long countId) {
        id(countId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_INVENTORY);
            var count = draft(c, countId);
            control.status(c, countId, StockCount.Status.CANCELLED, null);
            ActivityRepository.record(c, actor, "Inventory", "COUNT_CANCELLED", count.countNumber(), "");
            return count(c, countId);
        });
    }

    public StockCount count(Session session, long countId) {
        id(countId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return count(c, countId); });
    }

    /** The latest counts, newest first. */
    public List<StockCount> counts(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var result = new ArrayList<StockCount>();
            for (long id : control.recentCounts(c, 30)) result.add(count(c, id));
            return List.copyOf(result);
        });
    }

    private StockCount draft(Connection c, long id) throws SQLException {
        var count = count(c, id);
        if (count.status() != StockCount.Status.DRAFT) throw rule("Count " + count.countNumber() + " is already " + count.status().name().toLowerCase(Locale.ROOT));
        return count;
    }

    private StockCount count(Connection c, long id) throws SQLException { return control.count(c, id).orElseThrow(() -> missing("Stock count")); }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
}
