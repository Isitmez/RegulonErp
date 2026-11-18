package com.regulon.desktop;
import com.regulon.fulfillment.domain.Fulfillment.*;
import com.regulon.security.domain.Permission;
import com.regulon.shipment.domain.Shipment;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

final class FulfillmentScreens {
 private final RegulonDesktop app;
 FulfillmentScreens(RegulonDesktop app){this.app=app;}
 Node order(long orderId){
  var box=new VBox(14); var due=label("Loading schedule...","muted"); var events=RegulonDesktop.<Event>table(List.of(),col("Time (UTC+3)",e->Display.time(e.occurredAt())),col("User",Event::actorDisplay),col("Source",Event::source),col("Event",Event::event),col("Details",Event::detail));
  var edit=button("Set due date","secondary",()->new EntryForm(app.window(),"Order due date").date("due","Due date",LocalDate.now()).show().ifPresent(v->app.run(()->app.backend().fulfillment().scheduleOrder(app.session(),orderId,v.date("due")),ignored->loadOrder(orderId,due,events))));
  edit.setVisible(app.can(Permission.MANAGE_ORDERS));edit.setManaged(edit.isVisible());box.getChildren().addAll(new HBox(12,due,edit),ExportActions.buttons(app,"Order timeline "+orderId,()->{var rows=new ArrayList<List<String>>();rows.add(List.of("Time UTC+3","User","Source","Event","Details"));for(var event:events.getItems())rows.add(List.of(Display.time(event.occurredAt()),event.actorDisplay(),event.source(),event.event(),event.detail()));return rows;}),panel("Order timeline",events));loadOrder(orderId,due,events);return box;
 }
 private void loadOrder(long id,Label due,TableView<Event> table){app.run(()->new OrderData(app.backend().fulfillment().schedule(app.session(),id),all((l,o)->app.backend().fulfillment().timeline(app.session(),id,l,o))),data->{due.setText(data.schedule().map(s->"Due date: "+s.dueDate()).orElse("Due date not set"));table.getItems().setAll(data.events());});}
 private record OrderData(Optional<Schedule> schedule,List<Event> events){}
 private record OverdueRow(Schedule schedule,String orderNumber){}
 Node dashboard(){var box=panel("Overdue orders",label("Loading...","muted"));app.run(()->{var rows=new ArrayList<OverdueRow>();for(var row:all((l,o)->app.backend().fulfillment().overdue(app.session(),LocalDate.now(),l,o)))rows.add(new OverdueRow(row,app.backend().orders().get(app.session(),row.orderId()).orderNumber()));return List.copyOf(rows);},rows->{box.getChildren().remove(1,box.getChildren().size());if(rows.isEmpty())box.getChildren().add(note("No overdue open orders."));else for(var row:rows){var open=button("#"+row.schedule().orderId()+" · "+row.orderNumber()+" - due "+row.schedule().dueDate(),"secondary",()->app.orderDetail(row.schedule().orderId()));box.getChildren().add(open);}});return box;}
 private record DeliveryRow(Shipment shipment,Optional<Delivery> delivery){}
 void showShipments(){
  var content=app.page("Delivery Tracking","Manage delivery instructions and confirm receipt after shipment posting.");
  app.run(()->{var rows=new ArrayList<DeliveryRow>();for(var shipment:all((l,o)->app.backend().shipments().list(app.session(),null,l,o)))rows.add(new DeliveryRow(shipment,app.backend().fulfillment().delivery(app.session(),shipment.id())));return List.copyOf(rows);},rows->{
   var table=RegulonDesktop.<DeliveryRow>table(rows,col("Shipment",r->r.shipment().shipmentNumber()),col("Status",r->r.delivery().filter(Delivery::delivered).isPresent()?"Delivered":Display.status(r.shipment().status())),col("Receiver",r->r.delivery().map(Delivery::receiver).orElse("Not set")),col("Planned dispatch",r->r.delivery().map(d->d.plannedDispatch().toString()).orElse("Not set")),col("Delivered (UTC+3)",r->r.delivery().map(Delivery::deliveredAt).map(Display::time).orElse("Not delivered")));
   var details=new VBox(8,note("Select a shipment to view its delivery instructions."));
   table.getSelectionModel().selectedItemProperty().addListener((o,a,r)->{details.getChildren().clear();if(r!=null){details.getChildren().add(label(r.shipment().shipmentNumber(),"section-title"));details.getChildren().add(note(r.delivery().map(d->d.receiver()+" - "+d.address()).orElse("Delivery instructions have not been entered.")));}});
   var edit=button("Edit delivery details","primary",()->{var r=table.getSelectionModel().getSelectedItem();var old=r.delivery();new EntryForm(app.window(),"Delivery details").text("receiver","Receiver",old.map(Delivery::receiver).orElse("")).text("address","Address",old.map(Delivery::address).orElse("")).date("dispatch","Planned dispatch",old.map(Delivery::plannedDispatch).orElse(LocalDate.now())).show().ifPresent(v->app.run(()->app.backend().fulfillment().configureDelivery(app.session(),r.shipment().id(),v.text("receiver"),v.text("address"),v.date("dispatch")),ignored->showShipments()));});
   var delivered=button("Mark delivered","secondary",()->{var r=table.getSelectionModel().getSelectedItem();app.run(()->app.backend().fulfillment().markDelivered(app.session(),r.shipment().id()),ignored->showShipments());});
   for(var button:List.of(edit,delivered)){button.setVisible(app.can(Permission.MANAGE_SHIPMENTS));button.setManaged(button.isVisible());button.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());}
   content.getChildren().addAll(new HBox(10,edit,delivered,button("Export PDF","secondary",()->export(rows,true)),button("Export Excel","secondary",()->export(rows,false))),table,panel("Delivery instructions",details));
   if(!rows.isEmpty())table.getSelectionModel().selectFirst();
  });
 }
 private void export(List<DeliveryRow> rows,boolean pdf){var picker=new FileChooser();picker.setTitle("Export delivery report");picker.setInitialFileName(pdf?"deliveries.pdf":"deliveries.xlsx");picker.getExtensionFilters().add(new FileChooser.ExtensionFilter(pdf?"PDF":"Excel",pdf?"*.pdf":"*.xlsx"));var file=picker.showSaveDialog(app.window());if(file==null)return;var data=new ArrayList<List<String>>();data.add(List.of("Shipment","Status","Receiver","Address","Planned dispatch","Delivered UTC"));for(var r:rows)data.add(List.of(r.shipment().shipmentNumber(),r.delivery().filter(Delivery::delivered).isPresent()?"Delivered":Display.status(r.shipment().status()),r.delivery().map(Delivery::receiver).orElse(""),r.delivery().map(Delivery::address).orElse(""),r.delivery().map(d->d.plannedDispatch().toString()).orElse(""),r.delivery().map(Delivery::deliveredAt).orElse("")));app.run(()->{if(pdf)ReportExport.pdf(file.toPath(),data);else ReportExport.xlsx(file.toPath(),data);return true;},ignored->app.showNotice("Delivery report exported."));}
}
