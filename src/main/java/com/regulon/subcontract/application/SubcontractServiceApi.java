package com.regulon.subcontract.application;

import com.regulon.costing.domain.OperationCost;
import com.regulon.security.domain.Session;
import com.regulon.subcontract.domain.SubcontractCandidate;
import com.regulon.subcontract.domain.SubcontractJob;
import com.regulon.subcontract.domain.SubcontractView;
import java.time.LocalDate;
import java.util.List;
import java.util.OptionalLong;

public interface SubcontractServiceApi {
    SubcontractJob create(Session session, String jobNumber, long productionId, long supplierId, long quantity, LocalDate dueDate, long agreedCostMinor);
    SubcontractJob attachSewing(Session session, long jobId, long sewingRecordId);
    SubcontractJob send(Session session, long id);
    SubcontractJob start(Session session, String jobNumber, long sewingRecordId, long supplierId, long quantity, LocalDate dueDate,
                                long agreedCostMinor, boolean sendNow);
    SubcontractJob receive(Session session, String operationKey, long id, long accepted, long rejected);
    OperationCost postCost(Session session, long jobId);
    List<SubcontractView> views(Session session);
    List<SubcontractCandidate> candidates(Session session);
    OptionalLong linkedSewing(Session session, long jobId);
    boolean costPosted(Session session, long jobId);
    SubcontractJob get(Session session, long id);
    List<SubcontractJob> list(Session session, int limit, int offset);
}
