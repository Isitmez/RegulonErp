package com.regulon.costing.application;
import com.regulon.common.domain.*;
import com.regulon.costing.domain.*;
import com.regulon.costing.persistence.CostRepository;
import java.sql.*;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;
/** Trusted coordinator. Caller authorizes and owns the transaction and connection. */
public final class OperationCostPosting {
 private final CostRepository costs;
 public OperationCostPosting(CostRepository costs){this.costs=Objects.requireNonNull(costs);}
 public OperationCost record(Connection c,long actor,String operationKey,long productionId,String description,long amountMinor)throws SQLException {
  id(actor);id(productionId);String key=required(operationKey,"Cost operation key",128),text=required(description,"Operation description",200);MinorMoney.amount(amountMinor);
  var production=costs.production(c,productionId).orElseThrow(()->missing("Production order"));
  if(production.status().equals("CANCELLED")||production.status().equals("PLANNED"))throw new RegulonException(ErrorCode.BUSINESS_RULE,"Actual operation costs require started, non-cancelled production");
  long actual=0;long order=costs.orderIdForProduction(c,productionId);
  for(long related:costs.productionsForOrder(c,order)) {
   actual=MinorMoney.add(actual,costs.materialPosting(c,related).map(MaterialCostPosting::totalMinor).orElse(0L));
   for(var entry:costs.operations(c,related))actual=MinorMoney.add(actual,entry.amountMinor());
  }
  MinorMoney.add(actual,amountMinor);
  return costs.insertOperation(c,key,productionId,text,amountMinor,actor);
 }
}