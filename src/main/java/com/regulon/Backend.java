package com.regulon;

import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.MigrationRunner;
import com.regulon.common.infrastructure.database.SqliteConnectionFactory;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.AuthService;
import com.regulon.security.application.Authorization;
import com.regulon.security.infrastructure.PasswordHasher;
import com.regulon.security.persistence.SecurityRepository;
import com.regulon.customers.application.CustomerService;
import com.regulon.customers.persistence.CustomerRepository;
import com.regulon.suppliers.application.SupplierService;
import com.regulon.suppliers.persistence.SupplierRepository;
import com.regulon.products.application.ProductService;
import com.regulon.products.persistence.ProductRepository;
import com.regulon.products.persistence.ProductVariantRepository;
import com.regulon.inventory.application.MaterialService;
import com.regulon.inventory.application.WarehouseService;
import com.regulon.inventory.persistence.MaterialRepository;
import com.regulon.inventory.persistence.WarehouseRepository;
import java.time.Clock;
import com.regulon.inventory.application.StockService;
import com.regulon.inventory.application.StockPosting;
import com.regulon.inventory.persistence.StockRepository;
import com.regulon.orders.application.OrderService;
import com.regulon.orders.persistence.OrderRepository;
import com.regulon.materials.application.BomService;
import com.regulon.materials.application.MaterialRequirementsService;
import com.regulon.materials.persistence.BomRepository;
import com.regulon.materials.persistence.RequirementsRepository;
import com.regulon.purchasing.application.PurchaseService;
import com.regulon.purchasing.persistence.PurchaseRepository;
import com.regulon.production.application.ProductionService;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.cutting.application.CuttingService;
import com.regulon.cutting.persistence.CuttingRepository;
import com.regulon.sewing.application.SewingService;
import com.regulon.sewing.persistence.SewingRepository;
import com.regulon.quality.application.QualityService;
import com.regulon.quality.persistence.QualityRepository;
import com.regulon.shipment.application.ShipmentService;
import com.regulon.shipment.persistence.ShipmentRepository;
import com.regulon.costing.application.CostingService;
import com.regulon.costing.persistence.CostRepository;
import com.regulon.reporting.application.ReportingService;
import com.regulon.reporting.persistence.ReportingRepository;
import com.regulon.maintenance.application.BackupService;
import com.regulon.settings.application.SettingsService;
import com.regulon.settings.persistence.SettingsRepository;
import com.regulon.accounting.application.AccountingService;
import com.regulon.accounting.persistence.AccountingRepository;
import com.regulon.scheduling.application.SchedulingService;
import com.regulon.scheduling.persistence.SchedulingRepository;

/** Composition root shared by the demo and desktop. Owns no long-lived JDBC resources. */
public final class Backend {
    private final com.regulon.collections.application.CollectionService collections;
    private final com.regulon.fulfillment.application.FulfillmentService fulfillment;
    private final com.regulon.transfers.application.TransferService transfers;
    private final com.regulon.returns.application.ReturnService returns;
    private final com.regulon.subcontract.application.SubcontractService subcontract;
    private final com.regulon.activity.application.ActivityService history;
    private final TransactionManager transactions;
    private final AuthService auth;
    private final CustomerService customers;
    private final SupplierService suppliers;
    private final ProductService products;
    private final MaterialService materials;
    private final WarehouseService warehouses;
    private final StockService inventory;
    private final OrderService orders;
    private final BomService boms;
    private final MaterialRequirementsService requirements;
    private final PurchaseService purchasing;
    private final ProductionService production;
    private final CuttingService cutting;
    private final SewingService sewing;
    private final QualityService quality;
    private final ShipmentService shipments;
    private final CostingService costing;
    private final ReportingService reports;
    private final BackupService backups;
    private final SettingsService settings;
    private final AccountingService accounting;
    private final SchedulingService scheduling;

