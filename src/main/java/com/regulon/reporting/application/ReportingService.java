package com.regulon.reporting.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.reporting.domain.*;
import com.regulon.reporting.persistence.ReportingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class ReportingService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ReportingRepository reports;
    public ReportingService(TransactionManager transactions,Authorization authorization,ReportingRepository reports) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.reports=Objects.requireNonNull(reports);
    }
    public List<OrderFulfillmentLine> orderFulfillment(Session session,long orderId){return orderFulfillment(session,orderId,100,0);}
    public List<OrderFulfillmentLine> orderFulfillment(Session session,long orderId,int limit,int offset) {
        id(orderId);page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!reports.orderExists(connection,orderId))throw missing("Order");
            return reports.orderFulfillment(connection,orderId,limit,offset);
        });
    }
    public ProductionOverview productionOverview(Session session,long productionId) {
        id(productionId);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            return reports.productionOverview(connection,productionId).orElseThrow(()->missing("Production order"));
        });
    }
    public List<InventoryBalance> inventoryBalances(Session session,long warehouseId){return inventoryBalances(session,warehouseId,100,0);}
    public List<InventoryBalance> inventoryBalances(Session session,long warehouseId,int limit,int offset) {
        id(warehouseId);page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!reports.warehouseExists(connection,warehouseId))throw missing("Warehouse");
            return reports.inventoryBalances(connection,warehouseId,limit,offset);
        });
    }
    public List<FabricTrace> fabricTrace(Session session,long productionId){return fabricTrace(session,productionId,100,0);}
    public List<FabricTrace> fabricTrace(Session session,long productionId,int limit,int offset) {
        id(productionId);page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!reports.productionExists(connection,productionId))throw missing("Production order");
            return reports.fabricTrace(connection,productionId,limit,offset);
        });
    }
    public List<SecurityAuditEvent> securityAudit(Session session,int limit,int offset) {
        page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.MANAGE_USERS);
            return reports.securityAudit(connection,limit,offset);
        });
    }
}
