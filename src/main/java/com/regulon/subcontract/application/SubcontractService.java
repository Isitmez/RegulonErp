package com.regulon.subcontract.application;

import com.regulon.common.domain.*;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.suppliers.persistence.SupplierRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.*;
import com.regulon.subcontract.domain.*;
import com.regulon.subcontract.persistence.SubcontractRepository;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Workshop receipts progress linked sewing atomically; quality approval remains an explicit separate step. */
public final class SubcontractService {
    private final TransactionManager transactions;private final Authorization authorization;
    private final SubcontractRepository jobs;private final ProductionRepository productions;private final SupplierRepository suppliers;
    public SubcontractService(TransactionManager transactions,Authorization authorization,SubcontractRepository jobs,ProductionRepository productions,SupplierRepository suppliers){
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);this.jobs=Objects.requireNonNull(jobs);
        this.productions=Objects.requireNonNull(productions);this.suppliers=Objects.requireNonNull(suppliers);
    }
    public SubcontractJob create(Session session,String jobNumber,long productionId,long supplierId,long quantity,LocalDate dueDate,long agreedCostMinor){
        String number=code(jobNumber);id(productionId);id(supplierId);
        if(quantity<=0||quantity>1000000000L||dueDate==null||agreedCostMinor<0||agreedCostMinor>1000000000000L)invalid("Invalid subcontract quantity, date or cost");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var production=productions.find(c,productionId).orElseThrow(()->missing("Production order"));
            if(production.status()==ProductionStatus.CANCELLED)throw rule("Cancelled production cannot be subcontracted");
            if(suppliers.find(c,supplierId).isEmpty())throw missing("Supplier");
            if(dueDate.isBefore(production.plannedStart()))invalid("Due date cannot precede planned production start");
            if(quantity>production.quantity()-jobs.assigned(c,productionId))throw rule("Subcontract assignments exceed production quantity");
            var created=job(c,jobs.insert(c,number,productionId,supplierId,quantity,dueDate,agreedCostMinor,actor));
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Subcontracting","CREATED",created.jobNumber(),"Production #"+productionId+"; supplier #"+supplierId+"; quantity: "+quantity);
            return created;
        });
    }
    public SubcontractJob attachSewing(Session session,long jobId,long sewingRecordId){
        id(jobId);id(sewingRecordId);return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);var job=job(c,jobId);
            if(job.status()==SubcontractStatus.RECEIVED)throw rule("Completed jobs cannot be linked");
            if(jobs.sewingLink(c,jobId).isPresent())throw duplicate();
            var record=sewing(c,sewingRecordId);activeProduction(c,job.productionOrderId());
            if(record.productionOrderId()!=job.productionOrderId()||record.status()!=com.regulon.sewing.domain.SewingStatus.IN_PROGRESS)throw rule("Choose an in-progress sewing record belonging to this production");
            if(job.remainingQuantity()>record.pendingQuantity()-jobs.reserved(c,sewingRecordId,jobId))throw rule("Workshop assignment exceeds unreserved sewing quantity");
            jobs.attach(c,job,sewingRecordId,actor);
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Subcontracting","SEWING_LINKED",job.jobNumber(),"Sewing #"+sewingRecordId+"; historical receipt quantities remain unchanged");
            return job;
        });
    }
    public java.util.OptionalLong linkedSewing(Session session,long jobId){id(jobId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);job(c,jobId);return jobs.sewingLink(c,jobId);});}
    public boolean costPosted(Session session,long jobId){id(jobId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);job(c,jobId);return jobs.costPosted(c,jobId);});}
    public com.regulon.costing.domain.OperationCost postCost(Session session,long jobId){
        id(jobId);return transactions.inTransaction(c->{long actor=authorization.require(c,session,Permission.MANAGE_COSTING);var job=job(c,jobId);
            if(job.status()!=SubcontractStatus.RECEIVED)throw rule("Receive the entire workshop job before posting agreed cost");
            if(jobs.costPosted(c,jobId))throw duplicate();
            var cost=new com.regulon.costing.application.OperationCostPosting(new com.regulon.costing.persistence.CostRepository()).record(c,actor,"subcontract-cost-"+jobId,job.productionOrderId(),"Workshop job "+job.jobNumber(),job.agreedCostMinor());
            jobs.linkCost(c,jobId,cost.id());
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Subcontracting","COST_POSTED",job.jobNumber(),"Agreed cost minor units: "+job.agreedCostMinor());
            return cost;
        });
    }
    public SubcontractJob send(Session session,long id){
        id(id);return transactions.inTransaction(c->{long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);var job=job(c,id);
            if(job.status()!=SubcontractStatus.DRAFT)throw duplicate();
            if(productions.find(c,job.productionOrderId()).orElseThrow(()->missing("Production order")).status()==ProductionStatus.CANCELLED)throw rule("Cancelled production cannot be subcontracted");
            linkedRecord(c,job);activeProduction(c,job.productionOrderId());
            jobs.send(c,id,actor);return job(c,id);});
    }
    public SubcontractJob receive(Session session,String operationKey,long id,long accepted,long rejected){
        id(id);String key=required(operationKey,"Receipt operation key",128);
        if(accepted<0||rejected<0||accepted>1000000000L||rejected>1000000000L||accepted+rejected==0)invalid("Receipt quantities must be nonnegative and total must be positive");
        return transactions.inTransaction(c->{long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);var job=job(c,id);
            if(jobs.receiptExists(c,key)||job.status()==SubcontractStatus.RECEIVED)throw duplicate();
            if(job.status()!=SubcontractStatus.SENT)throw rule("Subcontract job must be sent before receipt");
            if(accepted+rejected>job.remainingQuantity())throw rule("Receipt exceeds outstanding subcontract quantity");
            var sewing=linkedRecord(c,job);var production=activeProduction(c,job.productionOrderId());
            if(accepted+rejected>sewing.pendingQuantity()-jobs.reserved(c,sewing.id(),job.id()))throw rule("Workshop receipt exceeds reserved sewing quantity");
            var repository=new com.regulon.sewing.persistence.SewingRepository();
            long completed=sewing.completedQuantity()+accepted,failed=sewing.rejectedQuantity()+rejected;
            var status=completed+failed==sewing.receivedQuantity()?com.regulon.sewing.domain.SewingStatus.COMPLETED:com.regulon.sewing.domain.SewingStatus.IN_PROGRESS;
            repository.updateProgress(c,sewing.id(),completed,failed,status);
            repository.progress(c,"sc-"+UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)),sewing.id(),accepted,rejected,rejected>0?"Workshop rejection: "+job.jobNumber():null,actor);
            jobs.receipt(c,key,job,accepted,rejected,actor);
            long processed=repository.processedForProduction(c,production.id()),cut=repository.completedCuttingForProduction(c,production.id());
            if(processed>production.quantity()||cut>production.quantity())throw rule("Production quantities are inconsistent");
            if(processed==production.quantity()&&cut==production.quantity()){
                productions.status(c,production.id(),ProductionStatus.QUALITY_CONTROL);productions.history(c,production.id(),production.status(),ProductionStatus.QUALITY_CONTROL,actor);
            }
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Subcontracting","RECEIPT_POSTED",job.jobNumber(),"Accepted: "+accepted+"; rejected: "+rejected+"; sewing #"+sewing.id());
            return job(c,id);});
    }
    public SubcontractJob get(Session session,long id){id(id);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return job(c,id);});}
    public List<SubcontractJob> list(Session session,int limit,int offset){page(limit,offset);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return jobs.list(c,limit,offset);});}
    private com.regulon.sewing.domain.SewingRecord sewing(Connection c,long record)throws SQLException{return new com.regulon.sewing.persistence.SewingRepository().find(c,record).orElseThrow(()->missing("Sewing record"));}
    private com.regulon.production.domain.ProductionOrder activeProduction(Connection c,long id)throws SQLException{
        var p=productions.find(c,id).orElseThrow(()->missing("Production order"));
        if(p.status()!=ProductionStatus.CUTTING&&p.status()!=ProductionStatus.SEWING)throw rule("Workshop work requires an active cutting/sewing production stage");return p;
    }
    private com.regulon.sewing.domain.SewingRecord linkedRecord(Connection c,SubcontractJob job)throws SQLException{
        var link=jobs.sewingLink(c,job.id());if(link.isEmpty())throw rule("Link an existing sewing record before sending or receiving workshop work");
        var record=sewing(c,link.getAsLong());
        if(record.productionOrderId()!=job.productionOrderId()||record.status()!=com.regulon.sewing.domain.SewingStatus.IN_PROGRESS||job.remainingQuantity()>record.pendingQuantity()-jobs.reserved(c,record.id(),job.id()))throw rule("Linked sewing record no longer has enough reserved pending quantity");return record;
    }
    private SubcontractJob job(Connection c,long id)throws SQLException{return jobs.find(c,id).orElseThrow(()->missing("Subcontract job"));}
    private static RegulonException rule(String message){return new RegulonException(ErrorCode.BUSINESS_RULE,message);}
    private static RegulonException duplicate(){return new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Subcontract operation already posted");}
}
