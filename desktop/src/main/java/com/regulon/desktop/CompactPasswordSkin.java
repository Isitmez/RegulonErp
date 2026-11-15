package com.regulon.desktop;

import javafx.beans.binding.Bindings;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.TextField;
import javafx.scene.control.skin.TextFieldSkin;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

import java.util.Objects;

/**
 * Masks passwords with the regular bullet (U+2022) instead of JavaFX's default black circle (U+25CF).
 * The bundled UI font has no U+25CF glyph, so the default mask fell back to an oversized symbol;
 * the plain bullet alone is too small, so only the masked text is drawn {@value #MASK_SCALE}x larger.
 * The prompt text and the field height keep the control's own font.
 * Applied to every password field through {@code .password-field { -fx-skin: ... }} in regulon.css.
 */
public final class CompactPasswordSkin extends TextFieldSkin {
    private static final double MASK_SCALE = 1.4;

    public CompactPasswordSkin(TextField control) {
        super(control);
        Text mask = findTextNode(this.getChildren(), control.getPromptText());
        if (mask != null) {
            mask.fontProperty().unbind();
            mask.fontProperty().bind(Bindings.createObjectBinding(() -> {
                Font font = control.getFont();
                return Font.font(font.getFamily(), font.getSize() * MASK_SCALE);
            }, control.fontProperty()));
        }
    }

    @Override protected String maskText(String text) { return "•".repeat(text == null ? 0 : text.length()); }

    /** The skin's text node is the Text that is not showing the prompt. */
    private static Text findTextNode(Iterable<Node> nodes, String prompt) {
        for (Node node : nodes) {
            if (node instanceof Text text && !Objects.equals(text.getText(), prompt)) return text;
            if (node instanceof Parent parent) {
                Text found = findTextNode(parent.getChildrenUnmodifiable(), prompt);
                if (found != null) return found;
            }
        }
        return null;
    }
}
