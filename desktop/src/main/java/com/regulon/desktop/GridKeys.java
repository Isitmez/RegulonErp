package com.regulon.desktop;

import javafx.application.Platform;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import java.util.function.UnaryOperator;

/**
 * Spreadsheet-style entry for a grid of text fields: Enter and arrow keys move between cells, focus selects the
 * value so typing replaces it, and Ctrl+V pastes a block copied from Excel starting at the focused cell.
 * {@code cells[row][column]} may contain null for cells that cannot be edited.
 */
final class GridKeys {
    private GridKeys() { }

    static void install(TextField[][] cells, UnaryOperator<String> clean, Runnable changed) {
        for (int r = 0; r < cells.length; r++) for (int c = 0; c < cells[r].length; c++) {
            var field = cells[r][c];
            if (field == null) continue;
            int row = r, column = c;
            field.focusedProperty().addListener((o, was, focused) -> { if (focused) Platform.runLater(field::selectAll); });
            field.textProperty().addListener((o, a, b) -> changed.run());
            field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                boolean caretAtEnd = field.getCaretPosition() >= field.getText().length() || field.getSelectedText().length() == field.getText().length();
                boolean caretAtStart = field.getCaretPosition() == 0 || field.getSelectedText().length() == field.getText().length();
                if (e.isShortcutDown() && e.getCode() == KeyCode.V) { paste(cells, row, column, clean); changed.run(); e.consume(); }
                else if (e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.DOWN) { if (move(cells, row, column, 1, 0)) e.consume(); }
                else if (e.getCode() == KeyCode.UP) { if (move(cells, row, column, -1, 0)) e.consume(); }
                else if (e.getCode() == KeyCode.RIGHT && caretAtEnd) { if (move(cells, row, column, 0, 1)) e.consume(); }
                else if (e.getCode() == KeyCode.LEFT && caretAtStart) { if (move(cells, row, column, 0, -1)) e.consume(); }
            });
        }
    }

    /** Moves focus to the next editable cell in a direction; false when there is none. */
    private static boolean move(TextField[][] cells, int row, int column, int dr, int dc) {
        for (int r = row + dr, c = column + dc; r >= 0 && r < cells.length && c >= 0 && c < cells[r].length; r += dr, c += dc) {
            var target = cells[r][c];
            if (target != null && !target.isDisabled()) { target.requestFocus(); return true; }
        }
        return false;
    }

    /** Pastes tab/newline separated text; every value goes through {@code clean}. Cells outside the grid are ignored. */
    static int paste(TextField[][] cells, int row, int column, UnaryOperator<String> clean) {
        var clipboard = Clipboard.getSystemClipboard();
        if (!clipboard.hasString()) return 0;
        var lines = clipboard.getString().replace("\r", "").split("\n");
        int written = 0;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].isEmpty() && i == lines.length - 1) continue;
            var values = lines[i].split("\t", -1);
            for (int j = 0; j < values.length; j++) {
                int r = row + i, c = column + j;
                if (r >= cells.length || c >= cells[r].length || cells[r][c] == null || cells[r][c].isDisabled()) continue;
                cells[r][c].setText(clean.apply(values[j].strip())); written++;
            }
        }
        return written;
    }

    /** Keeps digits only, so "1.200", "1,200" and "1 200" paste as 1200. */
    static String digits(String value) { return value.replaceAll("[^0-9]", ""); }
}
