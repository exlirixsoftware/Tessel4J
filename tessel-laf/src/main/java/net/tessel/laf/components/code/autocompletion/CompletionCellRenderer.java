package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.Theme;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.util.EnumMap;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.ListCellRenderer;

/**
 * Paints one completion row: kind icon, label with the matched characters in bold, detail
 * right-aligned and dimmed, strikethrough for deprecated items. Painted directly (no HTML) so
 * that rendering stays cheap for long lists.
 */
final class CompletionCellRenderer extends JComponent implements ListCellRenderer<CompletionRanker.Ranked> {

    private static final long serialVersionUID = 1L;
    static final int ICON_SIZE = 14;
    static final int PAD = 6;

    private transient Theme theme;
    private Font font;
    private Font bold;
    private transient CompletionRanker.Ranked value;
    private boolean selected;
    private final transient Map<CompletionItem.Kind, KindIcon> icons = new EnumMap<>(CompletionItem.Kind.class);

    CompletionCellRenderer() {
        setOpaque(true);
    }

    void configure(Theme t, Font f) {
        theme = t;
        if (f != font) {
            font = f;
            bold = f.deriveFont(Font.BOLD);
        }
    }

    /** Height of a row for the given font. */
    int rowHeight() {
        return Math.max(ICON_SIZE + 4, getFontMetrics(font).getHeight() + 4);
    }

    /** Preferred row width for an item (label and detail). */
    int widthOf(CompletionRanker.Ranked r) {
        FontMetrics fm = getFontMetrics(bold);
        String detail = r.item().detail();
        return PAD + ICON_SIZE + PAD + fm.stringWidth(r.item().label())
                + (detail != null ? 24 + getFontMetrics(font).stringWidth(detail) : 0) + PAD;
    }

    @Override
    public Component getListCellRendererComponent(JList<? extends CompletionRanker.Ranked> list,
                                                  CompletionRanker.Ranked v, int index, boolean isSelected,
                                                  boolean cellHasFocus) {
        value = v;
        selected = isSelected;
        return this;
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (value == null || theme == null) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g;
        Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
        if (hints instanceof Map<?, ?> m) {
            g2.addRenderingHints(m);
        } else {
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }
        int w = getWidth();
        int h = getHeight();
        g2.setColor(selected ? theme.completionSelectionBackground() : theme.completionBackground());
        g2.fillRect(0, 0, w, h);
        CompletionItem item = value.item();
        icons.computeIfAbsent(item.kind(), k -> new KindIcon(k, ICON_SIZE)).paintIcon(this, g2, PAD, (h - ICON_SIZE) / 2);

        FontMetrics fm = g2.getFontMetrics(font);
        FontMetrics fmb = g2.getFontMetrics(bold);
        int baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
        int x = PAD + ICON_SIZE + PAD;
        String label = item.label();
        int[] match = value.matches();
        int mi = 0;
        java.awt.Color normal = selected ? theme.completionSelectionForeground() : theme.completionForeground();
        int labelStart = x;
        for (int i = 0; i < label.length(); i++) {
            boolean matched = mi < match.length && match[mi] == i;
            if (matched) {
                mi++;
            }
            String ch = String.valueOf(label.charAt(i));
            g2.setFont(matched ? bold : font);
            g2.setColor(matched ? theme.completionMatch() : normal);
            g2.drawString(ch, x, baseline);
            x += (matched ? fmb : fm).stringWidth(ch);
        }
        if (item.deprecated()) {
            g2.setColor(normal);
            int sy = baseline - fm.getAscent() / 3;
            g2.drawLine(labelStart, sy, x, sy);
        }
        String detail = item.detail();
        if (detail != null && !detail.isEmpty()) {
            g2.setFont(font);
            g2.setColor(selected ? theme.completionSelectionForeground() : theme.completionDetail());
            int available = w - x - 24 - PAD;
            String shown = detail;
            if (fm.stringWidth(shown) > available) {
                while (shown.length() > 1 && fm.stringWidth(shown + "…") > available) {
                    shown = shown.substring(0, shown.length() - 1);
                }
                shown = available > fm.stringWidth("…") ? shown + "…" : "";
            }
            g2.drawString(shown, w - PAD - fm.stringWidth(shown), baseline);
        }
    }
}
