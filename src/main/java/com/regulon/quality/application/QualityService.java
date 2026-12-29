package com.regulon.quality.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.quality.domain.*;
import com.regulon.quality.persistence.QualityRepository;
import com.regulon.quality.persistence.DefectRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Quality decisions and approved finished stock always share the same transaction. */
public final class QualityService implements QualityServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final QualityRepository quality;
    private final DefectRepository defects;

    public QualityService(TransactionManager transactions,Authorization authorization,QualityRepository quality,DefectRepository defects) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.quality=Objects.requireNonNull(quality);this.defects=Objects.requireNonNull(defects);
    }

    // ------------------------------------------------------------------ defect catalogue

    public List<DefectType> catalogue(Session session,boolean includeInactive) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_MASTER_DATA);return defects.catalogue(c,includeInactive);});
    }

    public DefectType createDefect(Session session,String code,String name,DefectCategory category,Severity severity) {
        var draft=new DefectType(0,code,name,category,severity,true);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_QUALITY);
            var created=defects.insert(c,draft);
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Quality","DEFECT_CREATED",created.code(),created.severity().name());
            return created;
        });
    }

    /** Changes name, category, severity and active flag; the code stays fixed. */
    public DefectType updateDefect(Session session,long defectId,String name,DefectCategory category,Severity severity,boolean active) {
        id(defectId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_QUALITY);
            var current=defects.type(c,defectId).orElseThrow(()->missing("Defect type"));
            var updated=defects.update(c,new DefectType(defectId,current.code(),name,category,severity,active));
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Quality","DEFECT_UPDATED",updated.code(),updated.active()?"active":"inactive");
            return updated;
        });
    }

    // ------------------------------------------------------------------ inspections with defects and AQL

    /**
     * Records an inspection in one step: defects found (added to those already logged), an optional AQL audit whose
     * verdict is calculated from the defects of this call, and an optional decision. Rejected pieces need at least one
     * defect; their rejection reason is composed from the defects. With no decision ({@code accepted + rejected = 0})
     * the call only logs defects and the audit, e.g. while a failed lot is being sorted.
     */
    public InspectionOutcome recordInspection(Session session,String operationKey,long inspectionId,long acceptedQty,long rejectedQty,
                                              java.util.Map<Long,Long> found,AqlLevel majorAql,AqlLevel minorAql) {
        id(inspectionId);String key=required(operationKey,"Quality operation key",128);
        quantity(acceptedQty,true);quantity(rejectedQty,true);
        var counts=new java.util.LinkedHashMap<Long,Long>();
        if(found!=null) for(var entry:found.entrySet()) {
            if(entry.getKey()==null||entry.getValue()==null)invalid("Every defect needs a type and a count");
            id(entry.getKey());
            if(entry.getValue()<0||entry.getValue()>1_000_000_000L)invalid("Defect counts must be whole numbers");
            if(entry.getValue()>0)counts.put(entry.getKey(),entry.getValue());
        }
        if((majorAql==null)!=(minorAql==null))invalid("Choose both the major and the minor AQL, or neither");
        boolean audit=majorAql!=null, decision=acceptedQty+rejectedQty>0;
        if(!decision&&!audit&&counts.isEmpty())invalid("Record defects, an AQL audit or a decision");
        if(rejectedQty>0&&counts.isEmpty())invalid("Record at least one defect for the rejected pieces");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_QUALITY);
            var inspection=quality.find(c,inspectionId).orElseThrow(()->missing("Quality inspection"));
            long critical=0,major=0,minor=0;
            var names=new java.util.ArrayList<String>();
            for(var entry:counts.entrySet()) {
                var type=defects.type(c,entry.getKey()).orElseThrow(()->missing("Defect type"));
                if(!type.active())rule("Defect "+type.code()+" is no longer in use");
                switch(type.severity()){case CRITICAL->critical+=entry.getValue();case MAJOR->major+=entry.getValue();case MINOR->minor+=entry.getValue();}
                names.add(type.name()+" ×"+entry.getValue());
            }
            defects.addDefects(c,inspectionId,counts);
            if(audit) {
                var plan=Aql.audit(inspection.inspectedQuantity(),majorAql,minorAql);
                defects.saveAudit(c,inspectionId,plan.sampleSize(),majorAql,minorAql,critical,major,minor,plan.verdict(critical,major,minor),actor);
            }
            if(decision) {
                String reason=null;
                if(rejectedQty>0){reason=String.join(", ",names);if(reason.length()>500)reason=reason.substring(0,497)+"...";}
                decideIn(c,actor,key,inspectionId,acceptedQty,rejectedQty,reason);
            }
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Quality","INSPECTION_RECORDED",inspection.inspectionNumber(),
                    counts.size()+" defect type(s)"+(audit?"; AQL audit":"")+(decision?"; decision "+acceptedQty+"/"+rejectedQty:""));
            return new InspectionOutcome(quality.find(c,inspectionId).orElseThrow(),defects.audit(c,inspectionId).orElse(null),defects.defects(c,inspectionId));
        });
    }

    public InspectionOutcome outcome(Session session,long inspectionId) {
        id(inspectionId);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            var inspection=quality.find(c,inspectionId).orElseThrow(()->missing("Quality inspection"));
            return new InspectionOutcome(inspection,defects.audit(c,inspectionId).orElse(null),defects.defects(c,inspectionId));});
    }

    /** Sewn pieces waiting for an inspection and inspections waiting for a decision. */
    public QualityWork work(Session session) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return new QualityWork(defects.toInspect(c),defects.openInspections(c));});
    }

    /** Quality figures for inspections created between {@code from} and {@code to}. */
    public QualityStats stats(Session session,java.time.LocalDate from,java.time.LocalDate to) {
        if(from==null||to==null||to.isBefore(from))invalid("Choose a valid period");
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            long[] totals=defects.totals(c,from,to); long[] verdicts=defects.auditVerdicts(c,from,to);
            var pareto=defects.pareto(c,from,to);
            long decided=totals[2]+totals[3];
            Integer yield=decided==0?null:(int)Math.round(totals[2]*10_000.0/decided);
            return new QualityStats(from,to,(int)totals[0],totals[1],totals[2],totals[3],yield,(int)verdicts[0],(int)verdicts[1],pareto,
                    defects.byCategory(pareto),defects.products(c,from,to),defects.recent(c,from,to,20));
        });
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
            decideIn(connection,actor,key,inspectionId,acceptedQty,rejectedQty,reason);
            return quality.find(connection,inspectionId).orElseThrow(()->missing("Quality inspection"));
        });
    }

    private void decideIn(java.sql.Connection connection,long actor,String key,long inspectionId,long acceptedQty,long rejectedQty,String reason) throws java.sql.SQLException {
        {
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
        }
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
