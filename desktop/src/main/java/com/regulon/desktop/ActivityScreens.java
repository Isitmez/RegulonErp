package com.regulon.desktop;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.activity.domain.ActivitySummary;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Activity history: who did what and when across every module. A period with KPIs, activity per day, module and user
 * rankings, filters (text, module, user) and a day-grouped timeline that loads more on demand and exports to PDF / Excel.
 */
final class ActivityScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(ActivityScreens.class);
    private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final int PAGE = 50;
    private final RegulonDesktop app;
    private final List<ActivityEvent> shown = new ArrayList<>();
    private ToggleGroup period;
    private final TextField search = new TextField();
    private final ComboBox<String> module = new ComboBox<>(), user = new ComboBox<>();
    private final VBox summary = new VBox(16), feed = new VBox(0);
    private final Label count = label("", "section-title");
    private final Button more = button("Load more", "secondary", () -> loadFeed(false));
    private int version;

    ActivityScreens(RegulonDesktop app) { this.app = app; }

    private enum Period {
        TODAY("Today", 0), WEEK("7 days", 6), MONTH("30 days", 29), ALL("All time", -1);
        final String title; final int back;
        Period(String title, int back) { this.title = title; this.back = back; }
        /** Events are stored with UTC time, so periods are UTC days. */
        LocalDate from() { return back < 0 ? null : LocalDate.now(ZoneOffset.UTC).minusDays(back); }
        static Period of(String title) { for (var p : values()) if (p.title.equals(title)) return p; return WEEK; }
    }

    void show() {
        var content = app.page("Activity History", "Who did what and when across every module; filter, follow the timeline and export.");
        var holder = new HBox(4); holder.setMinWidth(Region.USE_PREF_SIZE); holder.setMaxHeight(Region.USE_PREF_SIZE);
        period = views(holder, PREFS.node("period"), Arrays.stream(Period.values()).map(p -> p.title).toList());
        app.headerActions(content, holder);

        search.setPromptText("Search record, action, detail or user…"); search.setId("activity-search"); HBox.setHgrow(search, Priority.ALWAYS);
        module.getItems().add("All modules"); module.getSelectionModel().selectFirst(); module.setPrefWidth(210); module.setId("activity-module");
        user.getItems().add("All users"); user.getSelectionModel().selectFirst(); user.setPrefWidth(180); user.setId("activity-user");
        var clear = button("Clear", "secondary", () -> { search.clear(); module.getSelectionModel().selectFirst(); user.getSelectionModel().selectFirst(); loadFeed(true); });
        var filters = new HBox(10, search, module, user, clear); filters.setAlignment(Pos.CENTER_LEFT);
        search.setOnAction(e -> loadFeed(true));
        module.setOnAction(e -> loadFeed(true)); user.setOnAction(e -> loadFeed(true));
        more.setId("activity-more");
        var export = ExportActions.buttons(app, "Activity history", this::exportRows);
        var feedPanel = new VBox(14, heading("Timeline", count, export), filters, feed, more); feedPanel.getStyleClass().add("panel");
        content.getChildren().addAll(summary, feedPanel,
                note("Shows what each module recorded, including stock movements and status changes. Older edits without a record cannot be reconstructed; sign-in history is in Administration."));
        period.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) { loadSummary(); loadFeed(true); } });
        app.run(() -> Map.entry(app.backend().history().modules(app.session()), app.backend().history().users(app.session())), lists -> {
            module.getItems().addAll(lists.getKey()); user.getItems().addAll(lists.getValue());
            loadSummary(); loadFeed(true);
        });
    }

    private Period current() { return Period.of((String) period.getSelectedToggle().getUserData()); }
    private String moduleFilter() { return "All modules".equals(module.getValue()) ? null : module.getValue(); }
    private String userFilter() { return "All users".equals(user.getValue()) ? null : user.getValue(); }

    // ------------------------------------------------------------------ summary

    private void loadSummary() {
        var p = current(); var to = LocalDate.now(ZoneOffset.UTC);
        app.run(() -> app.backend().history().summary(app.session(), p.from(), to), s -> summary.getChildren().setAll(renderSummary(s, p)));
    }

    private List<Node> renderSummary(ActivitySummary s, Period p) {
        String in = p == Period.ALL ? "since " + date(s.from()) : p == Period.TODAY ? "today" : "in the last " + p.title;
        var busiest = s.modules().isEmpty() ? null : s.modules().getFirst();
        var kpis = kpis(kpi("Events", Display.number(s.events()), in),
                kpi("Active users", Integer.toString(s.users()), s.people().isEmpty() ? "nobody yet" : "most active: " + s.people().getFirst().name()),
                kpi("Busiest module", busiest == null ? "—" : busiest.name(), busiest == null ? "no events" : Display.number(busiest.events()) + " event(s)"),
                kpi("Last activity", s.latest() == null ? "—" : ago(s.latest()), s.latest() == null ? "nothing recorded" : Display.time(s.latest())));
        long days = s.to().toEpochDay() - s.from().toEpochDay() + 1;
        String unit = days <= 14 ? "day" : days <= 98 ? "week" : "month"; // same rule as the chart buckets
        var chart = ReportCharts.columns(s.trend().stream().map(ActivitySummary.Point::label).toList(), s.trend().stream().map(x -> new long[]{x.events()}).toList(),
                List.of(new ReportCharts.Series("Events", "series-blue")), false, v -> Display.number(v));
        var modules = ReportCharts.ranking(s.modules().stream().limit(6).map(m -> new ReportCharts.Item(m.name(), m.events(), share(m.events(), s.events()))).toList(),
                v -> Display.number(v), "meter-blue");
        var people = ReportCharts.ranking(s.people().stream().limit(4).map(m -> new ReportCharts.Item(m.name(), m.events(), share(m.events(), s.events()))).toList(),
                v -> Display.number(v), "meter-green");
        var left = panel("Activity per " + unit, chart); left.setPrefWidth(560); left.setMinWidth(0); HBox.setHgrow(left, Priority.ALWAYS);
        var right = new VBox(16, panel("By module", modules), panel("By user", people)); right.setPrefWidth(440); right.setMinWidth(380); HBox.setHgrow(right, Priority.ALWAYS);
        var row = new HBox(16, left, right); row.setAlignment(Pos.TOP_LEFT);
        return List.of(kpis, row);
    }

    // ------------------------------------------------------------------ timeline

    private void loadFeed(boolean reset) {
        if (reset) { shown.clear(); version++; }
        int expected = version, offset = shown.size();
        var p = current(); String term = search.getText(), group = moduleFilter(), actor = userFilter();
        more.setDisable(true);
        app.run(() -> app.backend().history().search(app.session(), term, group, actor, p.from(), LocalDate.now(ZoneOffset.UTC), PAGE, offset), rows -> {
            if (expected != version) return;
            shown.addAll(rows);
            renderFeed();
            more.setDisable(rows.size() < PAGE); more.setVisible(!shown.isEmpty()); more.setManaged(more.isVisible());
        });
    }

    private void renderFeed() {
        feed.getChildren().clear();
        count.setText(shown.isEmpty() ? "" : "· " + Display.number(shown.size()) + (more.isDisabled() ? "" : "+") + " shown");
        if (shown.isEmpty()) {
            feed.getChildren().add(Dashboard.empty("Activity History", "No matching activity", "Change the period or the filters."));
            return;
        }
        LocalDate day = null;
        var today = LocalDate.now(ISTANBUL);
        for (int i = 0; i < shown.size(); i++) {
            var event = shown.get(i);
            var when = local(event.time());
            var date = when == null ? null : when.toLocalDate();
            if (date != null && !date.equals(day)) {
                day = date;
                String title = date.equals(today) ? "Today · " + DAY.format(date) : date.equals(today.minusDays(1)) ? "Yesterday · " + DAY.format(date) : DAY.format(date);
                var header = label(title.toUpperCase(Locale.ROOT), "eyebrow"); header.setPadding(new Insets(feed.getChildren().isEmpty() ? 0 : 14, 0, 8, 0));
                feed.getChildren().add(header);
            }
            boolean last = i == shown.size() - 1 || !Objects.equals(date, Optional.ofNullable(local(shown.get(i + 1).time())).map(LocalDateTime::toLocalDate).orElse(null));
            feed.getChildren().add(row(event, when, last));
        }
    }

    private Node row(ActivityEvent event, LocalDateTime when, boolean last) {
        var icon = Icons.of(iconFor(event.module())); icon.getStyleClass().add("metric-icon");
        var line = new Region(); line.getStyleClass().add("feed-line"); VBox.setVgrow(line, Priority.ALWAYS); line.setVisible(!last);
        var rail = new VBox(4, icon, line); rail.setAlignment(Pos.TOP_CENTER); rail.setMinWidth(26);
        var title = label(action(event.module(), event.action()) + (event.record() == null || event.record().isBlank() ? "" : " · " + event.record()), "feed-title");
        title.setStyle("-fx-font-size: 13px;"); title.setWrapText(true);
        var text = new VBox(3, title); HBox.setHgrow(text, Priority.ALWAYS);
        if (event.detail() != null && !event.detail().isBlank()) { var detail = label(event.detail(), "muted"); detail.setWrapText(true); text.getChildren().add(detail); }
        text.getChildren().add(label(event.module(), "feed-meta"));
        var initials = label(initials(event.actorName()), "avatar"); initials.setMinSize(28, 28); initials.setPrefSize(28, 28); initials.setMaxSize(28, 28);
        var who = new VBox(2, label(when == null ? "—" : CLOCK.format(when), "grid-total"), label(event.actorName(), "feed-meta")); who.setAlignment(Pos.TOP_RIGHT);
        var side = new HBox(10, who, initials); side.setAlignment(Pos.TOP_RIGHT); side.setMinWidth(Region.USE_PREF_SIZE);
        var box = new HBox(14, rail, text, side); box.setPadding(new Insets(0, 0, 14, 0));
        return box;
    }

    private List<List<String>> exportRows() {
        var p = current();
        var rows = app.backend().history().search(app.session(), search.getText(), moduleFilter(), userFilter(), p.from(), LocalDate.now(ZoneOffset.UTC), 500, 0);
        var data = new ArrayList<List<String>>();
        data.add(List.of("Time (UTC+3)", "User", "Module", "Action", "Record", "Details"));
        for (var e : rows) data.add(List.of(Display.time(e.time()), e.actorName(), e.module(), action(e.module(), e.action()), e.record(), e.detail()));
        return data;
    }

    // ------------------------------------------------------------------ wording

    /** A readable action: status changes, stock movement kinds and service events in plain words. */
    static String action(String module, String code) {
        if (code == null || code.isBlank()) return "";
        if (!code.equals(code.toUpperCase(Locale.ROOT))) return code;
        String known = switch (module + ":" + code) {
            case "Orders:DRAFT" -> "Order created"; case "Orders:CONFIRMED" -> "Order confirmed"; case "Orders:IN_PRODUCTION" -> "Order in production";
            case "Orders:PARTIALLY_FULFILLED" -> "Order partly shipped"; case "Orders:FULFILLED" -> "Order fulfilled"; case "Orders:CANCELLED" -> "Order cancelled";
            case "Production:PLANNED" -> "Work order planned"; case "Production:MATERIAL_PREPARATION" -> "Work order started"; case "Production:CUTTING" -> "Cutting started";
            case "Production:SEWING" -> "Sewing started"; case "Production:QUALITY_CONTROL" -> "Ready for quality control"; case "Production:CANCELLED" -> "Work order cancelled";
            case "Inventory:RECEIPT" -> "Stock received"; case "Inventory:CONSUMPTION" -> "Stock issued"; case "Inventory:RESERVE" -> "Stock reserved";
            case "Inventory:RELEASE" -> "Reservation released"; case "Inventory:RESERVATION_CONSUMPTION" -> "Reserved stock used";
            case "Purchasing:CREATED" -> "Purchase order created"; case "Purchasing:RECEIVED" -> "Goods received";
            case "Material Requirements:BOM_CREATED" -> "Recipe created"; case "Cutting:CREATED" -> "Cutting batch planned";
            case "Sewing:PROGRESS" -> "Sewing output"; case "Quality:DECISION" -> "Quality decision";
            case "Costing:ESTIMATE" -> "Planned cost recorded"; case "Costing:MATERIAL_COST" -> "Material cost posted"; case "Costing:OPERATION_COST" -> "Cost recorded";
            case "Shipments:CREATED" -> "Shipment created"; case "Shipments:SHIPMENT" -> "Goods shipped";
            case "Warehouse Transfers:DISPATCHED" -> "Transfer dispatched"; case "Warehouse Transfers:RECEIVED" -> "Transfer received";
            case "Subcontracting:SENT" -> "Sent to workshop"; case "Subcontracting:RECEIVED" -> "Workshop delivery received";
            default -> null;
        };
        if (known != null) return known;
        String words = code.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static String iconFor(String module) {
        return switch (module) {
            case "Production" -> "Production Planning"; case "Inventory" -> "Inventory & Warehouses"; case "Quality" -> "Quality Control";
            case "Delivery" -> "Delivery Tracking"; case "Operations" -> "Sewing"; case "Returns" -> "Returns & Rework"; case "Collections" -> "Model & Collections";
            case "Pricing" -> "Costing";
            default -> module;
        };
    }

    private static String initials(String name) {
        if (name == null || name.isBlank() || name.startsWith("Unknown")) return "?";
        var parts = name.strip().split("[-_. ]+");
        String result = parts.length > 1 ? "" + parts[0].charAt(0) + parts[1].charAt(0) : name.substring(0, Math.min(2, name.length()));
        return result.toUpperCase(Locale.ROOT);
    }

    private static LocalDateTime local(String utc) {
        try { return LocalDateTime.ofInstant(Instant.parse(utc), ISTANBUL); } catch (RuntimeException invalid) { return null; }
    }

    private static String ago(String utc) {
        try {
            long minutes = Duration.between(Instant.parse(utc), Instant.now()).toMinutes();
            if (minutes < 1) return "just now";
            if (minutes < 60) return minutes + " min ago";
            if (minutes < 60 * 24) return (minutes / 60) + " h ago";
            return (minutes / 60 / 24) + " days ago";
        } catch (RuntimeException invalid) { return "—"; }
    }

    private static String share(long part, long whole) { return whole == 0 ? "" : Math.round(part * 1000.0 / whole) / 10.0 + "%"; }
}
