package com.regulon.reporting.application;

import com.regulon.reporting.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface ReportingServiceApi {
    com.regulon.reporting.domain.OperationsReport operationsReport(Session session,java.time.LocalDate from,java.time.LocalDate to);
    com.regulon.reporting.domain.InventoryReport inventoryReport(Session session,java.time.LocalDate from,java.time.LocalDate to,int slowDays);
    List<com.regulon.reporting.domain.LotUsage> lotUsage(Session session,String search);
    List<OrderFulfillmentLine> orderFulfillment(Session session,long orderId);
    List<OrderFulfillmentLine> orderFulfillment(Session session,long orderId,int limit,int offset);
    ProductionOverview productionOverview(Session session,long productionId);
    List<InventoryBalance> inventoryBalances(Session session,long warehouseId);
    List<InventoryBalance> inventoryBalances(Session session,long warehouseId,int limit,int offset);
    List<FabricTrace> fabricTrace(Session session,long productionId);
    List<FabricTrace> fabricTrace(Session session,long productionId,int limit,int offset);
    List<SecurityAuditEvent> securityAudit(Session session,int limit,int offset);
}
