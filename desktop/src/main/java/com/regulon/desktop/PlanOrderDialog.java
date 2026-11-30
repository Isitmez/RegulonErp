package com.regulon.desktop;

import com.regulon.orders.domain.CustomerOrder;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.production.domain.PlannedProduction;
import com.regulon.production.domain.ProductionPlan;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.RegulonDesktop.*;

/** Plans every unplanned line of a confirmed order in one step, with a live preview of numbers and dates. */
final class PlanOrderDialog {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final RegulonDesktop app;
    PlanOrderDialog(RegulonDesktop app) { this.app = app; }

    private record Choice(CustomerOrder order, String customer, LocalDate due) {
        String title() { return order.orderNumber() + " · " + customer + (due == null ? "" : " · due " + DATE.format(due)); }
    }

    /** {@code orderId} preselects an order (null lets the user choose among open orders). */
    void open(Long orderId) {
        var b = app.backend(); var s = app.session();
        app.run(() -> {
            var choices = new ArrayList<Choice>(); var names = new HashMap<Long, String>();
            for (var order : all((l, o) -> b.orders().search(s, null, null, null, l, o))) {
                if (order.status() != OrderStatus.CONFIRMED && order.status() != OrderStatus.IN_PRODUCTION && order.status() != OrderStatus.PARTIALLY_FULFILLED) continue;
                var name = names.computeIfAbsent(order.customerId(), id -> b.customers().get(s, id).name());
                choices.add(new Choice(order, name, b.fulfillment().schedule(s, order.id()).map(x -> x.dueDate()).orElse(null)));
            }
            return choices;
        }, choices -> {
            if (choices.isEmpty()) { app.showNotice("No confirmed orders to plan. Confirm a customer order first."); return; }
            show(choices, orderId);
        });
    }

    private void show(List<Choice> choices, Long orderId) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Plan an order for production");
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var create = new ButtonType("Create production orders", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(create, ButtonType.CANCEL);
        var picker = new ComboBox<Choice>(); picker.getItems().setAll(choices); picker.setConverter(converter(Choice::title)); picker.setMaxWidth(Double.MAX_VALUE);
        picker.setPromptText("Choose a confirmed order…"); picker.setId("plan-order");
        var start = new DatePicker(LocalDate.now()); start.setEditable(false);
        var items = RegulonDesktop.<PlannedProduction>table(List.of(), col("Number", PlannedProduction::productionNumber), col("Variant", PlannedProduction::sku),
                col("Pieces", p -> Display.number(p.quantity())), col("Recipe", PlannedProduction::bomVersion),
                col("Sewing", p -> p.samMilli() == null ? "no operations" : Display.quantity(p.samMilli()) + " min/pc"),
                col("Days", p -> Integer.toString(p.workingDays())), col("Start", p -> DATE.format(p.start())), col("End", p -> DATE.format(p.end())));
        var finish = label("", "section-title"); var skipped = label("", "form-hint"); skipped.setWrapText(true);
        var error = label("", "error"); error.setWrapText(true);
        ProductionPlan[] current = {null};
        Runnable preview = () -> {
            var choice = picker.getValue(); var date = start.getValue();
            current[0] = null; items.getItems().clear(); finish.setText(""); skipped.setText(""); error.setText("");
            dialog.getDialogPane().lookupButton(create).setDisable(true);
            if (choice == null || date == null) return;
            app.run(() -> app.backend().production().previewPlan(app.session(), choice.order().id(), date), plan -> {
                if (picker.getValue() != choice || !Objects.equals(start.getValue(), date)) return;
                current[0] = plan; items.getItems().setAll(plan.items());
                items.setPrefHeight(52 + 47 * Math.max(2, Math.min(8, plan.items().size())));
                if (plan.items().isEmpty()) finish.setText("Nothing left to plan for this order.");
                else {
                    var end = plan.items().getLast().end();
                    finish.setText(plan.items().size() + " production order(s) · finishes " + DATE.format(end)
                            + (choice.due() == null ? "" : end.isAfter(choice.due()) ? "  ·  " + (end.toEpochDay() - choice.due().toEpochDay()) + " day(s) after the due date" : "  ·  on time for " + DATE.format(choice.due())));
                    finish.getStyleClass().removeAll("plan-late", "plan-ok");
                    if (choice.due() != null) finish.getStyleClass().add(end.isAfter(choice.due()) ? "plan-late" : "plan-ok");
                }
                if (!plan.skipped().isEmpty()) skipped.setText("Not planned: " + String.join("; ", plan.skipped().entrySet().stream().map(e -> e.getKey() + " (" + e.getValue() + ")").toList()));
                dialog.getDialogPane().lookupButton(create).setDisable(plan.items().isEmpty());
            });
        };
        picker.valueProperty().addListener((o, a, b) -> preview.run()); start.valueProperty().addListener((o, a, b) -> preview.run());
        var form = new GridPane(); form.setHgap(14); form.setVgap(10);
        form.add(label("Customer order", "field-label"), 0, 0); form.add(picker, 1, 0); GridPane.setHgrow(picker, Priority.ALWAYS);
        form.add(label("Start on", "field-label"), 0, 1); form.add(start, 1, 1);
        var content = new VBox(12, form, items, finish, skipped,
                hint("One production order per order line, with the latest recipe and the remaining quantity. Days come from the product's sewing minutes "
                        + "and the line capacity; the orders follow each other on the line and skip non-working days."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(900);
        dialog.getDialogPane().setContent(content); dialog.setResizable(true);
        dialog.getDialogPane().lookupButton(create).setDisable(true);
        if (orderId != null) choices.stream().filter(c -> c.order().id() == orderId).findFirst().ifPresent(picker::setValue);
        else if (choices.size() == 1) picker.setValue(choices.getFirst());
        if (dialog.showAndWait().orElse(null) != create || current[0] == null) return;
        long order = picker.getValue().order().id(); var date = start.getValue();
        app.run(() -> app.backend().production().planOrder(app.session(), order, date), plan -> {
            app.showNotice(plan.items().size() + " production order(s) created: " + plan.items().getFirst().productionNumber()
                    + (plan.items().size() > 1 ? " … " + plan.items().getLast().productionNumber() : "") + ".");
            app.navigate("Production Planning");
        });
    }

    private static Label hint(String text) { var hint = label(text, "form-hint"); hint.setWrapText(true); return hint; }
}
