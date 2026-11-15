package com.regulon.desktop;
import com.regulon.activity.domain.ActivityEvent;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;
final class ActivityScreens {
 private final RegulonDesktop app;
 ActivityScreens(RegulonDesktop app){this.app=app;}
 void show(){
  var content=app.page("Activity History","Search recorded operations by module, record, action or user.");
  var search=new TextField();search.setPromptText("Search activity...");search.setId("activity-search");HBox.setHgrow(search,Priority.ALWAYS);
  var module=new ComboBox<String>();module.getItems().add("All modules");module.getSelectionModel().selectFirst();module.setPrefWidth(220);
  var list=RegulonDesktop.<ActivityEvent>table(List.of(),col("Time (UTC+3)",e->Display.time(e.time())),col("User",ActivityEvent::actorName),col("Module",ActivityEvent::module),col("Action",ActivityEvent::action),col("Record",ActivityEvent::record),col("Details",ActivityEvent::detail));list.setPrefHeight(470);
  var previous=new Button("Previous");var next=new Button("Next");var status=label("","muted");int[] offset={0};
  Runnable load=()->{String term=search.getText(),group="All modules".equals(module.getValue())?null:module.getValue();int pageOffset=offset[0];app.run(()->app.backend().history().list(app.session(),term,group,50,pageOffset),rows->{list.getItems().setAll(rows);previous.setDisable(offset[0]==0);next.setDisable(rows.size()<50);status.setText(rows.isEmpty()?"No matching activity":(offset[0]+1)+" - "+(offset[0]+rows.size()));});};
  var find=button("Search","primary",()->{offset[0]=0;load.run();});search.setOnAction(e->find.fire());module.setOnAction(e->{offset[0]=0;load.run();});previous.setOnAction(e->{offset[0]-=50;load.run();});next.setOnAction(e->{offset[0]+=50;load.run();});
  content.getChildren().addAll(new HBox(10,search,module,find),panel("Recorded operations",list),new HBox(10,previous,next,status),ExportActions.buttons(app,"Activity current page",()->{var data=new ArrayList<List<String>>();data.add(List.of("Time (UTC+3)","User","Module","Action","Record","Details"));for(var e:list.getItems())data.add(List.of(Display.time(e.time()),e.actorName(),e.module(),e.action(),e.record(),e.detail()));return data;}),note("Exports include the currently displayed page (up to 50 rows)."),note("Historical changes are shown only where an event was actually recorded. Older master-data edits without a ledger cannot be reconstructed. Security sign-in history remains in Administration."));
  app.run(()->app.backend().history().modules(app.session()),modules->{module.getItems().addAll(modules);load.run();});
 }
}
