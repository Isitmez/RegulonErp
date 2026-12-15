package com.regulon.desktop;

import com.regulon.products.domain.Product;
import com.regulon.products.domain.ProductVariant;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.nio.file.Path;
import java.util.List;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

/** Product workspace; all writes go through the existing authorized services. */
final class ProductCatalog {
    private final RegulonDesktop app;
    private final java.util.function.Function<javafx.stage.Window, java.io.File> photoChooser;
    ProductCatalog(RegulonDesktop app) { this(app, owner -> {
        var chooser = new FileChooser(); chooser.setTitle("Choose product photo");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Product photo", "*.png", "*.jpg", "*.jpeg"));
        return chooser.showOpenDialog(owner);
    }); }
    ProductCatalog(RegulonDesktop app, java.util.function.Function<javafx.stage.Window, java.io.File> photoChooser) { this.app = app; this.photoChooser = photoChooser; this.cards = new ProductCardTabs(app, this); }
    void show() {
        var page = app.page("Products", "Manage products, photos and order variants.");
        var search = new TextField(); search.setPromptText("Search product name or code..."); search.setId("product-search");
        HBox.setHgrow(search, Priority.ALWAYS);
        var create = button("+ New product", "primary", () -> editor(null)); create.setId("new-product"); permitted(create);
        var count = label("Loading products...", "catalog-count");
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var bulk = button("Bulk pricing", "secondary", () -> new CommercialScreens(app).bulkPricing(this::show)); bulk.setId("bulk-pricing");
        bulk.setVisible(app.can(Permission.MANAGE_COSTING)); bulk.setManaged(bulk.isVisible());
        var toolbar = new HBox(12, count, space, bulk, create); toolbar.setAlignment(Pos.CENTER_LEFT); toolbar.getStyleClass().add("catalog-summary");
        var body = new HBox(24); body.getStyleClass().add("catalog-workspace"); page.getChildren().addAll(toolbar, body);
        app.run(() -> new Listing(all((l, o) -> app.backend().products().list(app.session(), l, o)), app.backend().products().specs(app.session())), listing -> {
            var products = listing.products(); var specs = listing.specs();
            var list = table(products);
            app.addProductColumn(list, Product::id, Product::code, Product::name, Product::code);
            list.getColumns().add(col("Type", p -> specs.containsKey(p.id()) ? Display.label(specs.get(p.id()).garmentType()) : "—"));
            list.getColumns().add(col("Fit", p -> specs.containsKey(p.id()) ? Display.label(specs.get(p.id()).fit()) : "—"));
            list.setId("product-table"); list.setPrefHeight(48 + 62 * Math.max(3, Math.min(6, products.size())));
            var empty = new VBox(8, label("No matching products", "section-title"), label("Change your search or add a product.", "form-hint"));
            empty.setAlignment(Pos.CENTER); empty.getStyleClass().add("catalog-empty"); list.setPlaceholder(empty);
            count.setText(products.size() + " products - Product catalog");
            var clear = button("Clear", "secondary", search::clear); clear.disableProperty().bind(search.textProperty().isEmpty());
            var searchRow = new HBox(8, search, clear); searchRow.getStyleClass().add("catalog-search");
            var selectionHint = label("Select a product to open its product card.", "form-hint"); selectionHint.setWrapText(true);
            var catalog = new VBox(16, searchRow, list, selectionHint); catalog.getStyleClass().add("catalog-list"); HBox.setHgrow(catalog, Priority.ALWAYS); catalog.setMinWidth(340);
            var details = new VBox(14); details.getStyleClass().add("catalog-detail"); details.setPrefWidth(620); details.setMinWidth(560);
            body.getChildren().setAll(catalog, details);
            search.textProperty().addListener((obs, old, value) -> {
                var selected = list.getSelectionModel().getSelectedItem();
                String term = value.strip().toLowerCase(java.util.Locale.ENGLISH);
                list.getItems().setAll(products.stream().filter(p -> (p.code() + " " + p.name()).toLowerCase(java.util.Locale.ENGLISH).contains(term)).toList());
                count.setText(list.getItems().size() + " / " + products.size() + " products - Product catalog");
                if (selected != null && list.getItems().contains(selected)) list.getSelectionModel().select(selected);
                else if (!list.getItems().isEmpty()) list.getSelectionModel().selectFirst();
            });
            list.getSelectionModel().selectedItemProperty().addListener((obs, old, product) -> {
                details.getChildren().clear();
                if (product == null) { details.getChildren().add(label("Select a product to view details.", "muted")); return; }
                var photo = app.images().thumbnail(product.id(), product.code(), 112);
                var productName = label(product.name(), "section-title"); productName.setWrapText(true);
                var identity = new HBox(14, photo, new VBox(6, label("PRODUCT CARD", "eyebrow"), productName, label(product.code(), "product-code")));
                identity.setAlignment(Pos.CENTER_LEFT); identity.getStyleClass().add("product-identity");
                details.getChildren().setAll(label("Loading product card...", "form-hint"));
                app.run(() -> cards.load(product.id()), data -> {
                    if (list.getSelectionModel().getSelectedItem() != product) return;
                    var tabs = cards.build(product, identity, data, () -> reopen(product.id()));
                    VBox.setVgrow(tabs, Priority.ALWAYS);
                    details.getChildren().setAll(tabs);
                    if (selectedTab >= 0 && selectedTab < tabs.getTabs().size()) tabs.getSelectionModel().select(selectedTab);
                    tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> selectedTab = b.intValue());
                });
            });
            if (reopenId != null) products.stream().filter(p -> p.id() == reopenId).findFirst().ifPresent(p -> list.getSelectionModel().select(p));
            reopenId = null;
            if (list.getSelectionModel().getSelectedItem() == null && !products.isEmpty()) list.getSelectionModel().selectFirst();
            else details.getChildren().add(label("Add your first product with a photo.", "muted"));
        });
    }
    private record Listing(List<Product> products, java.util.Map<Long, com.regulon.products.domain.ProductSpec> specs) { }
    private final ProductCardTabs cards;
    private Long reopenId;
    private int selectedTab;
    /** Makes the next products page open this product on its Recipe tab (navigate to Products afterwards). */
    void openRecipe(long productId) { reopenId = productId; selectedTab = 3; }
    /** Makes the next products page open this product on its first tab (navigate to Products afterwards). */
    void openCard(long productId) { reopenId = productId; selectedTab = 0; }
    /** Reloads the products page and re-selects the given product, keeping the open card tab. */
    private void reopen(long productId) { reopenId = productId; show(); }
    private void permitted(javafx.scene.Node node) { node.setVisible(app.can(Permission.MANAGE_PRODUCTS)); node.setManaged(node.isVisible()); }

    void editor(Product current) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle(current == null ? "New product" : "Edit product");
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Save product", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE));
        var code = new TextField(current == null ? "" : current.code()); code.setId("product-code"); code.setPromptText("e.g. TSH-001");
        var name = new TextField(current == null ? "" : current.name()); name.setId("product-name"); name.setPromptText("e.g. Cotton crew-neck T-shirt");
        Path[] selected = {null};
        var preview = new StackPane(); preview.setMinSize(220, 220); preview.getStyleClass().add("photo-upload");
        if (current != null) preview.getChildren().add(app.images().thumbnail(current.id(), current.code(), 200));
        else preview.getChildren().add(label("+\nProduct photo", "upload-placeholder"));
        var feedback = label("PNG / JPEG - Up to 10 MB - 4096 x 4096 px", "form-hint"); feedback.setWrapText(true);
        var select = button("Choose photo", "secondary", () -> {
            var file = photoChooser.apply(dialog.getDialogPane().getScene().getWindow());
            if (file == null) return;
            try {
                ProductImages.validate(file.toPath());
                var image = new Image(file.toURI().toString(), 210, 210, true, true);
                if (image.isError()) throw new IllegalArgumentException();
                var view = new ImageView(image); preview.getChildren().setAll(view); selected[0] = file.toPath(); feedback.setText(file.getName());
            } catch (Exception invalid) { feedback.setText("Cannot read image. Choose a PNG/JPEG up to 10 MB and 4096 x 4096 pixels."); }
        }); select.setId("product-photo-select");
        var photoColumn = new VBox(12, preview, select, feedback); photoColumn.setPrefWidth(240);
        var error = label("", "error"); error.setWrapText(true);
        var fields = new VBox(14, label("PRODUCT INFORMATION", "eyebrow"), label("Build your catalog", "section-title"), field("Product code", code), field("Product name", name),
                label("After saving, add size, color and SKU from the product details.", "form-hint"), error); fields.setPrefWidth(310);
        ((Label) fields.getChildren().get(4)).setWrapText(true);
        var content = new HBox(26, photoColumn, fields); content.setStyle("-fx-padding: 24;");
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try { new Product(0, code.getText().strip(), name.getText().strip()); }
            catch (RuntimeException invalid) { error.setText("Enter a valid product code and name."); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        String productCode = code.getText().strip(), productName = name.getText().strip(); Path photo = selected[0];
        app.run(() -> {
            if (photo != null) ProductImages.validate(photo);
            var service = app.backend().products();
            Product product = current == null ? service.create(app.session(), productCode, productName) : service.update(app.session(), current.id(), productCode, productName);
            boolean photoSaved = true;
            if (photo != null) try { app.images().save(product.id(), photo); } catch (Exception failed) { photoSaved = false; }
            return new Saved(product, photoSaved);
        }, result -> {
            app.images().invalidate(result.product().id()); app.navigate("Products");
            app.showNotice(result.photoSaved() ? "Product saved. You can now add variants." : "Product saved, but the photo could not be saved. Edit the existing product and choose the photo again.");
        });
    }
    private record Saved(Product product, boolean photoSaved) { }
    void variant(Product product) {
        new EntryForm(app.window(), "Variant - " + product.name()).text("sku", "SKU", "").text("size", "Size", "").text("color", "Color", "").show().ifPresent(values -> {
            String sku = values.text("sku"), size = values.text("size"), color = values.text("color");
            app.run(() -> app.backend().products().createVariant(app.session(), product.id(), sku, size, color), ignored -> reopen(product.id()));
        });
    }
}
