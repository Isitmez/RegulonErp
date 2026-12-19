package com.regulon;

/** Typed operations available to desktop sessions. */
public interface Workspace {
    com.regulon.maintenance.application.BackupServiceApi backups();
    com.regulon.collections.application.CollectionServiceApi collections();
    com.regulon.fulfillment.application.FulfillmentServiceApi fulfillment();
    com.regulon.transfers.application.TransferServiceApi transfers();
    com.regulon.returns.application.ReturnServiceApi returns();
    com.regulon.subcontract.application.SubcontractServiceApi subcontract();
    com.regulon.activity.application.ActivityServiceApi history();
    com.regulon.security.application.AuthServiceApi auth();
    com.regulon.customers.application.CustomerServiceApi customers();
    com.regulon.suppliers.application.SupplierServiceApi suppliers();
    com.regulon.products.application.ProductServiceApi products();
    com.regulon.inventory.application.MaterialServiceApi materials();
    com.regulon.inventory.application.WarehouseServiceApi warehouses();
    com.regulon.inventory.application.StockServiceApi inventory();
    com.regulon.inventory.application.StockControlServiceApi stockControl();
    com.regulon.orders.application.OrderServiceApi orders();
    com.regulon.materials.application.BomServiceApi boms();
    com.regulon.materials.application.MaterialRequirementsServiceApi requirements();
    com.regulon.purchasing.application.PurchaseServiceApi purchasing();
    com.regulon.production.application.ProductionServiceApi production();
    com.regulon.cutting.application.CuttingServiceApi cutting();
    com.regulon.cutting.application.CuttingLayServiceApi lays();
    com.regulon.sewing.application.SewingServiceApi sewing();
    com.regulon.sewing.application.AndonServiceApi andon();
    com.regulon.sewing.application.BundleServiceApi bundles();
    com.regulon.sewing.application.BalanceServiceApi balance();
    com.regulon.quality.application.QualityServiceApi quality();
    com.regulon.shipment.application.ShipmentServiceApi shipments();
    com.regulon.costing.application.CostingServiceApi costing();
    com.regulon.reporting.application.ReportingServiceApi reports();
    com.regulon.masterdata.application.ReferenceDataServiceApi referenceData();
    com.regulon.pricing.application.CurrencyServiceApi currencies();
    com.regulon.pricing.application.PricingServiceApi pricing();
    com.regulon.routing.application.RoutingServiceApi routing();
    com.regulon.numbering.NumberingApi numbering();
    com.regulon.accounting.application.AccountingServiceApi accounting();
}
