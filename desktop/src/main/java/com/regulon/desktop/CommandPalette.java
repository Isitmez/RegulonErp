package com.regulon.desktop;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.effect.GaussianBlur;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.List;
import java.util.Locale;

/**
 * Spotlight-style command palette (Ctrl+K): a blurred, dimmed backdrop and a centred card with a search field
 * and a filtered list of modules and actions. Arrow keys move, Enter runs, Esc or a backdrop click closes.
 */
final class CommandPalette {
    record Entry(String title, String caption, String icon, Runnable action) { }

    private final StackPane root;
    private final Node behind;
    private final List<Entry> entries;
    private StackPane overlay;

    CommandPalette(StackPane root, Node behind, List<Entry> entries) {
        this.root = root; this.behind = behind; this.entries = entries;
    }

    boolean isOpen() { return overlay != null; }

    void open() {
        if (overlay != null) return;
        var search = new TextField(); search.setPromptText("Search modules and actions…"); search.getStyleClass().add("palette-search");
        HBox.setHgrow(search, Priority.ALWAYS);
        var glyph = Icons.search(); glyph.getStyleClass().add("palette-glyph");
        var esc = new Label("ESC"); esc.getStyleClass().add("kbd");
        var header = new HBox(10, glyph, search, esc); header.setAlignment(Pos.CENTER_LEFT); header.getStyleClass().add("palette-header");
        var list = new ListView<Entry>(FXCollections.observableArrayList(entries)); list.getStyleClass().add("palette-list");
        list.setPrefHeight(380); list.setFixedCellSize(50);
        list.setCellFactory(v -> new ListCell<>() {
            @Override protected void updateItem(Entry item, boolean empty) {
                super.updateItem(item, empty); setText(null);
                if (empty || item == null) { setGraphic(null); return; }
                var icon = Icons.of(item.icon()); icon.getStyleClass().add("palette-icon");
                var text = new VBox(1, RegulonDesktop.label(item.title(), "palette-title"), RegulonDesktop.label(item.caption(), "palette-caption"));
                var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
                var row = new HBox(12, icon, text, space, RegulonDesktop.label("↵", "palette-enter")); row.setAlignment(Pos.CENTER_LEFT);
                setGraphic(row);
            }
        });
        var empty = RegulonDesktop.label("No matches", "muted"); list.setPlaceholder(empty);
        var footer = new HBox(14, hint("↑↓", "navigate"), hint("↵", "open"), hint("Ctrl K", "toggle")); footer.getStyleClass().add("palette-footer");
        var card = new VBox(header, list, footer); card.getStyleClass().add("palette");
        card.setMaxSize(620, Region.USE_PREF_SIZE);
        var backdrop = new Region(); backdrop.getStyleClass().add("palette-backdrop");
        overlay = new StackPane(backdrop, card);
        StackPane.setAlignment(card, Pos.TOP_CENTER); StackPane.setMargin(card, new Insets(110, 24, 24, 24));
        backdrop.setOnMouseClicked(e -> close());

        search.textProperty().addListener((o, a, term) -> {
            String t = term.strip().toLowerCase(Locale.ROOT);
            list.getItems().setAll(entries.stream().filter(e -> fuzzy((e.title() + " " + e.caption()).toLowerCase(Locale.ROOT), t)).toList());
            if (!list.getItems().isEmpty()) list.getSelectionModel().selectFirst();
        });
        overlay.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            int i = list.getSelectionModel().getSelectedIndex(), n = list.getItems().size();
            switch (e.getCode()) {
                case ESCAPE -> { close(); e.consume(); }
                case DOWN -> { if (n > 0) { list.getSelectionModel().select((i + 1) % n); list.scrollTo(Math.max(0, list.getSelectionModel().getSelectedIndex() - 3)); } e.consume(); }
                case UP -> { if (n > 0) { list.getSelectionModel().select((i - 1 + n) % n); list.scrollTo(Math.max(0, list.getSelectionModel().getSelectedIndex() - 3)); } e.consume(); }
                case ENTER -> { run(list.getSelectionModel().getSelectedItem()); e.consume(); }
                default -> { if (e.getCode() == KeyCode.K && e.isShortcutDown()) { close(); e.consume(); } }
            }
        });
        list.setOnMouseClicked(e -> { if (e.getClickCount() >= 1 && list.getSelectionModel().getSelectedItem() != null) run(list.getSelectionModel().getSelectedItem()); });
        list.getSelectionModel().selectFirst();

        root.getChildren().add(overlay);
        backdrop.setOpacity(0); card.setOpacity(0); card.setScaleX(.96); card.setScaleY(.96); card.setTranslateY(-10);
        var blur = new GaussianBlur(0); if (!Motion.reduced()) behind.setEffect(blur);
        new Timeline(new KeyFrame(Duration.millis(Motion.reduced() ? 1 : 260),
                new KeyValue(backdrop.opacityProperty(), 1, Motion.EASE_OUT), new KeyValue(card.opacityProperty(), 1, Motion.EASE_OUT),
                new KeyValue(card.scaleXProperty(), 1, Motion.EASE_OUT), new KeyValue(card.scaleYProperty(), 1, Motion.EASE_OUT),
                new KeyValue(card.translateYProperty(), 0, Motion.EASE_OUT), new KeyValue(blur.radiusProperty(), 8, Motion.EASE_OUT))).play();
        search.requestFocus();
    }

    void close() { close(null); }

    private void close(Runnable then) {
        if (overlay == null) return;
        var closing = overlay; overlay = null;
        closing.setMouseTransparent(true);
        var card = closing.getChildren().get(1); var backdrop = closing.getChildren().get(0);
        var blur = behind.getEffect() instanceof GaussianBlur g ? g : new GaussianBlur(0);
        var out = new Timeline(new KeyFrame(Duration.millis(Motion.reduced() ? 1 : 180),
                new KeyValue(backdrop.opacityProperty(), 0, Interpolator.EASE_IN), new KeyValue(card.opacityProperty(), 0, Interpolator.EASE_IN),
                new KeyValue(card.scaleXProperty(), .97, Interpolator.EASE_IN), new KeyValue(card.scaleYProperty(), .97, Interpolator.EASE_IN),
                new KeyValue(blur.radiusProperty(), 0, Interpolator.EASE_IN)));
        out.setOnFinished(e -> { root.getChildren().remove(closing); behind.setEffect(null); });
        out.play();
        if (then != null) then.run();
    }

    private void run(Entry entry) {
        if (entry == null) return;
        close(entry.action());
    }

    private static HBox hint(String key, String text) {
        var k = RegulonDesktop.label(key, "kbd"); var box = new HBox(6, k, RegulonDesktop.label(text, "palette-caption")); box.setAlignment(Pos.CENTER_LEFT); return box;
    }

    /** Every character of {@code term} appears in order in {@code text}. */
    private static boolean fuzzy(String text, String term) {
        if (term.isEmpty() || text.contains(term)) return true;
        int at = 0;
        for (char c : term.toCharArray()) { if (c == ' ') continue; at = text.indexOf(c, at); if (at < 0) return false; at++; }
        return true;
    }
}
