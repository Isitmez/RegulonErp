package com.regulon.desktop;

import com.regulon.inventory.domain.InventoryOverview;
import com.regulon.inventory.domain.MaterialUnit;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Minimum stock for every material in one grid, with available stock and production need beside it; Excel paste. */
final class MinimumsDialog {
    private final RegulonDesktop app;
    MinimumsDialog(RegulonDesktop app) { this.app = app; }

    void open(InventoryOverview overview, Runnable done) {
        var materials = overview.materials().stream().sorted(Comparator.comparing(InventoryOverview.MaterialStock::code)).toList();
        if (materials.isEmpty()) { app.showNotice("Create materials first (Master Data)."); return; }
        var dialog = dialog(app, "Minimum stock levels");
        var save = new ButtonType("Save minimums", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var grid = new GridPane(); grid.setHgap(12); grid.setVgap(6);
        String[] heads = {"Material", "Available", "Production needs", "Minimum"};
        for (int i = 0; i < heads.length; i++) grid.add(label(heads[i], "chart-head"), i, 0);
        var fields = new TextField[materials.size()][1];
        for (int i = 0; i < materials.size(); i++) {
            var m = materials.get(i);
            fields[i][0] = cell(m.minimum() == null ? "" : Display.quantity(m.minimum()), 100);
            grid.add(label(m.code() + " · " + m.name(), "defect-name"), 0, i + 1);
            grid.add(label(qty(m.available(), m.unit()), "muted"), 1, i + 1);
            grid.add(label(m.needed() == 0 ? "—" : qty(m.needed(), m.unit()), "muted"), 2, i + 1);
            grid.add(new HBox(6, fields[i][0], label(unit(m.unit()), "muted")) {{ setAlignment(Pos.CENTER_LEFT); }}, 3, i + 1);
        }
        var error = label("", "error"); error.setWrapText(true);
        GridKeys.install(fields, value -> value.replaceAll("[^0-9.,]", ""), () -> error.setText(""));
        var content = new VBox(12, new ScrollPane(grid) {{ setFitToWidth(true); setPrefViewportHeight(Math.min(520, 60 + 40 * materials.size())); getStyleClass().add("card-scroll"); }},
                hint("A material below its minimum shows as 'Below minimum' on the stock screen. Leave a cell empty for no minimum. Ctrl+V pastes a column from Excel."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(760);
        dialog.getDialogPane().setContent(content);
        Platform.runLater(() -> fields[0][0].requestFocus());
        var built = new java.util.concurrent.atomic.AtomicReference<Map<Long, Long>>();
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var changes = new HashMap<Long, Long>();
                for (int i = 0; i < materials.size(); i++) {
                    var m = materials.get(i); var text = fields[i][0].getText().strip();
                    Long value = text.isEmpty() || text.equals("0") ? null : Display.thousandths(text);
                    if (value != null && m.unit() == MaterialUnit.PIECE && value % 1000 != 0) throw new IllegalArgumentException(m.code() + ": pieces are whole units.");
                    if (!Objects.equals(value, m.minimum())) changes.put(m.materialId(), value);
                }
                if (changes.isEmpty()) throw new IllegalArgumentException("Nothing changed.");
                built.set(changes);
            } catch (IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var changes = built.get();
        app.run(() -> app.backend().stockControl().saveLevels(app.session(), changes), levels -> { app.showNotice(changes.size() + " minimum level(s) saved."); done.run(); });
    }
}
