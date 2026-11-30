package com.regulon.desktop;

import com.regulon.quality.domain.*;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.RegulonDesktop.*;

/** Quality Control: open inspection work, KPIs, defect Pareto, categories, products and recent audits; defect catalogue. */
final class QualityScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(QualityScreens.class);
    private static final String[] SERIES = {"series-blue", "series-violet", "series-amber", "series-green", "series-slate"};
    private final RegulonDesktop app;
    QualityScreens(RegulonDesktop app) { this.app = app; }

    private record Data(QualityWork work, QualityStats stats) { }

    void show() {
        var content = app.page("Quality Control", "Inspect sewn pieces with AQL sampling and the defect catalogue, and follow defects over time.");
        var group = new ToggleGroup(); var views = new HBox(4); views.getStyleClass().add("view-switch");
        for (var option : List.of("This month", "30 days", "90 days")) { var t = new ToggleButton(option); t.setToggleGroup(group); t.setUserData(option); t.getStyleClass().add("view-toggle"); views.getChildren().add(t); }
        var catalogue = button("Defect catalogue", "secondary", () -> app.navigate("Master Data"));
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var body = new VBox(16);
        content.getChildren().addAll(new HBox(10, catalogue, space, views), body);
        String period = "30 days";
        try { period = PREFS.get("period", period); } catch (RuntimeException ignored) { /* optional preference */ }
        for (var toggle : group.getToggles()) if (toggle.getUserData().equals(period)) group.selectToggle(toggle);
        if (group.getSelectedToggle() == null) group.selectToggle(group.getToggles().get(1));
        Runnable load = () -> {
            var selected = (String) group.getSelectedToggle().getUserData();
            try { PREFS.put("period", selected); } catch (RuntimeException ignored) { /* optional preference */ }
            var today = LocalDate.now();
            var from = switch (selected) { case "This month" -> today.withDayOfMonth(1); case "90 days" -> today.minusDays(89); default -> today.minusDays(29); };
            app.run(() -> new Data(app.backend().quality().work(app.session()), app.backend().quality().stats(app.session(), from, today)), data -> render(body, data));
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) group.selectToggle(a); else load.run(); });
        load.run();
    }

    private void render(VBox body, Data data) {
        var stats = data.stats(); var work = data.work();
        Integer dhu = stats.inspectedPieces() == 0 ? null : (int) Math.round(stats.totalDefects() * 10_000.0 / stats.inspectedPieces());
        var kpis = new HBox(14, kpi("Inspected", Display.number(stats.inspectedPieces()) + " pcs", stats.inspections() + " inspection(s)"),
                kpi("First-pass yield", Display.margin(stats.firstPassYieldBp()), Display.number(stats.acceptedPieces()) + " accepted"),
                kpi("DHU", dhu == null ? "—" : Display.margin(dhu).replace("%", ""), "defects per 100 pieces"),
                kpi("Rejected", Display.number(stats.rejectedPieces()) + " pcs", Display.number(stats.totalDefects()) + " defects logged"),
                kpi("AQL audits", stats.auditsPassed() + " passed", stats.auditsFailed() + " failed"));
        kpis.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        body.getChildren().setAll(kpis, workPanel(work));
        var pareto = pareto(stats); HBox.setHgrow(pareto, Priority.ALWAYS);
        var categories = categories(stats); categories.setPrefWidth(380); categories.setMinWidth(340);
        body.getChildren().add(new HBox(16, pareto, categories));
        var products = table(stats.products(), col("Product", p -> p.code() + " · " + p.name()), col("Inspected", p -> Display.number(p.inspected())),
                col("Rejected", p -> Display.number(p.rejected())), col("Defects", p -> Display.number(p.defects())),
                col("DHU", p -> p.inspected() == 0 ? "—" : Display.margin((int) Math.round(p.defects() * 10_000.0 / p.inspected())).replace("%", "")));
        var recent = table(stats.recent(), col("Inspection", r -> r.inspection().inspectionNumber()), col("Product", r -> r.productCode() + " · " + r.sku()),
                col("Production", QualityStats.RecentInspection::productionNumber), col("Inspected", r -> Display.number(r.inspection().inspectedQuantity())),
                col("Accepted", r -> Display.number(r.inspection().acceptedQuantity())), col("Rejected", r -> Display.number(r.inspection().rejectedQuantity())),
                col("Defects", r -> Display.number(r.defects())), col("AQL", r -> r.audit() == null ? "—" : r.audit().verdict() + " · sample " + r.audit().sampleSize()));
        body.getChildren().addAll(panel("Defects per product", products, note("DHU (defects per hundred units) = defects ÷ inspected pieces × 100.")), panel("Recent inspections", recent));
    }

    private Node workPanel(QualityWork work) {
        var toInspect = table(work.toInspect(), col("Product", w -> w.productCode() + " · " + Display.title(w.colour()) + " / " + w.size()),
                col("Production", QualityWork.ToInspect::productionNumber), col("Sewing", QualityWork.ToInspect::sewingNumber), col("Pieces", w -> Display.number(w.pieces())));
        var open = table(work.open(), col("Inspection", o -> o.inspection().inspectionNumber()), col("Product", o -> o.productCode() + " · " + Display.title(o.colour()) + " / " + o.size()),
                col("Inspected", o -> Display.number(o.inspection().inspectedQuantity())), col("Waiting", o -> Display.number(o.inspection().pendingQuantity())));
        Runnable reload = () -> app.navigate("Quality Control");
        var inspect = button("Inspect selected  →", "primary", () -> new InspectionDialog(app).inspect(toInspect.getSelectionModel().getSelectedItem(), reload));
        inspect.disableProperty().bind(toInspect.getSelectionModel().selectedItemProperty().isNull()); inspect.setId("quality-inspect");
        var decide = button("Record decision  →", "primary", () -> new InspectionDialog(app).record(open.getSelectionModel().getSelectedItem(), reload));
        decide.disableProperty().bind(open.getSelectionModel().selectedItemProperty().isNull()); decide.setId("quality-decide");
        toInspect.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !inspect.isDisabled()) inspect.fire(); });
        open.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !decide.isDisabled()) decide.fire(); });
        for (var b : List.of(inspect, decide)) { b.setVisible(app.can(Permission.MANAGE_QUALITY)); b.setManaged(b.isVisible()); }
        if (!work.toInspect().isEmpty()) toInspect.getSelectionModel().selectFirst();
        if (!work.open().isEmpty()) open.getSelectionModel().selectFirst();
        var left = panel("Waiting for inspection · " + work.toInspect().size(), toInspect, inspect);
        var right = panel("Waiting for a decision · " + work.open().size(), open, decide);
        HBox.setHgrow(left, Priority.ALWAYS); HBox.setHgrow(right, Priority.ALWAYS); left.setMinWidth(0); right.setMinWidth(0);
        return new HBox(16, left, right);
    }

    /** Most frequent defects as bars with their running share of all defects. */
    private static VBox pareto(QualityStats stats) {
        var rows = new VBox(8);
        long total = stats.totalDefects(), running = 0;
        long top = stats.pareto().isEmpty() ? 0 : stats.pareto().getFirst().quantity();
        for (var count : stats.pareto().stream().limit(10).toList()) {
            running += count.quantity();
            var severity = label(Display.label(count.type().severity()), "sev-" + count.type().severity().name().toLowerCase(Locale.ROOT)); severity.setMinWidth(62); severity.setAlignment(Pos.CENTER);
            var name = label(count.type().name(), "muted"); name.setMinWidth(220); name.setMaxWidth(220);
            var bar = Charts.bar(top == 0 ? 0 : (double) count.quantity() / top, "meter-violet"); HBox.setHgrow(bar, Priority.ALWAYS);
            var value = label(Display.number(count.quantity()), "grid-total"); value.setMinWidth(40); value.setAlignment(Pos.CENTER_RIGHT);
            var share = label(Math.round(running * 100.0 / total) + "%", "form-hint"); share.setMinWidth(44); share.setAlignment(Pos.CENTER_RIGHT);
            var row = new HBox(10, severity, name, bar, value, share); row.setAlignment(Pos.CENTER_LEFT); rows.getChildren().add(row);
        }
        if (stats.pareto().isEmpty()) rows.getChildren().add(label("No defects logged in this period.", "form-hint"));
        var head = new VBox(3, label("Top defects", "section-title"), label("Pareto: count and running share of all " + Display.number(total) + " defects", "muted"));
        var box = new VBox(14, head, rows); box.getStyleClass().add("panel"); return box;
    }

    private static VBox categories(QualityStats stats) {
        var segments = new ArrayList<Charts.Segment>(); int i = 0;
        var sorted = stats.byCategory().entrySet().stream().sorted(Map.Entry.<DefectCategory, Long>comparingByValue().reversed()).toList();
        for (var entry : sorted) segments.add(new Charts.Segment(Display.label(entry.getKey()), entry.getValue(), SERIES[i++ % SERIES.length]));
        var box = new VBox(18, new VBox(3, label("By category", "section-title"), label("Where the defects come from", "muted")),
                segments.isEmpty() ? label("No defects logged in this period.", "form-hint") : Charts.donut(segments, Display.number(stats.totalDefects()), "defects", 150));
        box.getStyleClass().add("panel"); return box;
    }

    private static VBox kpi(String title, String value, String caption) {
        var box = new VBox(8, label(title, "muted"), label(value, "stat-value"), label(caption, "form-hint")); box.getStyleClass().add("stat-tile"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }

    // ------------------------------------------------------------------ master data: defect catalogue

    Node catalogueTab(Runnable refresh) {
        var box = new VBox(14, label("Loading defects...", "muted"));
        app.run(() -> app.backend().quality().catalogue(app.session(), true), defects -> {
            var table = table(defects, col("Code", DefectType::code), col("Defect", DefectType::name), col("Category", d -> Display.label(d.category())),
                    col("Severity", d -> Display.label(d.severity())), col("Status", d -> d.active() ? "In use" : "Inactive"));
            var create = button("+ Defect", "primary", () -> form(null, refresh));
            var edit = button("Edit defect", "secondary", () -> form(table.getSelectionModel().getSelectedItem(), refresh));
            edit.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            for (var b : List.of(create, edit)) { b.setVisible(app.can(Permission.MANAGE_QUALITY)); b.setManaged(b.isVisible()); }
            box.getChildren().setAll(new HBox(10, create, edit), table,
                    note("Critical defects are never accepted in an AQL audit; major and minor defects are judged against their own AQL. Inactive defects stay on past inspections."));
        });
        return box;
    }

    private void form(DefectType current, Runnable refresh) {
        var form = new EntryForm(app.window(), current == null ? "New defect" : "Defect - " + current.code());
        if (current == null) form.text("code", "Code", "");
        form.text("name", "Defect", current == null ? "" : current.name())
                .pick("category", "Category", List.of(DefectCategory.values()), Display::label)
                .pick("severity", "Severity", List.of(Severity.values()), Display::label);
        if (current != null) form.check("active", "In use", current.active());
        form.show().ifPresent(v -> {
            try {
                var category = v.choice("category", DefectCategory.class); var severity = v.choice("severity", Severity.class); String name = v.text("name");
                if (current == null) { String code = v.text("code"); app.run(() -> app.backend().quality().createDefect(app.session(), code, name, category, severity), ignored -> refresh.run()); }
                else { boolean active = v.checked("active"); app.run(() -> app.backend().quality().updateDefect(app.session(), current.id(), name, category, severity, active), ignored -> refresh.run()); }
            } catch (RuntimeException invalid) { app.showNotice("Fill in the name and choose a category and severity."); }
        });
    }
}
