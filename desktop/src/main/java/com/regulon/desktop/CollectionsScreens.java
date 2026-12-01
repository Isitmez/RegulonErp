package com.regulon.desktop;

import com.regulon.collections.domain.GarmentModel;
import com.regulon.collections.domain.ModelView;
import com.regulon.collections.domain.ProductCollection;
import com.regulon.products.domain.Product;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.DesktopQueries.all;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Seasonal collections as cards and their garment models with product card, size/colour range and open demand. */
final class CollectionsScreens {
    private final RegulonDesktop app;
    private Long selected; // collection filter; null = all, 0 = unassigned
    CollectionsScreens(RegulonDesktop app) { this.app = app; }

    private record Data(List<ProductCollection> collections, List<ModelView> models, List<Product> products) { }

    void show() {
        var content = app.page("Model & Collections", "Seasonal collections and their models: product card, size and colour range and what is on order.");
        var collection = button("+ New collection", "secondary", () -> app.run(this::load, d -> collectionEditor(null))); collection.setId("collection-new");
        var model = button("+ New model", "primary", () -> app.run(this::load, d -> modelEditor(null, d))); model.setId("model-new");
        visible(app.can(Permission.MANAGE_PRODUCTS), collection, model);
        app.headerActions(content, collection, model);
        app.run(this::load, data -> render(content, data));
    }

    private Data load() {
        var b = app.backend(); var s = app.session();
        return new Data(all((l, o) -> b.collections().listCollections(s, l, o)), b.collections().modelViews(s), all((l, o) -> b.products().list(s, l, o)));
    }

    private void reload() { app.navigate("Model & Collections"); }

