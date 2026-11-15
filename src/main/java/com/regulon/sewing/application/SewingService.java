package com.regulon.sewing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.*;
import com.regulon.sewing.persistence.SewingRepository;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class SewingService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SewingRepository sewing;
    private final ProductionRepository productions;

    public SewingService(TransactionManager transactions,Authorization authorization,SewingRepository sewing,ProductionRepository productions) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.sewing=Objects.requireNonNull(sewing);this.productions=Objects.requireNonNull(productions);
    }

    public SewingRecord receive(Session session,String sewingNumber,long cuttingRecordId,long receivedQty) {
        String number=code(sewingNumber);id(cuttingRecordId);quantity(receivedQty,false);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var cut=sewing.cutting(c,cuttingRecordId).orElseThrow(()->missing("Cutting record"));
            if(!cut.status().equals("COMPLETED"))rule("Only completed cutting quantities can transfer to sewing");
            var production=productions.find(c,cut.productionOrderId()).orElseThrow(()->missing("Production order"));
            active(production);
            long transferred=sewing.transferredFromCutting(c,cuttingRecordId);
            if(receivedQty>cut.completedQuantity()-transferred)rule("Sewing transfer exceeds untransferred cutting quantity");
            return sewing.insert(c,number,production.id(),cuttingRecordId,receivedQty,actor);
        });
    }

    public SewingRecord recordProgress(Session session,String operationKey,long recordId,long completedQty,long rejectedQty,String rejectionReason) {
        id(recordId);String key=required(operationKey,"Operation key",128);quantity(completedQty,true);quantity(rejectedQty,true);
        if(completedQty+rejectedQty==0)invalid("Sewing progress must process at least one piece");
        String reason=optional(rejectionReason,"Rejection reason",500);
        if(rejectedQty>0 && reason==null)invalid("A rejection reason is required");
        if(rejectedQty==0 && reason!=null)invalid("A rejection reason requires rejected pieces");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            if(sewing.operationExists(c,key))throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Sewing progress was already recorded");
            var record=sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));
            var production=productions.find(c,record.productionOrderId()).orElseThrow(()->missing("Production order"));
            active(production);
            long reserved=new com.regulon.subcontract.persistence.SubcontractRepository().reserved(c,recordId,0);
            if(record.status()!=SewingStatus.IN_PROGRESS || completedQty+rejectedQty>record.pendingQuantity()-reserved)rule("Sewing progress exceeds internally available quantity; workshop assignments are reserved");
            long completed=record.completedQuantity()+completedQty;
            long rejected=record.rejectedQuantity()+rejectedQty;
            var status=completed+rejected==record.receivedQuantity()?SewingStatus.COMPLETED:SewingStatus.IN_PROGRESS;
            sewing.updateProgress(c,recordId,completed,rejected,status);
            sewing.progress(c,key,recordId,completedQty,rejectedQty,reason,actor);
            long processed=sewing.processedForProduction(c,production.id());
            long cut=sewing.completedCuttingForProduction(c,production.id());
            if(processed>production.quantity() || cut>production.quantity())rule("Production stage quantities are inconsistent");
            if(processed==production.quantity() && cut==production.quantity()) {
                productions.status(c,production.id(),ProductionStatus.QUALITY_CONTROL);
                productions.history(c,production.id(),production.status(),ProductionStatus.QUALITY_CONTROL,actor);
            }
            return sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));
        });
    }

    public SewingRecord get(Session session,long recordId) {
        id(recordId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            return sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));});
    }

    public List<SewingRecord> list(Session session,long productionId) { return list(session,productionId,100,0); }
    public List<SewingRecord> list(Session session,long productionId,int limit,int offset) {
        id(productionId);page(limit,offset);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            productions.find(c,productionId).orElseThrow(()->missing("Production order"));return sewing.list(c,productionId,limit,offset);});
    }

    public List<SewingProgress> history(Session session,long recordId) {
        id(recordId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));return sewing.history(c,recordId);});
    }

    private static void quantity(long quantity,boolean zeroAllowed) {
        if(quantity<(zeroAllowed?0:1)||quantity>1_000_000_000L)invalid("Sewing quantity must be a supported whole-piece amount");
    }
    private static void active(ProductionOrder order) {
        if(order.status()!=ProductionStatus.CUTTING && order.status()!=ProductionStatus.SEWING)rule("Production is not in an active cutting/sewing stage");
    }
    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