    private Backend(TransactionManager transactions,SqliteConnectionFactory connections) {
        this.transactions = transactions;
        var securityRepository = new SecurityRepository();
        var clock = Clock.systemUTC();
        var authorization = new Authorization(securityRepository, clock);
        history = new com.regulon.activity.application.ActivityService(transactions,authorization,new com.regulon.activity.persistence.ActivityRepository());
        subcontract = new com.regulon.subcontract.application.SubcontractService(transactions,authorization,new com.regulon.subcontract.persistence.SubcontractRepository(),new ProductionRepository(),new SupplierRepository());
        returns = new com.regulon.returns.application.ReturnService(transactions,authorization,new com.regulon.returns.persistence.ReturnRepository());
        transfers = new com.regulon.transfers.application.TransferService(transactions,authorization,new com.regulon.transfers.persistence.TransferRepository(),new StockRepository());
        fulfillment = new com.regulon.fulfillment.application.FulfillmentService(transactions,authorization,new com.regulon.fulfillment.persistence.FulfillmentRepository());
        collections = new com.regulon.collections.application.CollectionService(transactions,authorization,new com.regulon.collections.persistence.CollectionRepository());
        auth = new AuthService(transactions, securityRepository, new PasswordHasher(), authorization, clock);
        var customerRepository = new CustomerRepository();
        var variantRepository = new ProductVariantRepository();
        var materialRepository = new MaterialRepository();
        var warehouseRepository = new WarehouseRepository();
        customers = new CustomerService(transactions, authorization, customerRepository);
        suppliers = new SupplierService(transactions, authorization, new SupplierRepository());
        products = new ProductService(transactions, authorization, new ProductRepository(), variantRepository);
        materials = new MaterialService(transactions, authorization, materialRepository);
        warehouses = new WarehouseService(transactions, authorization, warehouseRepository);
        var stockRepository = new StockRepository();
        var stockPosting = new StockPosting(stockRepository);
        inventory = new StockService(transactions, authorization, stockPosting, stockRepository);
        var orderRepository = new OrderRepository();
        var bomRepository = new BomRepository();
        orders = new OrderService(transactions, authorization, orderRepository,
                customerRepository, variantRepository);
        boms = new BomService(transactions, authorization, bomRepository,
                variantRepository, materialRepository);
        var purchaseRepository = new PurchaseRepository();
        requirements = new MaterialRequirementsService(transactions, authorization,
                orderRepository, bomRepository, new RequirementsRepository(), warehouseRepository, purchaseRepository);
        purchasing = new PurchaseService(transactions, authorization, purchaseRepository, stockPosting);
        var productionRepository = new ProductionRepository();
        production = new ProductionService(transactions, authorization, productionRepository, orderRepository, bomRepository);
        cutting = new CuttingService(transactions, authorization, new CuttingRepository(),
                productionRepository, stockPosting, stockRepository);
        sewing = new SewingService(transactions, authorization, new SewingRepository(), productionRepository);
        quality = new QualityService(transactions, authorization, new QualityRepository());
        shipments = new ShipmentService(transactions, authorization, new ShipmentRepository(), orderRepository);
        costing = new CostingService(transactions, authorization, new CostRepository());
        reports = new ReportingService(transactions,authorization,new ReportingRepository());
        backups = new BackupService(transactions,authorization,connections,securityRepository,clock);
        settings = new SettingsService(transactions,authorization,new SettingsRepository());
        accounting = new AccountingService(transactions,authorization,new AccountingRepository(),costing);
        scheduling = new SchedulingService(transactions,authorization,new SchedulingRepository());
    }

    public static Backend initialize(DatabaseConfig config) {
        var connections = new SqliteConnectionFactory(config);
        var transactions = new TransactionManager(connections);
        MigrationRunner.standard(transactions).migrate();
        return new Backend(transactions,connections);
    }

    public TransactionManager transactions() {
        return transactions;
    }

    public com.regulon.collections.application.CollectionService collections() { return collections; }
    public com.regulon.fulfillment.application.FulfillmentService fulfillment() { return fulfillment; }
    public com.regulon.transfers.application.TransferService transfers() { return transfers; }
    public com.regulon.returns.application.ReturnService returns() { return returns; }
    public com.regulon.subcontract.application.SubcontractService subcontract() { return subcontract; }
    public com.regulon.activity.application.ActivityService history() { return history; }
    public AuthService auth() { return auth; }
    public CustomerService customers() { return customers; }
    public SupplierService suppliers() { return suppliers; }
    public ProductService products() { return products; }
    public MaterialService materials() { return materials; }
    public WarehouseService warehouses() { return warehouses; }
    public StockService inventory() { return inventory; }
    public OrderService orders() { return orders; }
    public BomService boms() { return boms; }
    public MaterialRequirementsService requirements() { return requirements; }
    public PurchaseService purchasing() { return purchasing; }
    public ProductionService production() { return production; }
    public CuttingService cutting() { return cutting; }
    public SewingService sewing() { return sewing; }
    public QualityService quality() { return quality; }
    public ShipmentService shipments() { return shipments; }
    public CostingService costing() { return costing; }
    public ReportingService reports() { return reports; }
    public BackupService backups() { return backups; }
    public SettingsService settings() { return settings; }
    public AccountingService accounting() { return accounting; }
    public SchedulingService scheduling() { return scheduling; }
}
