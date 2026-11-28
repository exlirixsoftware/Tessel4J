package net.tessel.laf.components.code.autocompletion;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.EnumMap;
import java.util.Map;
import javax.swing.Icon;

/**
 * Completion-kind icons drawn with Graphics2D (no image files): a coloured circle or rounded
 * square with a letter. The colours work on light and dark backgrounds.
 */
final class KindIcon implements Icon {

    private record Style(Color color, String letter, boolean square) {
    }

    private static final Map<CompletionItem.Kind, Style> STYLES = new EnumMap<>(CompletionItem.Kind.class);

    static {
        STYLES.put(CompletionItem.Kind.CLASS, new Style(new Color(0x3D7EDB), "C", false));
        STYLES.put(CompletionItem.Kind.INTERFACE, new Style(new Color(0x3FA36B), "I", false));
        STYLES.put(CompletionItem.Kind.ENUM, new Style(new Color(0xD9822B), "E", false));
        STYLES.put(CompletionItem.Kind.METHOD, new Style(new Color(0xA35CC7), "m", false));
        STYLES.put(CompletionItem.Kind.CONSTRUCTOR, new Style(new Color(0xA35CC7), "c", false));
        STYLES.put(CompletionItem.Kind.FIELD, new Style(new Color(0x2E9AA3), "f", false));
        STYLES.put(CompletionItem.Kind.VARIABLE, new Style(new Color(0xC79A2E), "v", false));
        STYLES.put(CompletionItem.Kind.PACKAGE, new Style(new Color(0x8C6B4F), "p", true));
        STYLES.put(CompletionItem.Kind.KEYWORD, new Style(new Color(0x7C8696), "k", true));
        STYLES.put(CompletionItem.Kind.SNIPPET, new Style(new Color(0xD1497F), "s", true));
        STYLES.put(CompletionItem.Kind.TEXT, new Style(new Color(0x9A9A9A), "w", true));
    }

    private final CompletionItem.Kind kind;
    private final int size;

    KindIcon(CompletionItem.Kind kind, int size) {
        this.kind = kind;
        this.size = size;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Style st = STYLES.get(kind);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(st.color());
            if (st.square()) {
                g2.fillRoundRect(x, y, size, size, 4, 4);
            } else {
                g2.fillOval(x, y, size, size);
            }
            g2.setColor(st.color().darker());
            g2.setStroke(new BasicStroke(1f));
            if (st.square()) {
                g2.drawRoundRect(x, y, size - 1, size - 1, 4, 4);
            } else {
                g2.drawOval(x, y, size - 1, size - 1);
            }
            g2.setColor(Color.WHITE);
            g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(8, size - 5)));
            FontMetrics fm = g2.getFontMetrics();
            int tx = x + (size - fm.stringWidth(st.letter())) / 2;
            int ty = y + (size - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(st.letter(), tx, ty);
        } finally {
            g2.dispose();
        }
    }

    @Override
    public int getIconWidth() {
        return size;
    }

    @Override
    public int getIconHeight() {
        return size;
    }
}