    private void render(VBox content, Data data) {
        var models = data.models();
        long linked = models.stream().filter(m -> m.model().productId() != null).count();
        long demand = models.stream().mapToLong(ModelView::openPieces).sum();
        long seasons = data.collections().stream().map(ProductCollection::season).distinct().count();
        content.getChildren().add(kpis(
                kpi("Collections", Integer.toString(data.collections().size()), seasons + " season(s)"),
                kpi("Models", Integer.toString(models.size()), linked + " linked to a product card" + (models.size() > linked ? " · " + (models.size() - linked) + " in development" : "")),
                kpi("On order", Display.number(demand) + " pcs", "open orders for these models"),
                kpi("Shipped", Display.number(models.stream().mapToLong(ModelView::shippedPieces).sum()) + " pcs", "delivered to customers so far")));
        var table = modelTable();
        var cards = new FlowPane(12, 12);
        var detail = new VBox(10);
        Runnable filter = () -> {
            table.getItems().setAll(models.stream().filter(m -> selected == null || (selected == 0 ? m.model().collectionId() == null : selected.equals(m.model().collectionId()))).toList());
            table.setPrefHeight(52 + 62 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        Runnable[] drawCards = new Runnable[1];
        drawCards[0] = () -> {
            cards.getChildren().clear();
            cards.getChildren().add(card("All models", "every collection", models.size() + " model(s) · " + Display.number(demand) + " pcs on order", null, selected == null, () -> { selected = null; drawCards[0].run(); filter.run(); }));
            for (var c : data.collections()) {
                var in = models.stream().filter(m -> Objects.equals(m.model().collectionId(), c.id())).toList();
                cards.getChildren().add(card(c.code() + " · " + c.name(), c.season(), in.size() + " model(s) · " + Display.number(in.stream().mapToLong(ModelView::openPieces).sum()) + " pcs on order",
                        c, Objects.equals(selected, c.id()), () -> { selected = c.id(); drawCards[0].run(); filter.run(); }));
            }
            long loose = models.stream().filter(m -> m.model().collectionId() == null).count();
            if (loose > 0) cards.getChildren().add(card("Unassigned", "no collection", loose + " model(s)", null, Objects.equals(selected, 0L), () -> { selected = 0L; drawCards[0].run(); filter.run(); }));
        };
        drawCards[0].run();
        var names = new HashMap<Long, ProductCollection>(); data.collections().forEach(c -> names.put(c.id(), c));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, m) -> { detail.getChildren().clear(); if (m != null) detail.getChildren().add(detail(m, names.get(m.model().collectionId()))); });
        var edit = action("Edit model", (ModelView m) -> true, m -> modelEditor(m.model(), data), table); edit.setId("model-edit"); primary(edit);
        var product = action("Open product card", (ModelView m) -> m.model().productId() != null, m -> { app.catalog().openCard(m.model().productId()); app.navigate("Products"); }, table);
        visible(app.can(Permission.MANAGE_PRODUCTS), edit);
        table.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !edit.isDisabled()) edit.fire(); });
        filter.run();
        var box = new VBox(14, heading("Models · " + models.size()), new FlowPane(8, 8, edit, product), table, detail);
        box.getStyleClass().add("panel");
        content.getChildren().addAll(panel("Collections", cards), box);
    }

    /** A collection card; clicking it filters the models, the pencil edits the collection. */
    private Node card(String title, String season, String caption, ProductCollection collection, boolean active, Runnable pick) {
        var head = new HBox(8, label(title, "product-name")); head.setAlignment(Pos.CENTER_LEFT);
        if (collection != null && app.can(Permission.MANAGE_PRODUCTS)) {
            var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
            var edit = button("Edit", "link-button", () -> collectionEditor(collection)); edit.setId("collection-edit");
            head.getChildren().addAll(space, edit);
        }
        var card = new VBox(6, head, label(season, "spec-chip"), label(caption, "form-hint"));
        card.getStyleClass().add("board-card"); if (active) card.getStyleClass().add("board-card-active");
        card.setPrefWidth(250); card.setOnMouseClicked(e -> pick.run());
        return card;
    }

    private TableView<ModelView> modelTable() {
        var table = new TableView<ModelView>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(fixed(col("Model", m -> m.model().code()), 120));
        table.getColumns().add(wide(col("Name", m -> m.model().name()), 180));
        table.getColumns().add(fixed(chip("Product card", m -> m.productCode() == null ? "In development" : m.productCode(), m -> m.productCode() == null ? "state-draft" : "state-done"), 150));
        table.getColumns().add(col("Sizes × colours", m -> m.variants() == 0 ? "—" : m.sizes() + " × " + m.colours()));
        table.getColumns().add(col("On order", m -> m.openPieces() == 0 ? "—" : Display.number(m.openPieces()) + " pcs"));
        table.getColumns().add(col("Shipped", m -> m.shippedPieces() == 0 ? "—" : Display.number(m.shippedPieces()) + " pcs"));
        table.getColumns().add(wide(col("Technical notes", m -> m.model().technicalNotes()), 280));
        table.setRowFactory(t -> new TableRow<>());
        var picture = new TableColumn<ModelView, ModelView>(""); picture.setMinWidth(62); picture.setMaxWidth(62); picture.setSortable(false);
        picture.setCellValueFactory(row -> new javafx.beans.property.ReadOnlyObjectWrapper<>(row.getValue()));
        picture.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(ModelView m, boolean empty) {
                super.updateItem(m, empty); setText(null);
                setGraphic(empty || m == null || m.model().productId() == null ? null : app.images().thumbnail(m.model().productId(), m.productCode(), 40));
            }
        });
        table.getColumns().addFirst(picture);
        table.setFixedCellSize(62);
        table.setPlaceholder(label("No models in this collection yet. Use + New model.", "form-hint"));
        return table;
    }

    private Node detail(ModelView m, ProductCollection collection) {
        var facts = new FlowPane(6, 6, label(collection == null ? "No collection" : collection.code() + " · " + collection.season(), "spec-chip"));
        if (m.productCode() != null) facts.getChildren().add(label(m.productCode() + " · " + m.productName(), "spec-chip"));
        if (m.variants() > 0) facts.getChildren().add(label(m.variants() + " variant(s)", "spec-chip"));
        if (m.variants() > 0) facts.getChildren().add(label(m.sizes() + " size(s) × " + m.colours() + " colour(s)", "spec-chip"));
        if (m.openOrders() > 0) facts.getChildren().add(label(Display.number(m.openPieces()) + " pcs in " + m.openOrders() + " open order(s)", "spec-chip"));
        if (m.productCode() == null) facts.getChildren().add(label("create a product card to take orders", "badge-soon"));
        var box = new VBox(8, label(m.model().code().toUpperCase(Locale.ROOT) + " · " + m.model().name().toUpperCase(Locale.ROOT), "eyebrow"), facts);
        if (!m.model().technicalNotes().isBlank()) box.getChildren().add(hint(m.model().technicalNotes()));
        return box;
    }

    // ------------------------------------------------------------------ editors

    private void collectionEditor(ProductCollection c) {
        new EntryForm(app.window(), c == null ? "New collection" : "Edit collection - " + c.code())
                .text("code", "Code", c == null ? "" : c.code()).text("name", "Collection name", c == null ? "" : c.name())
                .text("season", "Season", c == null ? "Spring/Summer " + (java.time.LocalDate.now().getYear() + 1) : c.season())
                .note("For example SS27 · Summer Essentials · Spring/Summer 2027.")
                .show().ifPresent(v -> {
                    String code = v.text("code"), name = v.text("name"), season = v.text("season");
                    app.run(() -> c == null ? app.backend().collections().createCollection(app.session(), code, name, season)
                                    : app.backend().collections().updateCollection(app.session(), c.id(), code, name, season),
                            saved -> { app.showNotice("Collection " + saved.code() + " saved."); reload(); });
                });
    }

    private record Link(Long id, String name) { }

    private void modelEditor(GarmentModel m, Data data) {
        var collections = new ArrayList<Link>(); collections.add(new Link(null, "No collection"));
        data.collections().forEach(c -> collections.add(new Link(c.id(), c.code() + " · " + c.name())));
        var products = new ArrayList<Link>(); products.add(new Link(null, "No product card yet"));
        data.products().stream().sorted(Comparator.comparing(Product::code)).forEach(p -> products.add(new Link(p.id(), p.code() + " · " + p.name())));
        var dialog = dialog(app, m == null ? "New model" : "Edit model - " + m.code());
        var save = new ButtonType("Save model", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var code = new TextField(m == null ? "" : m.code()); code.setPromptText("e.g. M-TEE-02"); code.setId("model-code");
        var name = new TextField(m == null ? "" : m.name()); name.setId("model-name");
        var collection = picker(collections, Link::name); collection.setId("model-collection");
        var product = picker(products, Link::name); product.setId("model-product");
        var notes = new TextArea(m == null ? "" : m.technicalNotes()); notes.setPrefRowCount(4); notes.setWrapText(true);
        Long preset = m != null ? m.collectionId() : selected != null && selected != 0 ? selected : null;
        collection.getSelectionModel().select(collections.stream().filter(l -> Objects.equals(l.id(), preset)).findFirst().orElse(collections.getFirst()));
        product.getSelectionModel().select(products.stream().filter(l -> m != null && Objects.equals(l.id(), m.productId())).findFirst().orElse(products.getFirst()));
        var error = label("", "error");
        var form = form();
        row(form, "Code", code); row(form, "Model name", name); row(form, "Collection", collection); row(form, "Product card", product); row(form, "Technical notes", notes);
        var content = new VBox(14, form, hint("Link the product card once it exists so orders, the size × colour range and shipments show here."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(600);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            String problem = code.getText().isBlank() ? "Enter a model code." : name.getText().isBlank() ? "Enter the model name." : null;
            if (problem != null) { error.setText(problem); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        String c = code.getText(), n = name.getText(), t = notes.getText(); Long col = collection.getValue().id(), prod = product.getValue().id();
        app.run(() -> m == null ? app.backend().collections().createModel(app.session(), c, n, col, prod, t)
                        : app.backend().collections().updateModel(app.session(), m.id(), c, n, col, prod, t),
                saved -> { app.showNotice("Model " + saved.code() + " saved."); reload(); });
    }
}
