package com.regulon.returns.application;
import com.regulon.returns.domain.*;
import com.regulon.returns.persistence.ReturnRepository;
import com.regulon.common.domain.*;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.*;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;
/** Rework completion keeps units quarantined until a separate immutable quality release. */
public final class ReturnService {
 private final TransactionManager tx;private final Authorization auth;private final ReturnRepository repository;
 public ReturnService(TransactionManager tx,Authorization auth,ReturnRepository repository){this.tx=Objects.requireNonNull(tx);this.auth=Objects.requireNonNull(auth);this.repository=Objects.requireNonNull(repository);}
 public ReturnRecord create(Session s,String number,long shipmentItemId,long quantity,String reason){
  String normalized=code(number),explanation=required(reason,"Reason",1000);id(shipmentItemId);quantity(quantity,false);
  return tx.inTransaction(c->{long actor=auth.require(c,s,Permission.MANAGE_SHIPMENTS);repository.validateAvailable(c,shipmentItemId,quantity);var result=repository.insert(c,normalized,shipmentItemId,quantity,explanation);event(c,result,"RETURN_RECEIVED","Quantity: "+quantity,actor);return result;});
 }
 public ReturnRecord get(Session s,long id){id(id);return tx.inTransaction(c->{auth.require(c,s,Permission.READ_OPERATIONS);return repository.find(c,id).orElseThrow(()->missing("Return"));});}
 public List<ReturnRecord> list(Session s,int limit,int offset){page(limit,offset);return tx.inTransaction(c->{auth.require(c,s,Permission.READ_OPERATIONS);return repository.list(c,limit,offset);});}
 public ReturnRecord startRework(Session s,long id,String notes){return transition(s,id,ReturnStatus.REWORK,notes);}
 public ReturnRecord resolve(Session s,long id,boolean scrapped,String notes){return transition(s,id,scrapped?ReturnStatus.SCRAPPED:ReturnStatus.RESOLVED,notes);}
 private ReturnRecord transition(Session s,long id,ReturnStatus next,String notes){id(id);String explanation=required(notes,"Resolution notes",2000);return tx.inTransaction(c->{
  long actor=auth.require(c,s,Permission.MANAGE_QUALITY);var row=repository.find(c,id).orElseThrow(()->missing("Return"));
  boolean allowed=next==ReturnStatus.REWORK&&row.status()==ReturnStatus.RECEIVED || next==ReturnStatus.RESOLVED&&row.status()==ReturnStatus.REWORK || next==ReturnStatus.SCRAPPED&&(row.status()==ReturnStatus.RECEIVED||row.status()==ReturnStatus.REWORK);
  if(!allowed)throw new RegulonException(ErrorCode.BUSINESS_RULE,"Invalid return transition");var updated=repository.transition(c,row,next,explanation);event(c,updated,"RETURN_"+next.name(),"Corrective action recorded",actor);return updated;
 });}
 public ReturnRelease release(Session s,long returnId,long warehouseId,long accepted,long rejected,String notes){
  id(returnId);id(warehouseId);quantity(accepted,true);quantity(rejected,true);String explanation=required(notes,"Quality notes",2000);
  return tx.inTransaction(c->{long actor=auth.require(c,s,Permission.MANAGE_QUALITY);var row=repository.find(c,returnId).orElseThrow(()->missing("Return"));
   if(repository.releaseForReturn(c,returnId).isPresent())throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Return already inspected");
   if(row.status()!=ReturnStatus.RESOLVED||accepted+rejected!=row.quantity())throw new RegulonException(ErrorCode.BUSINESS_RULE,"Classify the full completed rework quantity");
   if(!repository.warehouseExists(c,warehouseId))throw missing("Warehouse");
   var released=repository.release(c,returnId,warehouseId,accepted,rejected,explanation,actor);event(c,row,"RETURN_QC_RELEASED","Accepted: "+accepted+"; rejected: "+rejected,actor);return released;});
 }
 public List<ReturnRelease> releases(Session s,int limit,int offset){page(limit,offset);return tx.inTransaction(c->{auth.require(c,s,Permission.READ_OPERATIONS);return repository.releases(c,limit,offset);});}
 public ReplacementDispatch dispatchReplacement(Session s,long releaseId,String number,long quantity,String receiver,String address){
  id(releaseId);quantity(quantity,false);String n=code(number),r=required(receiver,"Receiver",200),a=required(address,"Address",1000);
  return tx.inTransaction(c->{long actor=auth.require(c,s,Permission.MANAGE_SHIPMENTS);var release=repository.releaseById(c,releaseId).orElseThrow(()->missing("Return release"));if(quantity>release.availableQuantity())throw new RegulonException(ErrorCode.BUSINESS_RULE,"Replacement exceeds approved returned stock");
   var result=repository.dispatch(c,n,releaseId,quantity,r,a,actor);var row=repository.find(c,release.returnId()).orElseThrow(()->missing("Return"));event(c,row,"REPLACEMENT_DISPATCHED","Dispatch: "+n+"; quantity: "+quantity,actor);return result;});
 }
 public ReplacementDispatch markReplacementDelivered(Session s,long dispatchId){id(dispatchId);return tx.inTransaction(c->{long actor=auth.require(c,s,Permission.MANAGE_SHIPMENTS);var dispatch=repository.replacement(c,dispatchId).orElseThrow(()->missing("Replacement dispatch"));if(dispatch.delivered())throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Replacement already delivered");var release=repository.releaseById(c,dispatch.releaseId()).orElseThrow(()->missing("Return release"));var result=repository.deliver(c,dispatchId,actor);var row=repository.find(c,release.returnId()).orElseThrow(()->missing("Return"));event(c,row,"REPLACEMENT_DELIVERED","Dispatch: "+dispatch.number(),actor);return result;});}
 public List<ReplacementDispatch> replacements(Session s,int limit,int offset){page(limit,offset);return tx.inTransaction(c->{auth.require(c,s,Permission.READ_OPERATIONS);return repository.replacements(c,limit,offset);});}
 private void event(java.sql.Connection c,ReturnRecord row,String action,String detail,long actor)throws java.sql.SQLException {
  repository.event(c,row.id(),action,detail,actor);
  com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Returns",action,row.returnNumber(),detail);
 }
 private static void quantity(long value,boolean zero){if(value<(zero?0:1)||value>1000000000L)invalid("Supported whole-piece quantity required");}
}
