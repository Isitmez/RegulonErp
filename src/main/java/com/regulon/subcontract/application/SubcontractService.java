package com.regulon.subcontract.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.costing.application.OperationCostPosting;
import com.regulon.costing.domain.OperationCost;
import com.regulon.costing.persistence.CostRepository;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.SewingRecord;
import com.regulon.sewing.domain.SewingStatus;
import com.regulon.sewing.persistence.SewingRepository;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.subcontract.domain.SubcontractCandidate;
import com.regulon.subcontract.domain.SubcontractJob;
import com.regulon.subcontract.domain.SubcontractStatus;
import com.regulon.subcontract.domain.SubcontractView;
import com.regulon.subcontract.persistence.SubcontractRepository;
import com.regulon.suppliers.persistence.SupplierRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * Work handed to external workshops: DRAFT → (link a sewing record) → SENT → RECEIVED, then post the agreed cost once.
 * Workshop receipts progress the linked sewing record atomically; quality approval remains an explicit separate step.
 */
public final class SubcontractService implements SubcontractServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SubcontractRepository jobs;
    private final ProductionRepository productions;
    private final SupplierRepository suppliers;

    public SubcontractService(TransactionManager transactions, Authorization authorization, SubcontractRepository jobs,
                              ProductionRepository productions, SupplierRepository suppliers) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.jobs = Objects.requireNonNull(jobs);
        this.productions = Objects.requireNonNull(productions);
        this.suppliers = Objects.requireNonNull(suppliers);
    }

    // ------------------------------------------------------------------ jobs

    public SubcontractJob create(Session session, String jobNumber, long productionId, long supplierId, long quantity, LocalDate dueDate, long agreedCostMinor) {
        String number = code(jobNumber);
        id(productionId); id(supplierId);
        terms(quantity, dueDate, agreedCostMinor);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            return job(c, createIn(c, actor, number, productionId, supplierId, quantity, dueDate, agreedCostMinor));
        });
    }

    /** Links the job to an in-progress sewing record whose pending units the workshop will complete. */
    public SubcontractJob attachSewing(Session session, long jobId, long sewingRecordId) {
        id(jobId); id(sewingRecordId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            return attachIn(c, actor, jobId, sewingRecordId);
        });
    }

    public SubcontractJob send(Session session, long id) {
        id(id);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            sendIn(c, actor, id);
            return job(c, id);
        });
    }

    /**
     * Gives pending pieces of an in-progress sewing record to a workshop in one step: creates the job for that record's
     * production (a blank number takes the next SUB-0001 style number), links the record and, with {@code sendNow}, sends it.
     */
    public SubcontractJob start(Session session, String jobNumber, long sewingRecordId, long supplierId, long quantity, LocalDate dueDate,
                                long agreedCostMinor, boolean sendNow) {
        String typed = jobNumber == null || jobNumber.isBlank() ? null : code(jobNumber);
        id(sewingRecordId); id(supplierId);
        terms(quantity, dueDate, agreedCostMinor);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var record = sewing(c, sewingRecordId);
            String number = typed != null ? typed : Numbering.next(c, DocumentType.SUBCONTRACT, 0);
            long id = createIn(c, actor, number, record.productionOrderId(), supplierId, quantity, dueDate, agreedCostMinor);
            attachIn(c, actor, id, sewingRecordId);
            if (sendNow) sendIn(c, actor, id);
            return job(c, id);
        });
    }

    private long createIn(Connection c, long actor, String number, long productionId, long supplierId, long quantity, LocalDate dueDate, long agreedCostMinor) throws SQLException {
        var production = productions.find(c, productionId).orElseThrow(() -> missing("Production order"));
        if (production.status() == ProductionStatus.CANCELLED) throw rule("Cancelled production cannot be subcontracted");
        var supplier = suppliers.find(c, supplierId).orElseThrow(() -> missing("Supplier"));
        if (dueDate.isBefore(production.plannedStart())) invalid("Due date cannot precede planned production start");
        if (quantity > production.quantity() - jobs.assigned(c, productionId)) throw rule("Subcontract assignments exceed production quantity");
        long id = jobs.insert(c, number, productionId, supplierId, quantity, dueDate, agreedCostMinor, actor);
        ActivityRepository.record(c, actor, "Subcontracting", "CREATED", number,
                production.productionNumber() + " · " + quantity + " pcs → " + supplier.name() + " · due " + dueDate);
        return id;
    }

    private SubcontractJob attachIn(Connection c, long actor, long jobId, long sewingRecordId) throws SQLException {
        var job = job(c, jobId);
        if (job.status() == SubcontractStatus.RECEIVED) throw rule("Completed jobs cannot be linked");
        if (jobs.sewingLink(c, jobId).isPresent()) throw duplicate();
        var record = sewing(c, sewingRecordId);
        activeProduction(c, job.productionOrderId());
        if (record.productionOrderId() != job.productionOrderId() || record.status() != SewingStatus.IN_PROGRESS)
            throw rule("Choose an in-progress sewing record belonging to this production");
        if (job.remainingQuantity() > record.pendingQuantity() - jobs.reserved(c, sewingRecordId, jobId))
            throw rule("Workshop assignment exceeds unreserved sewing quantity");
        jobs.attach(c, job, sewingRecordId, actor);
        ActivityRepository.record(c, actor, "Subcontracting", "SEWING_LINKED", job.jobNumber(),
                record.sewingNumber() + "; historical receipt quantities remain unchanged");
        return job;
    }

    private void sendIn(Connection c, long actor, long id) throws SQLException {
        var job = job(c, id);
        if (job.status() != SubcontractStatus.DRAFT) throw duplicate();
        if (productions.find(c, job.productionOrderId()).orElseThrow(() -> missing("Production order")).status() == ProductionStatus.CANCELLED)
            throw rule("Cancelled production cannot be subcontracted");
        linkedRecord(c, job);
        activeProduction(c, job.productionOrderId());
        jobs.send(c, id, actor);
        ActivityRepository.record(c, actor, "Subcontracting", "SENT", job.jobNumber(), job.quantity() + " pcs sent to the workshop");
    }

    private static void terms(long quantity, LocalDate dueDate, long agreedCostMinor) {
        if (quantity <= 0 || quantity > 1_000_000_000L || dueDate == null || agreedCostMinor < 0 || agreedCostMinor > 1_000_000_000_000L)
            invalid("Invalid subcontract quantity, date or cost");
    }

    /**
     * Records workshop output: advances the linked sewing record by the accepted/rejected units and, once all cutting
     * and sewing of the production is processed, moves the production into quality control.
     */
    public SubcontractJob receive(Session session, String operationKey, long id, long accepted, long rejected) {
        id(id);
        String key = required(operationKey, "Receipt operation key", 128);
        if (accepted < 0 || rejected < 0 || accepted > 1_000_000_000L || rejected > 1_000_000_000L || accepted + rejected == 0)
            invalid("Receipt quantities must be nonnegative and total must be positive");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTION);
            var job = job(c, id);
            if (jobs.receiptExists(c, key) || job.status() == SubcontractStatus.RECEIVED) throw duplicate();
            if (job.status() != SubcontractStatus.SENT) throw rule("Subcontract job must be sent before receipt");
            if (accepted + rejected > job.remainingQuantity()) throw rule("Receipt exceeds outstanding subcontract quantity");
            var sewing = linkedRecord(c, job);
            var production = activeProduction(c, job.productionOrderId());
            if (accepted + rejected > sewing.pendingQuantity() - jobs.reserved(c, sewing.id(), job.id()))
                throw rule("Workshop receipt exceeds reserved sewing quantity");

            var sewingRepository = new SewingRepository();
            long completed = sewing.completedQuantity() + accepted, failed = sewing.rejectedQuantity() + rejected;
            var status = completed + failed == sewing.receivedQuantity() ? SewingStatus.COMPLETED : SewingStatus.IN_PROGRESS;
            sewingRepository.updateProgress(c, sewing.id(), completed, failed, status);
            String progressKey = "sc-" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
            sewingRepository.progress(c, progressKey, sewing.id(), accepted, rejected, rejected > 0 ? "Workshop rejection: " + job.jobNumber() : null, actor);
            jobs.receipt(c, key, job, accepted, rejected, actor);

            long processed = sewingRepository.processedForProduction(c, production.id());
            long cut = sewingRepository.completedCuttingForProduction(c, production.id());
            if (processed > production.quantity() || cut > production.quantity()) throw rule("Production quantities are inconsistent");
            if (processed == production.quantity() && cut == production.quantity()) {
                productions.status(c, production.id(), ProductionStatus.QUALITY_CONTROL);
                productions.history(c, production.id(), production.status(), ProductionStatus.QUALITY_CONTROL, actor);
            }
            ActivityRepository.record(c, actor, "Subcontracting", "RECEIPT_POSTED", job.jobNumber(),
                    "Accepted: " + accepted + "; rejected: " + rejected + "; sewing #" + sewing.id());
            return job(c, id);
        });
    }

    /** Posts the agreed workshop charge as an operation cost of the production, exactly once per fully received job. */
    public OperationCost postCost(Session session, long jobId) {
        id(jobId);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            var job = job(c, jobId);
            if (job.status() != SubcontractStatus.RECEIVED) throw rule("Receive the entire workshop job before posting agreed cost");
            if (jobs.costPosted(c, jobId)) throw duplicate();
            var cost = new OperationCostPosting(new CostRepository()).record(c, actor, "subcontract-cost-" + jobId, job.productionOrderId(),
                    "Workshop job " + job.jobNumber(), job.agreedCostMinor());
            jobs.linkCost(c, jobId, cost.id());
            ActivityRepository.record(c, actor, "Subcontracting", "COST_POSTED", job.jobNumber(), "Agreed cost minor units: " + job.agreedCostMinor());
            return cost;
        });
    }

    // ------------------------------------------------------------------ reading

    /** Workshop jobs with production, order, garment and workshop names (latest 500). */
    public List<SubcontractView> views(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return jobs.views(c, 500);
        });
    }

    /** In-progress sewing records with pieces that can still be given to a workshop. */
    public List<SubcontractCandidate> candidates(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return jobs.candidates(c);
        });
    }

    public OptionalLong linkedSewing(Session session, long jobId) {
        id(jobId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            job(c, jobId);
            return jobs.sewingLink(c, jobId);
        });
    }

    public boolean costPosted(Session session, long jobId) {
        id(jobId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            job(c, jobId);
            return jobs.costPosted(c, jobId);
        });
    }

    public SubcontractJob get(Session session, long id) {
        id(id);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return job(c, id);
        });
    }

    public List<SubcontractJob> list(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return jobs.list(c, limit, offset);
        });
    }

    // ------------------------------------------------------------------ helpers

    private SewingRecord sewing(Connection c, long record) throws SQLException {
        return new SewingRepository().find(c, record).orElseThrow(() -> missing("Sewing record"));
    }

    private ProductionOrder activeProduction(Connection c, long id) throws SQLException {
        var production = productions.find(c, id).orElseThrow(() -> missing("Production order"));
        if (production.status() != ProductionStatus.CUTTING && production.status() != ProductionStatus.SEWING)
            throw rule("Workshop work requires an active cutting/sewing production stage");
        return production;
    }

    /** The linked sewing record, verified to still belong to the job's production with enough unreserved pending units. */
    private SewingRecord linkedRecord(Connection c, SubcontractJob job) throws SQLException {
        var link = jobs.sewingLink(c, job.id());
        if (link.isEmpty()) throw rule("Link an existing sewing record before sending or receiving workshop work");
        var record = sewing(c, link.getAsLong());
        if (record.productionOrderId() != job.productionOrderId() || record.status() != SewingStatus.IN_PROGRESS
                || job.remainingQuantity() > record.pendingQuantity() - jobs.reserved(c, record.id(), job.id()))
            throw rule("Linked sewing record no longer has enough reserved pending quantity");
        return record;
    }

    private SubcontractJob job(Connection c, long id) throws SQLException {
        return jobs.find(c, id).orElseThrow(() -> missing("Subcontract job"));
    }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
    private static RegulonException duplicate() { return new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Subcontract operation already posted"); }
}
