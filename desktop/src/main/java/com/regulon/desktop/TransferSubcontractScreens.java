package com.regulon.desktop;

import com.regulon.inventory.domain.*;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.suppliers.domain.Supplier;
import com.regulon.sewing.domain.SewingRecord;
import com.regulon.security.domain.Permission;
import com.regulon.settings.domain.DocumentType;
import com.regulon.settings.domain.SystemSettings;
import com.regulon.transfers.domain.*;
import com.regulon.subcontract.domain.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

/** Desktop forms call public application services; no JDBC or transaction work belongs here. */
final class TransferSubcontractScreens {
    private final RegulonDesktop app;
    TransferSubcontractScreens(RegulonDesktop app) { this.app=app; }
    private Button action(String title, Permission permission, Runnable work) {
        var button=button(title,"primary",work);button.setVisible(app.can(permission));button.setManaged(button.isVisible());return button;
    }
    private record LotChoice(StockLot lot,String label,String shortLabel) { }
    private record TransferData(List<WarehouseTransfer> rows,List<Warehouse> warehouses,List<LotChoice> lots,String nextNumber) { }
    void transfers() {
        var content=app.page("Warehouse Transfers","Dispatch material from a source lot, then receive it into the destination warehouse.");
        var b=app.backend();var s=app.session();
        app.run(()->{
            var warehouses=all((l,o)->b.warehouses().list(s,l,o));var lots=new ArrayList<LotChoice>();
            for(var warehouse:warehouses)for(var lot:all((l,o)->b.inventory().lots(s,warehouse.id(),l,o))) {
                var material=b.materials().get(s,lot.materialId());
                String roll=lot.rollCode().isBlank()?"":" / "+lot.rollCode();
                String shortLabel="#"+lot.id()+" · "+warehouse.name()+" / "+material.code()+" / "+lot.lotCode()+roll;
                lots.add(new LotChoice(lot,shortLabel+" - available "+Display.quantity(lot.availableQuantity())+" "+Display.unit(material.unit()),shortLabel));
            }
            return new TransferData(all((l,o)->b.transfers().list(s,l,o)),warehouses,lots,b.settings().suggestNextNumber(s,DocumentType.WAREHOUSE_TRANSFER));
        },data->{
            var lotLabels=new HashMap<Long,String>();data.lots().forEach(l->lotLabels.put(l.lot().id(),l.shortLabel()));
            var warehouseLabels=new HashMap<Long,String>();data.warehouses().forEach(w->warehouseLabels.put(w.id(),"#"+w.id()+" · "+w.name()));
            var table=RegulonDesktop.<WarehouseTransfer>table(data.rows(),col("Transfer",r->"#"+r.id()+" · "+r.transferNumber()),col("Source lot",r->lotLabels.getOrDefault(r.sourceLotId(),"#"+r.sourceLotId())),col("Destination",r->warehouseLabels.getOrDefault(r.destinationWarehouseId(),"#"+r.destinationWarehouseId())),col("Quantity",r->Display.quantity(r.quantity())),col("Status",r->r.status().name().replace('_',' ')));
            var create=action("+ New transfer",Permission.MANAGE_INVENTORY,()->new EntryForm(app.window(),"New warehouse transfer")
                    .text("number","Transfer number",data.nextNumber()).pick("lot","Source lot",data.lots().stream().filter(l->l.lot().availableQuantity()>0).toList(),LotChoice::label)
                    .pick("destination","Destination warehouse",data.warehouses(),Warehouse::name).text("quantity","Quantity (material base unit)","").show().ifPresent(v->{
                        long lot=v.choice("lot",LotChoice.class).lot().id(),destination=v.choice("destination",Warehouse.class).id(),quantity=v.fixed("quantity");
                        app.run(()->b.transfers().create(s,v.text("number"),lot,destination,quantity),ignored->transfers());}));
            var dispatch=action("Dispatch transfer",Permission.MANAGE_INVENTORY,()->app.run(()->b.transfers().dispatch(s,table.getSelectionModel().getSelectedItem().id()),ignored->transfers()));
            var receive=action("Receive transfer",Permission.MANAGE_INVENTORY,()->app.run(()->b.transfers().receive(s,table.getSelectionModel().getSelectedItem().id()),ignored->transfers()));
            dispatch.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->table.getSelectionModel().getSelectedItem()==null||table.getSelectionModel().getSelectedItem().status()!=TransferStatus.DRAFT,table.getSelectionModel().selectedItemProperty()));
            receive.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->table.getSelectionModel().getSelectedItem()==null||table.getSelectionModel().getSelectedItem().status()!=TransferStatus.IN_TRANSIT,table.getSelectionModel().selectedItemProperty()));
            content.getChildren().addAll(new HBox(10,create,dispatch,receive),panel("Material transfers",table),note("Draft transfers do not reserve stock. Dispatch removes available source stock; receipt credits the destination. Each stage can only be posted once."));
        });
    }
    private record SubcontractData(List<SubcontractJob> rows,List<ProductionOrder> production,List<Supplier> suppliers,Map<Long,String> links,Set<Long> costs,String nextNumber,SystemSettings settings) { }
    void subcontract() {
        var content=app.page("Subcontracting","Track production handed to external workshops, due dates and receipt quantities.");var b=app.backend();var s=app.session();
        app.run(()->{
            var rows=all((l,o)->b.subcontract().list(s,l,o));var links=new HashMap<Long,String>();var costs=new HashSet<Long>();
            for(var row:rows){var linked=b.subcontract().linkedSewing(s,row.id());if(linked.isPresent()){long sewId=linked.getAsLong();String sewNo=b.sewing().get(s,sewId).sewingNumber();links.put(row.id(),"#"+sewId+" · "+sewNo);}if(b.subcontract().costPosted(s,row.id()))costs.add(row.id());}
            return new SubcontractData(rows,all((l,o)->b.production().list(s,l,o)),all((l,o)->b.suppliers().list(s,l,o)),links,costs,b.settings().suggestNextNumber(s,DocumentType.SUBCONTRACT_JOB),b.settings().get(s));
        },data->{
            var table=RegulonDesktop.<SubcontractJob>table(data.rows(),col("Job",r->"#"+r.id()+" · "+r.jobNumber()),col("Production",r->data.production().stream().filter(p->p.id()==r.productionOrderId()).map(p->"#"+p.id()+" · "+p.productionNumber()).findFirst().orElse("#"+r.productionOrderId())),col("Supplier",r->data.suppliers().stream().filter(p->p.id()==r.supplierId()).map(p->"#"+p.id()+" · "+p.name()).findFirst().orElse("#"+r.supplierId())),col("Due date",r->r.dueDate().toString()),col("Sent qty",r->Display.number(r.quantity())),col("Remaining",r->Display.number(r.remainingQuantity())),col("Agreed cost",r->Display.money(r.agreedCostMinor())),col("Sewing link",r->data.links().getOrDefault(r.id(),"Link required")),col("Cost posted",r->data.costs().contains(r.id())?"Yes":"No"),col("Status",r->r.status().name()));
            var create=action("+ New subcontract job",Permission.MANAGE_PRODUCTION,()->new EntryForm(app.window(),"Subcontract job")
                    .text("number","Job number",data.nextNumber()).pick("production","Production order",data.production(),ProductionOrder::productionNumber)
                    .pick("supplier","Workshop / supplier",data.suppliers(),Supplier::name).text("quantity","Quantity","").date("due","Due date",LocalDate.now().plusDays(data.settings().defaultProductionLeadDays())).text("cost","Agreed cost (TRY)","0").show().ifPresent(v->{
                        long production=v.choice("production",ProductionOrder.class).id(),supplier=v.choice("supplier",Supplier.class).id(),quantity=v.whole("quantity"),cost=v.money("cost");
                        app.run(()->b.subcontract().create(s,v.text("number"),production,supplier,quantity,v.date("due"),cost),ignored->subcontract());}));
            var link=action("Link sewing record",Permission.MANAGE_PRODUCTION,()->{var job=table.getSelectionModel().getSelectedItem();app.run(()->all((l,o)->b.sewing().list(s,job.productionOrderId(),l,o)),records->new EntryForm(app.window(),"Link workshop work")
                .pick("sewing","Existing sewing record",records.stream().filter(r->r.pendingQuantity()>0).toList(),r->r.sewingNumber()+" - pending "+Display.number(r.pendingQuantity()))
                .note("The remaining workshop quantity is reserved against this sewing record. Earlier historical receipts are not posted again.")
                .show().ifPresent(v->{long record=v.choice("sewing",SewingRecord.class).id();app.run(()->b.subcontract().attachSewing(s,job.id(),record),ignored->subcontract());}));});
            link.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->table.getSelectionModel().getSelectedItem()==null||table.getSelectionModel().getSelectedItem().status()==SubcontractStatus.RECEIVED||data.links().containsKey(table.getSelectionModel().getSelectedItem().id()),table.getSelectionModel().selectedItemProperty()));
            var postCost=action("Post agreed cost",Permission.MANAGE_COSTING,()->{var job=table.getSelectionModel().getSelectedItem();var confirm=new Alert(Alert.AlertType.CONFIRMATION,"Post "+Display.money(job.agreedCostMinor())+" to this production? Confirm that this workshop charge has not already been entered manually.",ButtonType.OK,ButtonType.CANCEL);confirm.initOwner(app.window());confirm.setHeaderText("Record workshop cost once");if(confirm.showAndWait().orElse(ButtonType.CANCEL)==ButtonType.OK)app.run(()->b.subcontract().postCost(s,job.id()),ignored->subcontract());});
            postCost.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->table.getSelectionModel().getSelectedItem()==null||table.getSelectionModel().getSelectedItem().status()!=SubcontractStatus.RECEIVED||data.costs().contains(table.getSelectionModel().getSelectedItem().id()),table.getSelectionModel().selectedItemProperty()));
            var send=action("Send to workshop",Permission.MANAGE_PRODUCTION,()->app.run(()->b.subcontract().send(s,table.getSelectionModel().getSelectedItem().id()),ignored->subcontract()));
            var receive=action("Record workshop receipt",Permission.MANAGE_PRODUCTION,()->{long id=table.getSelectionModel().getSelectedItem().id();new EntryForm(app.window(),"Workshop receipt").text("accepted","Accepted quantity","0").text("rejected","Rejected quantity","0").show().ifPresent(v->{long accepted=v.whole("accepted"),rejected=v.whole("rejected");app.run(()->b.subcontract().receive(s,UUID.randomUUID().toString(),id,accepted,rejected),ignored->subcontract());});});
            send.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->table.getSelectionModel().getSelectedItem()==null||table.getSelectionModel().getSelectedItem().status()!=SubcontractStatus.DRAFT||!data.links().containsKey(table.getSelectionModel().getSelectedItem().id()),table.getSelectionModel().selectedItemProperty()));
            receive.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->table.getSelectionModel().getSelectedItem()==null||table.getSelectionModel().getSelectedItem().status()!=SubcontractStatus.SENT||!data.links().containsKey(table.getSelectionModel().getSelectedItem().id()),table.getSelectionModel().selectedItemProperty()));
            content.getChildren().addAll(new FlowPane(10,10,create,link,send,receive,postCost),panel("Workshop jobs",table),note("Link workshop work to an existing pending sewing record before sending. New receipts update sewing; fully processed production advances to quality control. Quality approval remains mandatory before finished stock. Post the agreed cost explicitly after full receipt. Historical receipts before linking remain handover records."));
        });
    }
}