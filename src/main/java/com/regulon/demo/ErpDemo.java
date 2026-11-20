package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.common.infrastructure.database.DatabaseException;
import com.regulon.common.infrastructure.database.SqliteSnapshots;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.security.domain.Session;
import com.regulon.security.infrastructure.PasswordHasher;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Creates a persisted academic demonstration through public services, never by SQL fixtures. */
public final class ErpDemo {
    public static final String ADMIN_USERNAME = "demo-admin";

    private ErpDemo() { }

    /**
     * Requires a new database path and a caller-chosen administrator password.
     * The caller retains ownership of its password array and should clear it after this method.
     * A failed demonstration remains on disk for diagnosis; an existing database is never overwritten.
     */
    public static DemoResult run(DatabaseConfig config, char[] adminPassword) {
        Objects.requireNonNull(config,"Database configuration is required");
        PasswordHasher.validateNewPassword(adminPassword);
        char[] password=adminPassword.clone();
        Backend backend=null;
        Session admin=null;
        Throwable primaryFailure=null;
        try {
            createNewDatabaseFile(config);
            backend=Backend.initialize(config);
            backend.auth().bootstrapAdmin(ADMIN_USERNAME,password);
            admin=backend.auth().authenticate(ADMIN_USERNAME,password);
            return populate(backend,admin);
        } catch(RuntimeException | Error failure) {
            primaryFailure=failure;
            throw failure;
        } finally {
            Arrays.fill(password,'\0');
            if(backend!=null && admin!=null) {
                try {backend.auth().logout(admin);}
                catch(RuntimeException | Error logoutFailure) {
                    if(primaryFailure==null) throw logoutFailure;
                    primaryFailure.addSuppressed(logoutFailure);
                }
            }
        }
    }

