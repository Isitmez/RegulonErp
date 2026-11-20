package com.regulon.desktop;
import com.regulon.collections.domain.*;
import com.regulon.returns.domain.*;
import com.regulon.products.domain.Product;
import com.regulon.security.domain.Permission;
import com.regulon.settings.domain.DocumentType;
import com.regulon.shipment.domain.ShipmentStatus;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.function.Consumer;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;
final class CollectionReturnScreens {
 private final RegulonDesktop app;
 CollectionReturnScreens(RegulonDesktop app){this.app=app;}
 private Button action(String title,Permission permission,Runnable work){var b=button(title,"primary",work);b.setVisible(app.can(permission));b.setManaged(b.isVisible());return b;}
 private void edit(EntryForm f,Consumer<EntryForm.Values> save){f.show().ifPresent(v->{try{save.accept(v);}catch(RuntimeException e){app.showNotice("Check required fields, selections and quantities.");}});}
 private record Catalog(List<ProductCollection> collections,List<GarmentModel> models,List<Product> products){}
 void collections(){
  var content=app.page("Models & Collections","Organize seasonal collections and model specifications linked to product cards.");var b=app.backend();var s=app.session();
  app.run(()->new Catalog(all((l,o)->b.collections().listCollections(s,l,o)),all((l,o)->b.collections().listModels(s,l,o)),all((l,o)->b.products().list(s,l,o))),data->{
   var collections=table(data.collections(),col("Code",ProductCollection::code),col("Collection",ProductCollection::name),col("Season",ProductCollection::season));
   var collectionNames=new HashMap<Long,String>();data.collections().forEach(c->collectionNames.put(c.id(),c.name()));
   var productNames=new HashMap<Long,String>();data.products().forEach(p->productNames.put(p.id(),p.name()));
   var models=table(data.models(),col("Code",GarmentModel::code),col("Model",GarmentModel::name),col("Collection",m->collectionNames.getOrDefault(m.collectionId(),"Unassigned")),col("Product",m->productNames.getOrDefault(m.productId(),"Unlinked")),col("Technical notes",GarmentModel::technicalNotes));
   var editCollection=action("Edit collection",Permission.MANAGE_PRODUCTS,()->collectionEditor(collections.getSelectionModel().getSelectedItem()));editCollection.disableProperty().bind(collections.getSelectionModel().selectedItemProperty().isNull());
   var editModel=action("Edit model",Permission.MANAGE_PRODUCTS,()->modelEditor(models.getSelectionModel().getSelectedItem(),data));editModel.disableProperty().bind(models.getSelectionModel().selectedItemProperty().isNull());
   content.getChildren().add(new TabPane(tab("Models",new VBox(14,new HBox(10,action("+ New model",Permission.MANAGE_PRODUCTS,()->modelEditor(null,data)),editModel),models)),tab("Collections",new VBox(14,new HBox(10,action("+ New collection",Permission.MANAGE_PRODUCTS,()->collectionEditor(null)),editCollection),collections))));
  });
 }
 private void collectionEditor(ProductCollection c){
  var f=new EntryForm(app.window(),c==null?"New collection":"Edit collection").text("code","Code",c==null?"":c.code()).text("name","Collection name",c==null?"":c.name()).text("season","Season",c==null?"":c.season());
  edit(f,v->{String code=v.text("code"),name=v.text("name"),season=v.text("season");app.run(()->c==null?app.backend().collections().createCollection(app.session(),code,name,season):app.backend().collections().updateCollection(app.session(),c.id(),code,name,season),r->collections());});
 }
 private record Link(Long id,String name){}
 private void modelEditor(GarmentModel m,Catalog data){
  var cs=new ArrayList<Link>();cs.add(new Link(null,"Unassigned"));data.collections().forEach(c->cs.add(new Link(c.id(),c.name())));
  var ps=new ArrayList<Link>();ps.add(new Link(null,"Unlinked"));data.products().forEach(p->ps.add(new Link(p.id(),p.name())));
  var f=new EntryForm(app.window(),m==null?"New model":"Edit model").text("code","Code",m==null?"":m.code()).text("name","Model name",m==null?"":m.name())
   .pick("collection","Collection",cs,Link::name).pick("product","Product card",ps,Link::name).text("notes","Technical notes",m==null?"":m.technicalNotes());
  if(m!=null)f.note("Select the collection and product links to retain or replace. Choose Unassigned / Unlinked to detach.");
  edit(f,v->{String code=v.text("code"),name=v.text("name"),notes=v.text("notes");Long collection=v.choice("collection",Link.class).id(),product=v.choice("product",Link.class).id();app.run(()->m==null?app.backend().collections().createModel(app.session(),code,name,collection,product,notes):app.backend().collections().updateModel(app.session(),m.id(),code,name,collection,product,notes),r->collections());});
 }
 private record ReturnsData(List<ReturnRecord> rows,List<ReturnRelease> releases,List<ReplacementDispatch> replacements,List<com.regulon.inventory.domain.Warehouse> warehouses,Map<Long,String> shipmentItems,Map<Long,String> variants) { }
 void returns(){
  var content=app.page("Returns & Rework","Receive returns, record corrective work, release inspected stock and dispatch replacements.");var b=app.backend();var s=app.session();
  app.run(()->{
   var rows=all((l,o)->b.returns().list(s,l,o));var releases=all((l,o)->b.returns().releases(s,l,o));var replacements=all((l,o)->b.returns().replacements(s,l,o));var warehouses=all((l,o)->b.warehouses().list(s,l,o));
   var shipmentItems=new HashMap<Long,String>();
   for(var sh:all((l,o)->b.shipments().list(s,null,l,o)))for(var item:sh.items())shipmentItems.put(item.id(),"#"+item.id()+" · "+sh.shipmentNumber());
   var variants=new HashMap<Long,String>();
   for(var rel:releases)if(!variants.containsKey(rel.variantId())){var v=b.products().getVariant(s,rel.variantId());variants.put(v.id(),"#"+v.id()+" · "+v.sku()+" ("+v.size()+"/"+v.color()+")");}
   return new ReturnsData(rows,releases,replacements,warehouses,shipmentItems,variants);
  },data->{
   var rows=data.rows();var releasedReturns=new HashSet<Long>();var releaseLabels=new HashMap<Long,String>();var names=new HashMap<Long,String>();rows.forEach(r->names.put(r.id(),"#"+r.id()+" · "+r.returnNumber()));
   data.releases().forEach(r->{releasedReturns.add(r.returnId());releaseLabels.put(r.id(),"#"+r.id()+" · "+names.getOrDefault(r.returnId(),"Return #"+r.returnId()));});
   var warehouses=new HashMap<Long,String>();data.warehouses().forEach(w->warehouses.put(w.id(),"#"+w.id()+" · "+w.name()));
   var list=table(rows,col("Return no.",r->"#"+r.id()+" · "+r.returnNumber()),col("Shipment item",r->data.shipmentItems().getOrDefault(r.shipmentItemId(),"#"+r.shipmentItemId())),col("Quantity",r->Display.number(r.quantity())),col("Reason",ReturnRecord::reason),col("Status",r->releasedReturns.contains(r.id())?"QUALITY DECIDED":r.status().name().replace('_',' ')),col("Resolution notes",ReturnRecord::resolutionNotes));
   var start=action("Start rework",Permission.MANAGE_QUALITY,()->returnDecision(list.getSelectionModel().getSelectedItem(),false,false));
   var resolve=action("Complete rework",Permission.MANAGE_QUALITY,()->returnDecision(list.getSelectionModel().getSelectedItem(),true,false));
   var scrap=action("Scrap return",Permission.MANAGE_QUALITY,()->returnDecision(list.getSelectionModel().getSelectedItem(),true,true));
   var release=action("Inspect completed rework",Permission.MANAGE_QUALITY,()->{var row=list.getSelectionModel().getSelectedItem();var f=new EntryForm(app.window(),"Returned goods quality decision").pick("warehouse","Returned goods warehouse",data.warehouses(),com.regulon.inventory.domain.Warehouse::name).text("accepted","Accepted units",Long.toString(row.quantity())).text("rejected","Rejected units","0").text("notes","Quality inspection notes","").note("Classify the full returned quantity. Only accepted units enter approved returned stock; original order totals are unchanged.");edit(f,v->{long warehouse=v.choice("warehouse",com.regulon.inventory.domain.Warehouse.class).id(),accepted=v.whole("accepted"),rejected=v.whole("rejected");String notes=v.text("notes");app.run(()->b.returns().release(s,row.id(),warehouse,accepted,rejected,notes),ignored->returns());});});
   for(var control:List.of(start,resolve,scrap,release))control.setDisable(true);
   list.getSelectionModel().selectedItemProperty().addListener((o,old,r)->{start.setDisable(r==null||r.status()!=ReturnStatus.RECEIVED);resolve.setDisable(r==null||r.status()!=ReturnStatus.REWORK);scrap.setDisable(r==null||(r.status()!=ReturnStatus.RECEIVED&&r.status()!=ReturnStatus.REWORK));release.setDisable(r==null||r.status()!=ReturnStatus.RESOLVED||releasedReturns.contains(r.id()));});
   var actions=new FlowPane(10,10,action("+ Receive return",Permission.MANAGE_SHIPMENTS,this::createReturn),start,resolve,scrap,release);
   var records=new VBox(14,actions,note("Rework completion alone does not release stock. A separate quality decision is required. Failed units remain rejected and cannot be dispatched."),panel("Return records",list));
   var stock=table(data.releases(),col("Return",r->names.getOrDefault(r.returnId(),"#"+r.returnId())),col("Warehouse",r->warehouses.getOrDefault(r.warehouseId(),"#"+r.warehouseId())),col("Variant",r->data.variants().getOrDefault(r.variantId(),"#"+r.variantId())),col("QC accepted",r->Display.number(r.acceptedQuantity())),col("QC rejected",r->Display.number(r.rejectedQuantity())),col("Dispatched",r->Display.number(r.dispatchedQuantity())),col("Available",r->Display.number(r.availableQuantity())),col("Quality notes",ReturnRelease::notes));
   var dispatch=action("Dispatch replacement",Permission.MANAGE_SHIPMENTS,()->{var row=stock.getSelectionModel().getSelectedItem();var f=new EntryForm(app.window(),"Replacement dispatch").text("number","Dispatch number","").text("quantity","Replacement units",Long.toString(row.availableQuantity())).text("receiver","Receiver","").text("address","Delivery address","").note("Replacement dispatch consumes approved returned stock only. It does not increase original order fulfillment.");edit(f,v->{String number=v.text("number"),receiver=v.text("receiver"),address=v.text("address");long quantity=v.whole("quantity");app.run(()->b.returns().dispatchReplacement(s,row.id(),number,quantity,receiver,address),ignored->returns());});});
   dispatch.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->stock.getSelectionModel().getSelectedItem()==null||stock.getSelectionModel().getSelectedItem().availableQuantity()==0,stock.getSelectionModel().selectedItemProperty()));
   var approved=new VBox(14,dispatch,panel("Approved returned stock",stock));
   var replacements=table(data.replacements(),col("Dispatch",r->"#"+r.id()+" · "+r.number()),col("Release",r->releaseLabels.getOrDefault(r.releaseId(),"#"+r.releaseId())),col("Quantity",r->Display.number(r.quantity())),col("Receiver",ReplacementDispatch::receiver),col("Address",ReplacementDispatch::address),col("Status",r->r.delivered()?"Delivered":"Dispatched"),col("Dispatched (UTC+3)",r->Display.time(r.dispatchedAt())),col("Delivered (UTC+3)",r->r.delivered()?Display.time(r.deliveredAt()):"Pending"));
   var delivered=action("Mark replacement delivered",Permission.MANAGE_SHIPMENTS,()->{long id=replacements.getSelectionModel().getSelectedItem().id();app.run(()->b.returns().markReplacementDelivered(s,id),ignored->returns());});
   delivered.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(()->replacements.getSelectionModel().getSelectedItem()==null||replacements.getSelectionModel().getSelectedItem().delivered(),replacements.getSelectionModel().selectedItemProperty()));
   content.getChildren().add(new TabPane(tab("Return records",records),tab("Approved returned stock",approved),tab("Replacement deliveries",new VBox(14,delivered,panel("Replacement dispatches",replacements)))));
  });
 }
 private record ShippedItem(long id,String title){}
 private record CreateReturnOptions(List<ShippedItem> items,String nextNumber){}
 private void createReturn(){var b=app.backend();var s=app.session();app.run(()->{var options=new ArrayList<ShippedItem>();for(var sh:all((l,o)->b.shipments().list(s,null,l,o)))if(sh.status()==ShipmentStatus.POSTED)for(var item:sh.items())options.add(new ShippedItem(item.id(),sh.shipmentNumber()+" / item "+item.id()+" / shipped "+item.quantity()));return new CreateReturnOptions(options,b.settings().suggestNextNumber(s,DocumentType.CUSTOMER_RETURN));},options->{
  var f=new EntryForm(app.window(),"Receive return").text("number","Return number",options.nextNumber()).pick("item","Posted shipment item",options.items(),ShippedItem::title).text("quantity","Returned quantity (units)","1").text("reason","Return reason","").note("The cumulative returned quantity cannot exceed the original shipped quantity.");
  edit(f,v->{String number=v.text("number"),reason=v.text("reason");long item=v.choice("item",ShippedItem.class).id(),quantity=v.whole("quantity");app.run(()->b.returns().create(s,number,item,quantity,reason),r->returns());});
 });}
 private void returnDecision(ReturnRecord r,boolean finish,boolean scrap){var f=new EntryForm(app.window(),scrap?"Scrap return":finish?"Complete rework":"Start rework").text("notes","Explanation","");edit(f,v->{String notes=v.text("notes");app.run(()->finish?app.backend().returns().resolve(app.session(),r.id(),scrap,notes):app.backend().returns().startRework(app.session(),r.id(),notes),updated->returns());});}
}
