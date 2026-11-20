package com.regulon.desktop;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

/** Read-only snapshots assembled through public application services. */
final class ReportCenter {
    private final RegulonDesktop app;
    ReportCenter(RegulonDesktop app){this.app=app;}
    private record Report(String title,List<List<String>> rows) { }
    void show(){
        var content=app.page("Reports","Review and export saved orders, inventory, production and costs. Amounts use TRY; dates use UTC+3.");
        content.getChildren().add(button("Fabric traceability","secondary",()->new ModuleScreens(app).show("Reports")));
        app.run(()->{
            var b=app.backend();var s=app.session();var reports=new ArrayList<Report>();
            var orders=all((l,o)->b.orders().search(s,null,null,null,l,o));
            var orderRows=new ArrayList<List<String>>();orderRows.add(List.of("Order","Customer","Status","Due date","Ordered units","Shipped units","Outstanding units"));
            var costRows=new ArrayList<List<String>>();costRows.add(List.of("Order","Net sales TRY","Grand total TRY","Estimated TRY","Recorded actual TRY","Actual profit TRY","Margin %","Production records","Material cost records","Operation entries"));
            for(var order:orders){
                long ordered=0,shipped=0,remaining=0;for(var line:all((l,o)->b.reports().orderFulfillment(s,order.id(),l,o))){ordered=Math.addExact(ordered,line.orderedQuantity());shipped=Math.addExact(shipped,line.shippedQuantity());remaining=Math.addExact(remaining,line.remainingQuantity());}
                orderRows.add(List.of(order.orderNumber(),b.customers().get(s,order.customerId()).name(),Display.status(order.status()),b.fulfillment().schedule(s,order.id()).map(d->d.dueDate().toString()).orElse("Not set"),Long.toString(ordered),Long.toString(shipped),Long.toString(remaining)));
                var cost=b.costing().orderSummary(s,order.id());
                var prof=b.accounting().orderProfitability(s,order.id());
                costRows.add(List.of(order.orderNumber(),money(prof.netSalesMinor()),money(prof.totalSalesMinor()),money(cost.estimatedTotalMinor()),money(cost.actualTotalMinor()),money(prof.actualProfitMinor()),Display.percentBp(prof.actualMarginBp()),Long.toString(cost.productionCount()),Long.toString(cost.materialCostedProductionCount()),Long.toString(cost.operationEntryCount())));
            }
            reports.add(new Report("Orders",orderRows));
            var stock=new ArrayList<List<String>>();stock.add(List.of("Warehouse","Material code","Material","Unit","On hand","Reserved","Available"));
            for(var warehouse:all((l,o)->b.warehouses().list(s,l,o)))for(var balance:all((l,o)->b.reports().inventoryBalances(s,warehouse.id(),l,o)))stock.add(List.of(warehouse.name(),balance.materialCode(),balance.materialName(),Display.unit(balance.unit()),Display.quantity(balance.physicalQuantity()),Display.quantity(balance.reservedQuantity()),Display.quantity(balance.availableQuantity())));
            reports.add(new Report("Inventory",stock));
            var production=new ArrayList<List<String>>();production.add(List.of("Production","Status","Planned start","Planned finish","Planned units","Cut units","Sewn units","Quality accepted","Quality rejected"));
            for(var p:all((l,o)->b.production().list(s,l,o))){var overview=b.reports().productionOverview(s,p.id());production.add(List.of(p.productionNumber(),Display.status(p.status()),p.plannedStart().toString(),p.plannedEnd().toString(),Long.toString(p.quantity()),Long.toString(overview.cutCompleted()),Long.toString(overview.sewingCompleted()),Long.toString(overview.qualityAccepted()),Long.toString(overview.qualityRejected())));}
            reports.add(new Report("Production",production));reports.add(new Report("Costs",costRows));return reports;
        },reports->{var tabs=new TabPane();for(var report:reports)tabs.getTabs().add(tab(report.title(),report(report)));content.getChildren().addAll(note("Reports are read-only snapshots. Recorded actual costs can be incomplete; compare coverage counts before treating them as a final cost. Material quantities use the displayed base unit."),tabs);});
    }
    private Node report(Report report){
        var headers=report.rows().getFirst();var table=new TableView<List<String>>();table.getItems().setAll(report.rows().subList(1,report.rows().size()));table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);table.setPrefHeight(390);table.setPlaceholder(label("No records to report.","muted"));
        for(int i=0;i<headers.size();i++){final int column=i;var c=new TableColumn<List<String>,String>(headers.get(i));c.setCellValueFactory(row->new javafx.beans.property.ReadOnlyStringWrapper(row.getValue().get(column)));c.setMinWidth(110);table.getColumns().add(c);}
        return new VBox(12,ExportActions.buttons(app,report.title(),()->report.rows()),table);
    }
    private static String money(long minor){return java.math.BigDecimal.valueOf(minor,2).toPlainString();}
}