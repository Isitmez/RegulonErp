package com.regulon.quality.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.quality.domain.*;
import com.regulon.quality.persistence.QualityRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Quality decisions and approved finished stock always share the same transaction. */
public final class QualityService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final QualityRepository quality;

    public QualityService(TransactionManager transactions,Authorization authorization,QualityRepository quality) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.quality=Objects.requireNonNull(quality);
    }

    public QualityInspection createInspection(Session session,String inspectionNumber,long sewingRecordId,long warehouseId,long inspectedQty) {
        String number=code(inspectionNumber);id(sewingRecordId);id(warehouseId);quantity(inspectedQty,false);
        return transactions.inTransaction(connection->{
            long actor=authorization.require(connection,session,Permission.MANAGE_QUALITY);
            var source=quality.sewing(connection,sewingRecordId).orElseThrow(()->missing("Sewing record"));
            if(!source.productionStatus().equals("QUALITY_CONTROL"))rule("Production is not ready for quality inspection");
            if(!quality.warehouseExists(connection,warehouseId))throw missing("Warehouse");
            long allocated=quality.inspectedFromSewing(connection,sewingRecordId);
            if(inspectedQty>source.completedQuantity()-allocated)rule("Inspection exceeds unallocated valid sewing quantity");
            return quality.insert(connection,number,sewingRecordId,source.productionOrderId(),warehouseId,inspectedQty,actor);
        });
    }

    public QualityInspection decide(Session session,String operationKey,long inspectionId,long acceptedQty,long rejectedQty,String rejectionReason) {
        id(inspectionId);String key=required(operationKey,"Quality operation key",128);
        quantity(acceptedQty,true);quantity(rejectedQty,true);
        if(acceptedQty+rejectedQty==0)invalid("Quality decision must classify at least one piece");
        String reason=optional(rejectionReason,"Rejection reason",500);
        if(rejectedQty>0 && reason==null)invalid("A rejection reason is required");
        if(rejectedQty==0 && reason!=null)invalid("A rejection reason requires rejected pieces");
        return transactions.inTransaction(connection->{
            long actor=authorization.require(connection,session,Permission.MANAGE_QUALITY);
            if(quality.operationExists(connection,key))throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Quality decision was already posted");
            var inspection=quality.find(connection,inspectionId).orElseThrow(()->missing("Quality inspection"));
            var source=quality.sewing(connection,inspection.sewingRecordId()).orElseThrow(()->missing("Sewing record"));
            if(!source.productionStatus().equals("QUALITY_CONTROL"))rule("Production is not in quality control");
            if(inspection.status()!=InspectionStatus.PENDING || acceptedQty+rejectedQty>inspection.pendingQuantity())rule("Decision exceeds pending inspection quantity");
            long accepted=inspection.acceptedQuantity()+acceptedQty,rejected=inspection.rejectedQuantity()+rejectedQty;
            var status=accepted+rejected==inspection.inspectedQuantity()?InspectionStatus.COMPLETED:InspectionStatus.PENDING;
            quality.update(connection,inspectionId,accepted,rejected,status);
            long decision=quality.decision(connection,key,inspectionId,acceptedQty,rejectedQty,reason,actor);
            if(acceptedQty>0) {
                long stock=quality.addApproved(connection,inspection.productionOrderId(),source.variantId(),inspection.warehouseId(),acceptedQty);
                quality.approvalMovement(connection,decision,stock,acceptedQty,actor);
            }
            return quality.find(connection,inspectionId).orElseThrow(()->missing("Quality inspection"));
        });
    }

    public QualityInspection get(Session session,long inspectionId) {
        id(inspectionId);return transactions.inTransaction(connection->{authorization.require(connection,session,Permission.READ_OPERATIONS);
            return quality.find(connection,inspectionId).orElseThrow(()->missing("Quality inspection"));});
    }

    public List<QualityInspection> list(Session session,long productionId) { return list(session,productionId,100,0); }
    public List<QualityInspection> list(Session session,long productionId,int limit,int offset) {
        id(productionId);page(limit,offset);
        return transactions.inTransaction(connection->{authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!quality.productionExists(connection,productionId))throw missing("Production order");
            return quality.list(connection,productionId,limit,offset);});
    }

    public List<QualityDecision> history(Session session,long inspectionId) {
        id(inspectionId);return transactions.inTransaction(connection->{authorization.require(connection,session,Permission.READ_OPERATIONS);
            quality.find(connection,inspectionId).orElseThrow(()->missing("Quality inspection"));return quality.history(connection,inspectionId);});
    }

    public QualitySummary summary(Session session,long productionId) {
        id(productionId);return transactions.inTransaction(connection->{authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!quality.productionExists(connection,productionId))throw missing("Production order");return quality.summary(connection,productionId);});
    }

    public List<FinishedStock> finishedStock(Session session,long productionId) {
        id(productionId);return transactions.inTransaction(connection->{authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!quality.productionExists(connection,productionId))throw missing("Production order");return quality.finishedStock(connection,productionId);});
    }

    private static void quantity(long value,boolean zeroAllowed) {
        if(value<(zeroAllowed?0:1) || value>1_000_000_000L)invalid("Quality quantity must be a supported whole-piece amount");
    }
    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
