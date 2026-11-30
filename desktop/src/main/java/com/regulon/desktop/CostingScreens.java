package com.regulon.desktop;

import com.regulon.costing.domain.CostOverview;
import com.regulon.costing.domain.CostRow;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Plan versus actual: every work order's plan, actual cost so far, variance for the work done, projection and margin. */
final class CostingScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(CostingScreens.class);
    private final RegulonDesktop app;
    CostingScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Costing", "Plan versus actual for every work order: variance for the work done, projection and margin.");
        var plan = button("Record planned costs", "secondary", () -> app.run(() -> app.backend().costing().recordPlannedCosts(app.session()),
                run -> report("Planned costs recorded for " + run.recorded() + " work order(s).", run))); plan.setId("cost-plan");
        var post = button("Post actual costs", "primary", () -> {
            if (confirm(app, "Post actual costs?", "Material cost is posted for work orders whose cutting is complete, sewing labour for those whose sewing is complete. Posted costs cannot be changed."))
                app.run(() -> app.backend().costing().postActualCosts(app.session()), run -> report(run.recorded() + " actual cost record(s) posted.", run));
        }); post.setId("cost-post");
        visible(app.can(Permission.MANAGE_COSTING), plan, post);
        app.headerActions(content, plan, post);
        app.run(() -> app.backend().costing().overview(app.session()), overview -> render(content, overview));
    }

    private void report(String text, CostOverview.Run run) {
        app.showNotice(run.skipped().isEmpty() ? text : text + " Skipped: " + String.join("; ", run.skipped().entrySet().stream().limit(4).map(e -> e.getKey() + " — " + e.getValue()).toList())
                + (run.skipped().size() > 4 ? " …" : ""));
        app.navigate("Costing");
    }

    private void render(VBox content, CostOverview overview) {
        long planned = overview.rows().stream().filter(r -> r.plannedMinor() != null).count();
        long variance = overview.actualMinor() - overview.plannedForProgressMinor();
        content.getChildren().add(kpis(kpi("Planned", Display.lira(overview.plannedMinor()), planned + " work order(s) with a plan"),
                kpi("Actual so far", Display.lira(overview.actualMinor()), "plan for this work: " + Display.lira(overview.plannedForProgressMinor())),
                kpi("Variance", signed(overview.varianceBp()), (variance > 0 ? "+" : "") + Display.lira(variance) + " against the plan"),
                kpi("Ready to post", Long.toString(overview.readyToPost()), "material or labour is final"),
                kpi("Without plan", Long.toString(overview.withoutPlan()), "a material has no cost")));
        content.getChildren().addAll(rowsPanel(overview.rows()), ordersPanel(overview.orders()));
    }

    private static String varianceStyle(Integer bp) { return bp == null ? "state-draft" : bp > 500 ? "badge-late" : bp > 0 ? "badge-soon" : "state-done"; }

    private static boolean live(CostRow r) { return r.actualMinor() > 0 && !(r.materialPosted() && (r.labourPosted() || r.actualLabourMinor() == 0)); }

    private Node rowsPanel(List<CostRow> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("Open", "All"));
        var table = new TableView<CostRow>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(col("Work order", CostRow::productionNumber));
        var style = col("Style · size · colour", (CostRow r) -> r.productCode() + " · " + r.size() + " · " + Display.title(r.colour())); style.setPrefWidth(200);
        table.getColumns().add(style);
        table.getColumns().add(col("Cut · sewn / qty", r -> Display.number(r.cut()) + " · " + Display.number(r.sewn()) + " / " + Display.number(r.quantity())));
        table.getColumns().add(col("Planned", r -> r.plannedMinor() == null ? "No plan" : Display.lira(r.plannedMinor())));
        table.getColumns().add(col("For work done", r -> Display.lira(r.plannedForProgressMinor())));
        table.getColumns().add(col("Actual", r -> Display.lira(r.actualMinor()) + (live(r) ? "  live" : "")));
        table.getColumns().add(chip("Variance", r -> r.varianceBp() == null ? "—" : signed(r.varianceBp()), r -> varianceStyle(r.varianceBp())));
        table.getColumns().add(col("Projected / pc", r -> Display.lira(r.projectedPerPieceMinor())));
        table.getColumns().add(col("Margin", r -> r.revenueMinor() == null ? "—" : Display.margin(r.projectedMarginBp())));
        table.setPlaceholder(label("No work orders in this view.", "form-hint"));
        var detail = new VBox(10);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            table.getItems().setAll(all.stream().filter(r -> view.equals("All") || !(r.materialPosted() && (r.labourPosted() || r.actualLabourMinor() == 0) && r.cut() == r.quantity() && r.sewn() == r.quantity())).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        var other = action("+ Other cost", (CostRow r) -> !r.status().equals("PLANNED"), this::otherCost, table);
        visible(app.can(Permission.MANAGE_COSTING), other);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, row) -> { detail.getChildren().clear(); if (row != null) detail.getChildren().add(breakdown(row)); });
        filter.run();
        var box = new VBox(14, heading("Work orders", holder), note("Variance compares actual cost with the plan for the work done so far: material for the pieces cut, labour for the pieces sewn. "
                + "'live' = valued at current costs until posted."), new FlowPane(8, 8, other), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    /** Material, labour and other costs of one work order, plan for the work done against actual. */
    private Node breakdown(CostRow r) {
        Long materialPlan = r.plannedMaterialMinor() == null || r.quantity() == 0 ? null : r.plannedMaterialMinor() * r.cut() / r.quantity();
        long labourPlan = r.quantity() == 0 ? 0 : r.plannedLabourMinor() * r.sewn() / r.quantity();
        var tiles = kpis(part("Material", materialPlan, r.actualMaterialMinor(), r.materialPosted() ? "posted" : r.materialComplete() ? "live · consumed fabric at current cost" : "live · a material has no cost",
                        Display.number(r.cut()) + " pcs cut"),
                part("Labour", labourPlan, r.actualLabourMinor(), r.labourPosted() ? "posted" : "live · standard minutes × pieces sewn", Display.number(r.sewn()) + " pcs sewn"),
                part("Other", 0L, r.otherMinor(), "operation and subcontract costs", "not planned"));
        var facts = new FlowPane(6, 6, label(r.orderNumber() + " · " + r.customer(), "spec-chip"), label(r.estimateRecorded() ? "Plan: recorded estimate" : "Plan: standard cost (not recorded)", "spec-chip"),
                label("Planned " + Display.lira(r.plannedMinor()), "spec-chip"), label("Projected " + Display.lira(r.projectedMinor()), "spec-chip"));
        if (r.revenueMinor() != null) facts.getChildren().add(label("Revenue " + Display.lira(r.revenueMinor()) + " · planned margin " + Display.margin(r.plannedMarginBp()), "spec-chip"));
        if (r.readyForMaterial()) facts.getChildren().add(label("material ready to post", "badge-soon"));
        if (r.readyForLabour()) facts.getChildren().add(label("labour ready to post", "badge-soon"));
        return new VBox(8, label(r.productionNumber() + " · " + r.productName(), "eyebrow"), facts, tiles);
    }

    private static VBox part(String title, Long plan, long actual, String how, String basis) {
        Integer bp = plan == null || plan == 0 ? null : (int) Math.round((actual - plan) * 10_000.0 / plan);
        var value = label(Display.lira(actual), "stat-value");
        var line = new HBox(8, label("plan " + Display.lira(plan), "muted"), label(bp == null ? "" : signed(bp), bp == null ? "muted" : bp > 0 ? "plan-late" : "plan-ok"));
        line.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(6, label(title + " · " + basis, "muted"), value, line, label(how, "form-hint"));
        box.getStyleClass().add("stat-tile"); box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    private void otherCost(CostRow row) {
        new EntryForm(app.window(), "Other cost - " + row.productionNumber()).note("For costs outside material and sewing labour, e.g. printing, washing or freight. Recorded costs cannot be changed.")
                .text("description", "Description", "").text("amount", "Amount (TRY)", "").show().ifPresent(v -> {
                    try {
                        String description = v.text("description"); long amount = v.money("amount");
                        app.run(() -> app.backend().costing().recordOperationCost(app.session(), UUID.randomUUID().toString(), row.productionId(), description, amount),
                                ignored -> { app.showNotice("Cost recorded on " + row.productionNumber() + "."); app.navigate("Costing"); });
                    } catch (RuntimeException invalid) { app.showNotice("Enter a description and an amount with up to two decimals."); }
                });
    }

    private Node ordersPanel(List<CostOverview.OrderCost> orders) {
        var table = table(orders, wide(col("Order", CostOverview.OrderCost::orderNumber), 150), wide(col("Customer", CostOverview.OrderCost::customer), 170),
                col("Work orders", o -> Integer.toString(o.productions())), col("Planned", o -> Display.lira(o.plannedMinor())),
                col("Actual so far", o -> Display.lira(o.actualMinor())), chip("Variance", o -> signed(o.varianceBp()), o -> varianceStyle(o.varianceBp())),
                col("Projected", o -> Display.lira(o.projectedMinor())), col("Revenue", o -> Display.lira(o.revenueMinor())),
                col("Projected margin", o -> Display.margin(o.projectedMarginBp())));
        table.setPlaceholder(label("No orders in production.", "form-hint"));
        return panel("Orders · " + orders.size(), table);
    }
}