    private static void createNewDatabaseFile(DatabaseConfig config) {
        if(Files.exists(config.file(),java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new RegulonException(ErrorCode.INVALID_INPUT,"Demo requires a database path that does not already exist");
        }
        SqliteSnapshots.requireNewDestination(config.file());
        try {
            Files.createDirectories(config.file().getParent());
            Files.createFile(config.file()); // Atomic refusal if another caller already owns the target.
            SqliteSnapshots.requireNoRecoveryFiles(config.file());
        } catch(FileAlreadyExistsException exists) {
            throw new RegulonException(ErrorCode.INVALID_INPUT,"Demo requires a database path that does not already exist");
        } catch(IOException failure) {
            throw new DatabaseException("Cannot create the new demonstration database",failure);
        }
    }

    private static DemoResult populate(Backend backend,Session admin) {
        var customer=backend.customers().create(admin,"DEMO-CUSTOMER","Demo Textile Customer",null,null);
        var supplier=backend.suppliers().create(admin,"DEMO-SUPPLIER","Demo Fabric Supplier",null,null);
        var product=backend.products().create(admin,"DEMO-TEE","Cotton T-shirt");
        var medium=backend.products().createVariant(admin,product.id(),"DEMO-TEE-M-BLUE","M","BLUE");
        var large=backend.products().createVariant(admin,product.id(),"DEMO-TEE-L-BLUE","L","BLUE");
        var fabric=backend.materials().create(admin,"DEMO-FABRIC","Cotton fabric",MaterialUnit.METER);
        var warehouse=backend.warehouses().create(admin,"DEMO-MAIN","Demo main warehouse");
        var order=backend.orders().create(admin,"DEMO-SO-500",customer.id());
        var mediumLine=backend.orders().addLine(admin,order.id(),medium.id(),300);
        var largeLine=backend.orders().addLine(admin,order.id(),large.id(),200);
        backend.orders().confirm(admin,order.id());
        var mediumBom=backend.boms().createVersion(admin,medium.id(),"V1",List.of(new BomComponentInput(fabric.id(),1_500)));
        var largeBom=backend.boms().createVersion(admin,large.id(),"V1",List.of(new BomComponentInput(fabric.id(),1_500)));
        var selection=Map.of(mediumLine.id(),mediumBom.id(),largeLine.id(),largeBom.id());
        var requirement=backend.requirements().calculate(admin,order.id(),selection,warehouse.id()).getFirst();

        var purchase=backend.requirements().createPurchaseOrder(admin,order.id(),selection,warehouse.id(),
                "DEMO-PO-FABRIC",supplier.id(),Map.of(fabric.id(),780_000L));
        var purchaseLine=purchase.lines().getFirst();
        backend.purchasing().placeOrder(admin,purchase.id());
        var firstReceipt=backend.purchasing().receive(admin,purchase.id(),"DEMO-RECEIPT-1",warehouse.id(),
                List.of(new ReceiptLineInput(purchaseLine.id(),"DEMO-DYE-LOT","ROLL-01",300_000)));
        var secondReceipt=backend.purchasing().receive(admin,purchase.id(),"DEMO-RECEIPT-2",warehouse.id(),
                List.of(new ReceiptLineInput(purchaseLine.id(),"DEMO-DYE-LOT","ROLL-02",480_000)));
        long firstLot=firstReceipt.lines().getFirst().lotId();
        long secondLot=secondReceipt.lines().getFirst().lotId();

        LocalDate start=LocalDate.now(ZoneOffset.UTC);
        var mediumProduction=backend.production().create(admin,"DEMO-PROD-M",mediumLine.id(),mediumBom.id(),300,start,start.plusDays(7));
        var largeProduction=backend.production().create(admin,"DEMO-PROD-L",largeLine.id(),largeBom.id(),200,start,start.plusDays(7));
        var rates=Map.of(fabric.id(),100L); // Minor TRY units per one meter; this is explicit demo input.
        backend.costing().estimate(admin,"DEMO-ESTIMATE-M",mediumProduction.id(),rates,1_000);
        backend.costing().estimate(admin,"DEMO-ESTIMATE-L",largeProduction.id(),rates,1_000);
        backend.production().start(admin,mediumProduction.id());
        backend.production().start(admin,largeProduction.id());

        var mediumCut=backend.cutting().create(admin,"DEMO-CUT-M",mediumProduction.id(),300);
        var mediumFirst=backend.cutting().allocate(admin,mediumCut.id(),firstLot,300_000);
        var mediumSecond=backend.cutting().allocate(admin,mediumCut.id(),secondLot,180_000);
        backend.cutting().complete(admin,"DEMO-CUT-POST-M",mediumCut.id(),300,
                List.of(new CuttingConsumptionInput(mediumFirst.id(),300_000,10_000),
                        new CuttingConsumptionInput(mediumSecond.id(),170_000,10_000)));
        var largeCut=backend.cutting().create(admin,"DEMO-CUT-L",largeProduction.id(),200);
        var largeAllocation=backend.cutting().allocate(admin,largeCut.id(),secondLot,310_000);
        backend.cutting().complete(admin,"DEMO-CUT-POST-L",largeCut.id(),200,
                List.of(new CuttingConsumptionInput(largeAllocation.id(),310_000,10_000)));

        var mediumSew=backend.sewing().receive(admin,"DEMO-SEW-M",mediumCut.id(),300);
        var largeSew=backend.sewing().receive(admin,"DEMO-SEW-L",largeCut.id(),200);
        backend.sewing().recordProgress(admin,"DEMO-SEW-POST-M",mediumSew.id(),300,0,null);
        backend.sewing().recordProgress(admin,"DEMO-SEW-POST-L",largeSew.id(),200,0,null);
        backend.costing().recordMaterialCosts(admin,"DEMO-MATERIAL-COST-M",mediumProduction.id(),rates);
        backend.costing().recordMaterialCosts(admin,"DEMO-MATERIAL-COST-L",largeProduction.id(),rates);
        backend.costing().recordOperationCost(admin,"DEMO-OPERATION-COST-M",mediumProduction.id(),"Cutting and sewing",1_200);
        backend.costing().recordOperationCost(admin,"DEMO-OPERATION-COST-L",largeProduction.id(),"Cutting and sewing",1_200);

        var mediumInspection=backend.quality().createInspection(admin,"DEMO-QC-M",mediumSew.id(),warehouse.id(),300);
        var largeInspection=backend.quality().createInspection(admin,"DEMO-QC-L",largeSew.id(),warehouse.id(),200);
        backend.quality().decide(admin,"DEMO-QC-DECISION-M",mediumInspection.id(),290,10,"Fabric defects");
        backend.quality().decide(admin,"DEMO-QC-DECISION-L",largeInspection.id(),190,10,"Fabric defects");
        var shipment=backend.shipments().create(admin,"DEMO-SHIP-480",order.id());
        for(var stock:backend.shipments().availableStock(admin,order.id())) {
            backend.shipments().addItem(admin,shipment.id(),stock.id(),stock.availableQuantity());
        }
        var posted=backend.shipments().post(admin,"DEMO-SHIP-POST",shipment.id());

        var mediumQuality=backend.quality().summary(admin,mediumProduction.id());
        var largeQuality=backend.quality().summary(admin,largeProduction.id());
        var balance=backend.inventory().balance(admin,fabric.id(),warehouse.id());
        var costs=backend.costing().orderSummary(admin,order.id());
        long shipped=posted.items().stream().mapToLong(item->item.quantity()).sum();
        long ordered=backend.orders().lines(admin,order.id()).stream().mapToLong(item->item.quantity()).sum();
        long waste=backend.cutting().get(admin,mediumCut.id()).consumptions().stream().mapToLong(item->item.wasteQty()).sum()
                +backend.cutting().get(admin,largeCut.id()).consumptions().stream().mapToLong(item->item.wasteQty()).sum();

        populateExtendedModules(backend,admin,customer.id(),product.id(),medium.id(),order.id(),mediumBom.id(),
                supplier.id(),warehouse.id(),posted,start);

        return new DemoResult(customer.id(),order.id(),fabric.id(),warehouse.id(),purchase.id(),purchaseLine.id(),
                List.of(firstReceipt.id(),secondReceipt.id()),List.of(firstLot,secondLot),
                List.of(mediumLine.id(),largeLine.id()),List.of(mediumBom.id(),largeBom.id()),
                List.of(mediumProduction.id(),largeProduction.id()),List.of(mediumCut.id(),largeCut.id()),
                List.of(mediumSew.id(),largeSew.id()),List.of(mediumInspection.id(),largeInspection.id()),posted.id(),
                requirement.requiredQty(),requirement.shortageQty(),
                mediumQuality.acceptedQuantity()+largeQuality.acceptedQuantity(),
                mediumQuality.rejectedQuantity()+largeQuality.rejectedQuantity(),shipped,ordered-shipped,
                balance.physicalQuantity(),balance.reservedQuantity(),waste,costs.estimatedTotalMinor(),costs.actualTotalMinor());
    }

    private static void populateExtendedModules(Backend backend,Session admin,long customerId,long productId,long mediumVariantId,
                                                long orderId,long bomVersionId,long supplierId,long mainWarehouseId,
                                                com.regulon.shipment.domain.Shipment postedShipment,LocalDate start) {
        var collection=backend.collections().createCollection(admin,"DEMO-SS26","Spring / Summer Essentials","SS26");
        backend.collections().createModel(admin,"DEMO-MDL-TEE","Crew-Neck Basic Tee Model",collection.id(),productId,
                "180 GSM combed cotton jersey, double-needle hem, ribbed collar.");

        backend.fulfillment().scheduleOrder(admin,orderId,start.minusDays(1));
        backend.fulfillment().configureDelivery(admin,postedShipment.id(),"Demo Retail Distribution Center",
                "Organize Sanayi Bolgesi 4. Cadde No: 12, Istanbul",start.plusDays(2));
        backend.fulfillment().markDelivered(admin,postedShipment.id());

        long firstShipmentItemId=postedShipment.items().getFirst().id();
        var returnRecord=backend.returns().create(admin,"DEMO-RET-01",firstShipmentItemId,10,"Minor stitching defect on collar");
        backend.returns().startRework(admin,returnRecord.id(),"Sent to rework station for collar re-stitching");
        backend.returns().resolve(admin,returnRecord.id(),false,"Collar re-stitching completed and pressed");
        var release=backend.returns().release(admin,returnRecord.id(),mainWarehouseId,8,2,"8 units passed final QC; 2 units rejected");
        var replacement=backend.returns().dispatchReplacement(admin,release.id(),"DEMO-REP-01",5,
                "Demo Retail Distribution Center","Organize Sanayi Bolgesi 4. Cadde No: 12, Istanbul");
        backend.returns().markReplacementDelivered(admin,replacement.id());

        var atelierWarehouse=backend.warehouses().create(admin,"DEMO-ATELIER","Demo secondary workshop warehouse");
        var labelMaterial=backend.materials().create(admin,"DEMO-LABEL","Woven care & size label",MaterialUnit.PIECE);
        var labelLot=backend.inventory().receipt(admin,"DEMO-LABEL-RECEIPT",labelMaterial.id(),mainWarehouseId,"LOT-LBL-01","BOX-01",500_000);
        var completedTransfer=backend.transfers().create(admin,"DEMO-TRF-01",labelLot.id(),atelierWarehouse.id(),200_000);
        backend.transfers().dispatch(admin,completedTransfer.id());
        backend.transfers().receive(admin,completedTransfer.id());
        var transitTransfer=backend.transfers().create(admin,"DEMO-TRF-02",labelLot.id(),atelierWarehouse.id(),100_000);
        backend.transfers().dispatch(admin,transitTransfer.id());

        var subOrder=backend.orders().create(admin,"DEMO-SO-SUB",customerId);
        var subOrderLine=backend.orders().addLine(admin,subOrder.id(),mediumVariantId,20);
        backend.orders().confirm(admin,subOrder.id());
        var subProduction=backend.production().create(admin,"DEMO-PROD-SUB",subOrderLine.id(),bomVersionId,20,start,start.plusDays(5));
        backend.production().start(admin,subProduction.id());
        var extraFabricLot=backend.inventory().receipt(admin,"DEMO-SUB-FABRIC-RECEIPT",
                backend.production().materials(admin,subProduction.id()).getFirst().materialId(),
                mainWarehouseId,"DEMO-DYE-LOT","ROLL-03",40_000);
        var subCut=backend.cutting().create(admin,"DEMO-CUT-SUB",subProduction.id(),20);
        var subAlloc=backend.cutting().allocate(admin,subCut.id(),extraFabricLot.id(),30_000);
        backend.cutting().complete(admin,"DEMO-CUT-POST-SUB",subCut.id(),20,
                List.of(new CuttingConsumptionInput(subAlloc.id(),30_000,0)));
        var subSew=backend.sewing().receive(admin,"DEMO-SEW-SUB",subCut.id(),20);
        var subJob=backend.subcontract().create(admin,"DEMO-SUB-01",subProduction.id(),supplierId,20,start.plusDays(4),25_000);
        backend.subcontract().attachSewing(admin,subJob.id(),subSew.id());
        backend.subcontract().send(admin,subJob.id());
        backend.subcontract().receive(admin,"DEMO-SUB-REC-01",subJob.id(),20,0);
        backend.subcontract().postCost(admin,subJob.id());

        for(var line:backend.orders().lines(admin,orderId)) {
            backend.accounting().setOrderLinePricing(admin,line.id(),450L,0,2_000);
        }
        var demoPurchase=backend.purchasing().list(admin,10,0).getFirst();
        for(var pLine:demoPurchase.lines()) {
            backend.accounting().setPurchaseLinePricing(admin,pLine.id(),100L,0,2_000);
        }
        backend.accounting().issueSalesInvoice(admin,"DEMO-INV-SALES-KEY","DEMO-INV-S-01",orderId,
                "500 Cotton T-shirts sales invoice");
        backend.accounting().issuePurchaseInvoice(admin,"DEMO-INV-PURCH-KEY","DEMO-INV-P-01",demoPurchase.id(),
                "780m Cotton fabric purchase invoice");
        backend.accounting().recordCustomerCollection(admin,"DEMO-COL-KEY-01",customerId,"DEMO-COL-01",150_000L,
                "Initial bank wire collection for DEMO-SO-500");
        backend.accounting().recordSupplierPayment(admin,"DEMO-PAY-KEY-01",supplierId,"DEMO-PAY-01",50_000L,
                "Partial fabric supplier payment for DEMO-PO-FABRIC");
        backend.scheduling().setSupplierCapacity(admin,supplierId,150L,1);
    }

    /** IDs and totals are read from the persisted workflow rather than assumed generated identities. */
    public record DemoResult(long customerId,long orderId,long materialId,long warehouseId,long purchaseOrderId,long purchaseLineId,
                             List<Long> receiptIds,List<Long> lotIds,List<Long> orderLineIds,List<Long> bomIds,
                             List<Long> productionIds,List<Long> cuttingIds,List<Long> sewingIds,List<Long> inspectionIds,
                             long shipmentId,long requiredMaterialQuantity,long initialShortageQuantity,
                             long acceptedQuantity,long rejectedQuantity,long shippedQuantity,long unfulfilledQuantity,
                             long physicalMaterialQuantity,long reservedMaterialQuantity,long wasteQuantity,
                             long estimatedTotalMinor,long actualTotalMinor) {
        public DemoResult {
            receiptIds=List.copyOf(receiptIds);lotIds=List.copyOf(lotIds);orderLineIds=List.copyOf(orderLineIds);bomIds=List.copyOf(bomIds);
            productionIds=List.copyOf(productionIds);cuttingIds=List.copyOf(cuttingIds);sewingIds=List.copyOf(sewingIds);inspectionIds=List.copyOf(inspectionIds);
        }
    }
}
