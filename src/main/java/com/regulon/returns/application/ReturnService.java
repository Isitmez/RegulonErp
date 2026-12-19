package com.regulon.returns.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.returns.domain.ReplacementDispatch;
import com.regulon.returns.domain.ReturnRecord;
import com.regulon.returns.domain.ReturnRelease;
import com.regulon.returns.domain.ReturnStatus;
import com.regulon.returns.domain.ReturnView;
import com.regulon.returns.domain.ReturnableItem;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.returns.persistence.ReturnRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * Customer returns: RECEIVED → REWORK → RESOLVED (or SCRAPPED), then a separate immutable quality release that
 * classifies the reworked units; approved units can be dispatched as replacements. Rework completion keeps units
 * quarantined until that release.
 */
public final class ReturnService implements ReturnServiceApi {
    private final TransactionManager tx;
    private final Authorization auth;
    private final ReturnRepository repository;

    public ReturnService(TransactionManager tx, Authorization auth, ReturnRepository repository) {
        this.tx = Objects.requireNonNull(tx);
        this.auth = Objects.requireNonNull(auth);
        this.repository = Objects.requireNonNull(repository);
    }

    // ------------------------------------------------------------------ returns

    public ReturnRecord create(Session s, String number, long shipmentItemId, long quantity, String reason) {
        return receive(s, code(number), shipmentItemId, quantity, reason);
    }

    /** Receives returned pieces of a posted shipment line; a null or blank number takes the next RET-0001 style number. */
    public ReturnRecord receive(Session s, String number, long shipmentItemId, long quantity, String reason) {
        String typed = number == null || number.isBlank() ? null : code(number), explanation = required(reason, "Reason", 1000);
        id(shipmentItemId); quantity(quantity, false);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_SHIPMENTS);
            String normalized = typed != null ? typed : Numbering.next(c, DocumentType.RETURN, 0);
            repository.validateAvailable(c, shipmentItemId, quantity);
            var result = repository.insert(c, normalized, shipmentItemId, quantity, explanation);
            event(c, result, "RETURN_RECEIVED", "Quantity: " + quantity, actor);
            return result;
        });
    }

    public ReturnRecord get(Session s, long id) {
        id(id);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repository.find(c, id).orElseThrow(() -> missing("Return"));
        });
    }

    public List<ReturnRecord> list(Session s, int limit, int offset) {
        page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repository.list(c, limit, offset);
        });
    }

    public ReturnRecord startRework(Session s, long id, String notes) { return transition(s, id, ReturnStatus.REWORK, notes); }

    public ReturnRecord resolve(Session s, long id, boolean scrapped, String notes) {
        return transition(s, id, scrapped ? ReturnStatus.SCRAPPED : ReturnStatus.RESOLVED, notes);
    }

    private ReturnRecord transition(Session s, long id, ReturnStatus next, String notes) {
        id(id);
        String explanation = required(notes, "Resolution notes", 2000);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_QUALITY);
            var row = repository.find(c, id).orElseThrow(() -> missing("Return"));
            if (!allowed(row.status(), next)) throw new RegulonException(ErrorCode.BUSINESS_RULE, "Invalid return transition");
            var updated = repository.transition(c, row, next, explanation);
            event(c, updated, "RETURN_" + next.name(), "Corrective action recorded", actor);
            return updated;
        });
    }

    private static boolean allowed(ReturnStatus current, ReturnStatus next) {
        return switch (next) {
            case REWORK -> current == ReturnStatus.RECEIVED;
            case RESOLVED -> current == ReturnStatus.REWORK;
            case SCRAPPED -> current == ReturnStatus.RECEIVED || current == ReturnStatus.REWORK;
            case RECEIVED -> false;
        };
    }

    // ------------------------------------------------------------------ quality release

    public ReturnRelease release(Session s, long returnId, long warehouseId, long accepted, long rejected, String notes) {
        id(returnId); id(warehouseId); quantity(accepted, true); quantity(rejected, true);
        String explanation = required(notes, "Quality notes", 2000);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_QUALITY);
            var row = repository.find(c, returnId).orElseThrow(() -> missing("Return"));
            if (repository.releaseForReturn(c, returnId).isPresent()) throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Return already inspected");
            if (row.status() != ReturnStatus.RESOLVED || accepted + rejected != row.quantity())
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "Classify the full completed rework quantity");
            if (!repository.warehouseExists(c, warehouseId)) throw missing("Warehouse");
            var released = repository.release(c, returnId, warehouseId, accepted, rejected, explanation, actor);
            event(c, row, "RETURN_QC_RELEASED", "Accepted: " + accepted + "; rejected: " + rejected, actor);
            return released;
        });
    }

    public List<ReturnRelease> releases(Session s, int limit, int offset) {
        page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repository.releases(c, limit, offset);
        });
    }

    // ------------------------------------------------------------------ replacements

    public ReplacementDispatch dispatchReplacement(Session s, long releaseId, String number, long quantity, String receiver, String address) {
        String typed = number == null || number.isBlank() ? null : code(number);
        id(releaseId); quantity(quantity, false);
        String to = required(receiver, "Receiver", 200), where = required(address, "Address", 1000);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_SHIPMENTS);
            String dispatchNumber = typed != null ? typed : Numbering.next(c, DocumentType.REPLACEMENT, 0);
            var release = repository.releaseById(c, releaseId).orElseThrow(() -> missing("Return release"));
            if (quantity > release.availableQuantity()) throw new RegulonException(ErrorCode.BUSINESS_RULE, "Replacement exceeds approved returned stock");
            var result = repository.dispatch(c, dispatchNumber, releaseId, quantity, to, where, actor);
            var row = repository.find(c, release.returnId()).orElseThrow(() -> missing("Return"));
            event(c, row, "REPLACEMENT_DISPATCHED", "Dispatch: " + dispatchNumber + "; quantity: " + quantity, actor);
            return result;
        });
    }

    public ReplacementDispatch markReplacementDelivered(Session s, long dispatchId) {
        id(dispatchId);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_SHIPMENTS);
            var dispatch = repository.replacement(c, dispatchId).orElseThrow(() -> missing("Replacement dispatch"));
            if (dispatch.delivered()) throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Replacement already delivered");
            var release = repository.releaseById(c, dispatch.releaseId()).orElseThrow(() -> missing("Return release"));
            var result = repository.deliver(c, dispatchId, actor);
            var row = repository.find(c, release.returnId()).orElseThrow(() -> missing("Return"));
            event(c, row, "REPLACEMENT_DELIVERED", "Dispatch: " + dispatch.number(), actor);
            return result;
        });
    }

    /** Returns with their origin, quality release and replacement progress (latest 500). */
    public List<ReturnView> views(Session s) {
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repository.views(c, 500);
        });
    }

    /** Posted shipment lines that still have pieces the customer can return (latest 300). */
    public List<ReturnableItem> returnable(Session s) {
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repository.returnable(c, 300);
        });
    }

    public List<ReplacementDispatch> replacements(Session s, int limit, int offset) {
        page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repository.replacements(c, limit, offset);
        });
    }

    // ------------------------------------------------------------------ helpers

    /** Writes the return's own event trail and the shared activity history. */
    private void event(Connection c, ReturnRecord row, String action, String detail, long actor) throws SQLException {
        repository.event(c, row.id(), action, detail, actor);
        ActivityRepository.record(c, actor, "Returns", action, row.returnNumber(), detail);
    }

    private static void quantity(long value, boolean zeroAllowed) {
        if (value < (zeroAllowed ? 0 : 1) || value > 1_000_000_000L) invalid("Supported whole-piece quantity required");
    }
}
