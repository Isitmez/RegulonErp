package com.regulon.desktop;
import com.regulon.fulfillment.domain.Fulfillment.*;
import com.regulon.security.domain.Permission;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

final class FulfillmentScreens {
 private final RegulonDesktop app;
 FulfillmentScreens(RegulonDesktop app){this.app=app;}
 Node order(long orderId){
  var box=new VBox(14); var due=label("Loading schedule...","muted"); var events=RegulonDesktop.<Event>table(List.of(),col("Time (UTC+3)",e->Display.time(e.occurredAt())),col("User ID",e->Long.toString(e.actorId())),col("Source",Event::source),col("Event",Event::event),col("Details",Event::detail));
  var edit=button("Set due date","secondary",()->new EntryForm(app.window(),"Order due date").date("due","Due date",LocalDate.now()).show().ifPresent(v->app.run(()->app.backend().fulfillment().scheduleOrder(app.session(),orderId,v.date("due")),ignored->loadOrder(orderId,due,events))));
  edit.setVisible(app.can(Permission.MANAGE_ORDERS));edit.setManaged(edit.isVisible());box.getChildren().addAll(new HBox(12,due,edit),ExportActions.buttons(app,"Order timeline "+orderId,()->{var rows=new ArrayList<List<String>>();rows.add(List.of("Time UTC+3","User ID","Source","Event","Details"));for(var event:events.getItems())rows.add(List.of(Display.time(event.occurredAt()),Long.toString(event.actorId()),event.source(),event.event(),event.detail()));return rows;}),panel("Order timeline",events));loadOrder(orderId,due,events);return box;
 }
 private void loadOrder(long id,Label due,TableView<Event> table){app.run(()->new OrderData(app.backend().fulfillment().schedule(app.session(),id),all((l,o)->app.backend().fulfillment().timeline(app.session(),id,l,o))),data->{due.setText(data.schedule().map(s->"Due date: "+s.dueDate()).orElse("Due date not set"));table.getItems().setAll(data.events());});}
 private record OrderData(Optional<Schedule> schedule,List<Event> events){}
 Node dashboard(){var box=panel("Overdue orders",label("Loading...","muted"));app.run(()->all((l,o)->app.backend().fulfillment().overdue(app.session(),LocalDate.now(),l,o)),rows->{box.getChildren().remove(1,box.getChildren().size());if(rows.isEmpty())box.getChildren().add(note("No overdue open orders."));else for(var row:rows){var open=button("Order #"+row.orderId()+" - due "+row.dueDate(),"secondary",()->app.orderDetail(row.orderId()));box.getChildren().add(open);}});return box;}
}
