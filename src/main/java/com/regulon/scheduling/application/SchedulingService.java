package com.regulon.scheduling.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.scheduling.domain.*;
import com.regulon.scheduling.persistence.SchedulingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class SchedulingService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SchedulingRepository scheduling;

    public SchedulingService(TransactionManager transactions, Authorization authorization, SchedulingRepository scheduling) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.scheduling = Objects.requireNonNull(scheduling);
    }

    public List<WorkCenterCapacity> workCenters(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return scheduling.listWorkCenters(c);
        });
    }

    public WorkCenterCapacity updateWorkCenter(Session session, WorkCenterStage stage, long dailyCapacityUnits, boolean workSaturdays) {
        if (stage == null) invalid("Work center stage is required");
        if (dailyCapacityUnits < 1 || dailyCapacityUnits > 1_000_000_000L) {
            invalid("Daily capacity must be between 1 and 1000000000 units");
        }
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var updated = scheduling.updateWorkCenter(c, stage, dailyCapacityUnits, workSaturdays, actor);
            record(c, actor, "Scheduling", "WORK_CENTER_CAPACITY_UPDATED", stage.name(),
                    "Daily capacity: " + dailyCapacityUnits + " units/day; Saturdays: " + workSaturdays);
            return updated;
        });
    }

    public List<SupplierCapacity> supplierCapacities(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return scheduling.listSupplierCapacities(c);
        });
    }

    public SupplierCapacity setSupplierCapacity(Session session, long supplierId, long dailyCapacityUnits, int leadBufferDays) {
        id(supplierId);
        if (dailyCapacityUnits < 1 || dailyCapacityUnits > 1_000_000_000L) {
            invalid("Supplier daily capacity must be between 1 and 1000000000 units");
        }
        if (leadBufferDays < 0 || leadBufferDays > 30) {
            invalid("Supplier lead buffer days must be between 0 and 30");
        }
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            if (!scheduling.supplierExists(c, supplierId)) throw missing("Supplier");
            var updated = scheduling.upsertSupplierCapacity(c, supplierId, dailyCapacityUnits, leadBufferDays, actor);
            record(c, actor, "Scheduling", "SUPPLIER_CAPACITY_UPDATED", updated.supplierCode(),
                    "Supplier #" + supplierId + " (" + updated.supplierName() + "); Daily capacity: "
                            + dailyCapacityUnits + " units/day; buffer: " + leadBufferDays + " days");
            return updated;
        });
    }

    public CapacityOverview analyze(Session session, LocalDate anchorDate) {
        LocalDate baseDate = anchorDate == null ? LocalDate.now() : anchorDate;
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return computeOverview(c, baseDate);
        });
    }

    public LocalDate[] suggestNewProductionDates(Session session, long quantity, LocalDate anchorDate) {
        if (quantity < 1 || quantity > 1_000_000_000L) {
            invalid("Production quantity must be between 1 and 1000000000 units");
        }
        LocalDate baseDate = anchorDate == null ? LocalDate.now() : anchorDate;
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var workCenters = scheduling.listWorkCenters(c);
            var wcMap = new EnumMap<WorkCenterStage, WorkCenterCapacity>(WorkCenterStage.class);
            for (var wc : workCenters) wcMap.put(wc.stage(), wc);
            var cutCap = wcMap.get(WorkCenterStage.CUTTING);
            var sewCap = wcMap.get(WorkCenterStage.SEWING);
            var qcCap = wcMap.get(WorkCenterStage.QUALITY_CONTROL);

            var cutCursor = new CapacityCursor(baseDate, cutCap.dailyCapacityUnits(), cutCap.workSaturdays());
            var sewCursor = new CapacityCursor(baseDate, sewCap.dailyCapacityUnits(), sewCap.workSaturdays());
            var qcCursor = new CapacityCursor(baseDate, qcCap.dailyCapacityUnits(), qcCap.workSaturdays());

            var subLoads = groupSubcontractByProduction(scheduling.listActiveSubcontractLoads(c));
            for (var prod : scheduling.listActiveProductions(c)) {
                long remCut = Math.max(0L, prod.quantity() - prod.cutCompleted());
                long remSub = subLoads.getOrDefault(prod.productionOrderId(), List.of()).stream()
                        .mapToLong(SchedulingRepository.ActiveSubcontractLoad::remainingUnits).sum();
                long totalRemSew = Math.max(0L, prod.quantity() - prod.sewingCompleted() - prod.sewingRejected());
                long remInHouseSew = Math.max(0L, totalRemSew - remSub);
                long remQc = Math.max(0L, (prod.quantity() - prod.sewingRejected()) - prod.qualityDecided());
                if (remCut == 0 && totalRemSew == 0 && remQc == 0) continue;

                LocalDate[] cutWin = cutCursor.allocate(remCut, baseDate);
                LocalDate[] sewWin = sewCursor.allocate(remInHouseSew, cutWin[1]);
                qcCursor.allocate(remQc, sewWin[1]);
            }

            LocalDate[] newCut = cutCursor.allocate(quantity, baseDate);
            LocalDate[] newSew = sewCursor.allocate(quantity, newCut[1]);
            LocalDate[] newQc = qcCursor.allocate(quantity, newSew[1]);
            return new LocalDate[]{newCut[0], newQc[1]};
        });
    }

    public List<ProductionSchedulePlan> autoScheduleActiveOrders(Session session, LocalDate anchorDate) {
        LocalDate baseDate = anchorDate == null ? LocalDate.now() : anchorDate;
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var overview = computeOverview(c, baseDate);
            int updatedCount = 0;
            for (var plan : overview.schedulePlans()) {
                if (plan.remainingCutUnits() > 0 || plan.remainingInHouseSewingUnits() > 0
                        || plan.remainingSubcontractUnits() > 0 || plan.remainingQualityUnits() > 0) {
                    scheduling.updatePlannedDates(c, plan.productionOrderId(), plan.plannedStart(), plan.plannedEnd());
                    updatedCount++;
                }
            }
            record(c, actor, "Scheduling", "AUTO_SCHEDULED", "Active productions",
                    "Rescheduled " + updatedCount + " active production order(s); primary bottleneck: " + overview.primaryBottleneckName());
            return overview.schedulePlans();
        });
    }

    private CapacityOverview computeOverview(Connection c, LocalDate baseDate) throws SQLException {
        var workCenters = scheduling.listWorkCenters(c);
        var supplierCapacities = scheduling.listSupplierCapacities(c);
        var activeProductions = scheduling.listActiveProductions(c);
        var activeSubLoads = scheduling.listActiveSubcontractLoads(c);

        var wcMap = new EnumMap<WorkCenterStage, WorkCenterCapacity>(WorkCenterStage.class);
        for (var wc : workCenters) wcMap.put(wc.stage(), wc);
        var supCapMap = new HashMap<Long, SupplierCapacity>();
        for (var sc : supplierCapacities) supCapMap.put(sc.supplierId(), sc);

        var subByProd = groupSubcontractByProduction(activeSubLoads);
        var subPendingBySupplier = new LinkedHashMap<Long, Long>();
        for (var load : activeSubLoads) {
            subPendingBySupplier.merge(load.supplierId(), load.remainingUnits(), Math::addExact);
        }

        long totalPendingCut = 0L;
        long totalPendingInHouseSewing = 0L;
        long totalPendingQuality = 0L;

        var cutCap = wcMap.get(WorkCenterStage.CUTTING);
        var sewCap = wcMap.get(WorkCenterStage.SEWING);
        var qcCap = wcMap.get(WorkCenterStage.QUALITY_CONTROL);

        var cutCursor = new CapacityCursor(baseDate, cutCap.dailyCapacityUnits(), cutCap.workSaturdays());
        var sewCursor = new CapacityCursor(baseDate, sewCap.dailyCapacityUnits(), sewCap.workSaturdays());
        var qcCursor = new CapacityCursor(baseDate, qcCap.dailyCapacityUnits(), qcCap.workSaturdays());
        var supplierCursors = new HashMap<Long, CapacityCursor>();
        for (var sc : supplierCapacities) {
            supplierCursors.put(sc.supplierId(), new CapacityCursor(baseDate, sc.dailyCapacityUnits(), sewCap.workSaturdays()));
        }

        List<ProductionSchedulePlan> plans = new ArrayList<>();
        for (var prod : activeProductions) {
            long remCut = Math.max(0L, prod.quantity() - prod.cutCompleted());
            var prodSubLoads = subByProd.getOrDefault(prod.productionOrderId(), List.of());
            long remSub = prodSubLoads.stream().mapToLong(SchedulingRepository.ActiveSubcontractLoad::remainingUnits).sum();
            long totalRemSew = Math.max(0L, prod.quantity() - prod.sewingCompleted() - prod.sewingRejected());
            long remInHouseSew = Math.max(0L, totalRemSew - remSub);
            long remQc = Math.max(0L, (prod.quantity() - prod.sewingRejected()) - prod.qualityDecided());

            totalPendingCut = Math.addExact(totalPendingCut, remCut);
            totalPendingInHouseSewing = Math.addExact(totalPendingInHouseSewing, remInHouseSew);
            totalPendingQuality = Math.addExact(totalPendingQuality, remQc);

            if (remCut == 0 && totalRemSew == 0 && remQc == 0) {
                long delay = prod.orderDueDate() != null && prod.plannedEnd().isAfter(prod.orderDueDate())
                        ? ChronoUnit.DAYS.between(prod.orderDueDate(), prod.plannedEnd()) : 0L;
                plans.add(new ProductionSchedulePlan(
                        prod.productionOrderId(), prod.productionNumber(),
                        prod.customerOrderId(), prod.customerOrderNumber(),
                        prod.quantity(), 0L, 0L, 0L, 0L,
                        prod.plannedStart(), prod.plannedStart(),
                        prod.plannedStart(), prod.plannedEnd(),
                        prod.plannedEnd(), prod.plannedEnd(),
                        prod.plannedStart(), prod.plannedEnd(),
                        prod.orderDueDate(), delay, "COMPLETED"));
                continue;
            }

            LocalDate[] cutWin = cutCursor.allocate(remCut, baseDate);
            LocalDate sewStart = null;
            LocalDate sewEnd = cutWin[1];
            if (remInHouseSew > 0) {
                LocalDate[] inHouseWin = sewCursor.allocate(remInHouseSew, cutWin[1]);
                sewStart = inHouseWin[0];
                sewEnd = inHouseWin[1];
            }
            for (var subLoad : prodSubLoads) {
                var sc = supCapMap.get(subLoad.supplierId());
                var supCursor = supplierCursors.computeIfAbsent(subLoad.supplierId(),
                        id -> new CapacityCursor(baseDate, sc == null ? 200L : sc.dailyCapacityUnits(), sewCap.workSaturdays()));
                LocalDate[] subWin = supCursor.allocate(subLoad.remainingUnits(), cutWin[1]);
                int buffer = sc == null ? 1 : sc.leadBufferDays();
                LocalDate subFinish = addWorkdays(subWin[1], buffer, sewCap.workSaturdays());
                if (sewStart == null || subWin[0].isBefore(sewStart)) sewStart = subWin[0];
                if (subFinish.isAfter(sewEnd)) sewEnd = subFinish;
            }
            if (sewStart == null) {
                sewStart = cutWin[1];
                sewEnd = cutWin[1];
            }

            LocalDate[] qcWin = qcCursor.allocate(remQc, sewEnd);
            LocalDate plannedStart = remCut > 0 ? cutWin[0] : (totalRemSew > 0 ? sewStart : qcWin[0]);
            LocalDate plannedEnd = qcWin[1];
            if (plannedEnd.isBefore(plannedStart)) plannedEnd = plannedStart;

            long cutDays = ceilDiv(remCut, cutCap.dailyCapacityUnits());
            long sewDays = Math.max(ceilDiv(remInHouseSew, sewCap.dailyCapacityUnits()),
                    remSub > 0 ? ceilDiv(remSub, 200L) : 0L);
            long qcDays = ceilDiv(remQc, qcCap.dailyCapacityUnits());
            String orderBottleneck = (sewDays >= cutDays && sewDays >= qcDays)
                    ? (remSub > remInHouseSew ? "SUBCONTRACT_SEWING" : "SEWING")
                    : (cutDays >= qcDays ? "CUTTING" : "QUALITY_CONTROL");

            long delayDays = (prod.orderDueDate() != null && plannedEnd.isAfter(prod.orderDueDate()))
                    ? ChronoUnit.DAYS.between(prod.orderDueDate(), plannedEnd) : 0L;

            plans.add(new ProductionSchedulePlan(
                    prod.productionOrderId(), prod.productionNumber(),
                    prod.customerOrderId(), prod.customerOrderNumber(),
                    prod.quantity(), remCut, remInHouseSew, remSub, remQc,
                    cutWin[0], cutWin[1],
                    sewStart, sewEnd,
                    qcWin[0], qcWin[1],
                    plannedStart, plannedEnd,
                    prod.orderDueDate(), delayDays, orderBottleneck));
        }

        // Build bottleneck table across the 3 internal work centers and any subcontract suppliers
        List<RawLoad> rawLoads = new ArrayList<>();
        rawLoads.add(buildRawLoad("WORK_CENTER", "CUTTING", "Cutting Department (In-house)",
                cutCap.dailyCapacityUnits(), totalPendingCut));
        rawLoads.add(buildRawLoad("WORK_CENTER", "SEWING", "Sewing Department (In-house)",
                sewCap.dailyCapacityUnits(), totalPendingInHouseSewing));
        rawLoads.add(buildRawLoad("WORK_CENTER", "QUALITY_CONTROL", "Quality Control Department",
                qcCap.dailyCapacityUnits(), totalPendingQuality));

        for (var sc : supplierCapacities) {
            long pending = subPendingBySupplier.getOrDefault(sc.supplierId(), 0L);
            rawLoads.add(buildRawLoad("SUBCONTRACT_SUPPLIER", "SUPPLIER:" + sc.supplierId(),
                    "#" + sc.supplierId() + " · " + sc.supplierName() + " (Subcontract Workshop)",
                    sc.dailyCapacityUnits(), pending));
        }

        long maxDays = rawLoads.stream().mapToLong(RawLoad::days).max().orElse(0L);
        long maxPendingAtMaxDays = rawLoads.stream()
                .filter(r -> r.days() == maxDays)
                .mapToLong(RawLoad::pending)
                .max().orElse(0L);

        String primaryBottleneckName = "None (No pending workload)";
        List<CapacityBottleneckRow> bottleneckRows = new ArrayList<>();
        boolean bottleneckAssigned = false;
        for (var r : rawLoads) {
            boolean isBottleneck = !bottleneckAssigned && maxDays > 0
                    && r.days() == maxDays && r.pending() == maxPendingAtMaxDays;
            if (isBottleneck) {
                bottleneckAssigned = true;
                primaryBottleneckName = r.name();
            }
            String recommendation;
            if (r.pending() == 0) {
                recommendation = "Idle — available for immediate production assignment";
            } else if (isBottleneck) {
                if ("SEWING".equals(r.key())) {
                    recommendation = "BOTTLENECK — shift excess sewing batches to subcontract workshops or increase daily sewing capacity";
                } else if (r.type().equals("SUBCONTRACT_SUPPLIER")) {
                    recommendation = "BOTTLENECK — rebalance subcontract jobs across other workshops or in-house sewing";
                } else {
                    recommendation = "BOTTLENECK — add overtime shift or increase daily " + r.key().toLowerCase(Locale.ROOT) + " capacity";
                }
            } else if (r.days() >= 5) {
                recommendation = "High backlog (" + r.days() + " workdays) — monitor closely";
            } else {
                recommendation = "Normal operating load (" + r.days() + " workday(s))";
            }
            bottleneckRows.add(new CapacityBottleneckRow(
                    r.type(), r.key(), r.name(), r.dailyCap(), r.pending(), r.days(), r.pct(), isBottleneck, recommendation));
        }

        return new CapacityOverview(workCenters, supplierCapacities, bottleneckRows, plans, primaryBottleneckName, maxDays);
    }

    private static RawLoadRecord buildRawLoadInternal(String type, String key, String name, long dailyCap, long pending) {
        long days = ceilDiv(pending, dailyCap);
        int pct = pending == 0 ? 0 : (int) Math.min(999L, (pending * 100L + dailyCap - 1) / dailyCap);
        return new RawLoadRecord(type, key, name, dailyCap, pending, days, pct);
    }

    private record RawLoadRecord(String type, String key, String name, long dailyCap, long pending, long days, int pct) { }

    private static RawLoad buildRawLoad(String type, String key, String name, long dailyCap, long pending) {
        long days = ceilDiv(pending, dailyCap);
        int pct = pending == 0 ? 0 : (int) Math.min(999L, (pending * 100L + dailyCap - 1) / dailyCap);
        return new RawLoad(type, key, name, dailyCap, pending, days, pct);
    }

    private record RawLoad(String type, String key, String name, long dailyCap, long pending, long days, int pct) { }

    private static Map<Long, List<SchedulingRepository.ActiveSubcontractLoad>> groupSubcontractByProduction(
            List<SchedulingRepository.ActiveSubcontractLoad> loads) {
        Map<Long, List<SchedulingRepository.ActiveSubcontractLoad>> map = new HashMap<>();
        for (var l : loads) {
            map.computeIfAbsent(l.productionOrderId(), ignored -> new ArrayList<>()).add(l);
        }
        return map;
    }

    private static long ceilDiv(long numerator, long denominator) {
        if (numerator <= 0 || denominator <= 0) return 0L;
        return (numerator + denominator - 1L) / denominator;
    }

    static LocalDate nextWorkday(LocalDate date, boolean workSaturdays) {
        LocalDate d = date;
        while (d.getDayOfWeek() == DayOfWeek.SUNDAY || (!workSaturdays && d.getDayOfWeek() == DayOfWeek.SATURDAY)) {
            d = d.plusDays(1);
        }
        return d;
    }

    static LocalDate addWorkdays(LocalDate date, int workdaysToAdd, boolean workSaturdays) {
        LocalDate d = nextWorkday(date, workSaturdays);
        int remaining = Math.max(0, workdaysToAdd);
        while (remaining > 0) {
            d = nextWorkday(d.plusDays(1), workSaturdays);
            remaining--;
        }
        return d;
    }

    private static final class CapacityCursor {
        private final long dailyCapacity;
        private final boolean workSaturdays;
        private LocalDate currentDay;
        private long remainingOnCurrentDay;

        CapacityCursor(LocalDate startDay, long dailyCapacity, boolean workSaturdays) {
            this.dailyCapacity = Math.max(1L, dailyCapacity);
            this.workSaturdays = workSaturdays;
            this.currentDay = nextWorkday(startDay, workSaturdays);
            this.remainingOnCurrentDay = this.dailyCapacity;
        }

        LocalDate[] allocate(long units, LocalDate earliestStart) {
            LocalDate alignedEarliest = nextWorkday(earliestStart, workSaturdays);
            if (alignedEarliest.isAfter(currentDay)) {
                currentDay = alignedEarliest;
                remainingOnCurrentDay = dailyCapacity;
            }
            if (units <= 0) {
                return new LocalDate[]{currentDay, currentDay};
            }
            if (remainingOnCurrentDay == 0) {
                currentDay = nextWorkday(currentDay.plusDays(1), workSaturdays);
                remainingOnCurrentDay = dailyCapacity;
            }
            LocalDate stageStart = currentDay;
            long left = units;
            LocalDate stageEnd = currentDay;
            while (left > 0) {
                if (remainingOnCurrentDay == 0) {
                    currentDay = nextWorkday(currentDay.plusDays(1), workSaturdays);
                    remainingOnCurrentDay = dailyCapacity;
                }
                long take = Math.min(left, remainingOnCurrentDay);
                left -= take;
                remainingOnCurrentDay -= take;
                stageEnd = currentDay;
            }
            return new LocalDate[]{stageStart, stageEnd};
        }
    }
}
