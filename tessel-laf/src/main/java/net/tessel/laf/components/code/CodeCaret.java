package net.tessel.laf.components.code;

import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.geom.Rectangle2D;
import java.util.Map;
import javax.swing.plaf.UIResource;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;

/**
 * Caret that paints itself according to a {@link CaretStyle}: the text area's
 * {@link CodeTextArea#getCaretStyle() caret style} in insert mode and its
 * {@link CodeTextArea#getOverwriteCaretStyle() overwrite caret style} in overwrite mode.
 *
 * <p>Block-shaped styles span the character under the caret (tabs and wide glyphs included);
 * the filled {@link CaretStyle#BLOCK} redraws that character in the background colour so it
 * stays readable.</p>
 */
final class CodeCaret extends DefaultCaret implements UIResource {

    private static final long serialVersionUID = 1L;
    private static final int DAMAGE_PAD = 4;

    private final CodeTextArea area;

    CodeCaret(CodeTextArea area) {
        this.area = area;
        setBlinkRate(530);
    }

    private CaretStyle activeStyle() {
        CaretStyle s = area.isOverwriteMode() ? area.getOverwriteCaretStyle() : area.getCaretStyle();
        return s != null ? s : CaretStyle.VERTICAL_LINE;
    }

    @Override
    public void paint(Graphics g) {
        if (!isVisible()) {
            return;
        }
        paintAt(g, getDot());
    }

    /**
     * Returns whether a repaint request covers exactly this caret's damage area, i.e. it
     * comes from this caret (blinking or moving). Used to blink secondary carets in sync.
     */
    synchronized boolean isDamageRect(int rx, int ry, int rw, int rh) {
        return rx == x && ry == y && rw == width && rh == height && rw > 0;
    }

    /**
     * Returns the area to repaint for a caret drawn at an offset.
     *
     * @param dot document offset
     * @return the rectangle, or {@code null}
     */
    Rectangle caretBounds(int dot) {
        try {
            Rectangle2D r = area.modelToView2D(dot);
            if (r == null) {
                return null;
            }
            Rectangle b = r.getBounds();
            int w = Math.max(cellWidth(dot, r), thickWidth());
            return new Rectangle(b.x - DAMAGE_PAD, b.y, w + 2 * DAMAGE_PAD, b.height);
        } catch (BadLocationException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ multi-caret mouse gestures

    private java.awt.Point boxAnchor;
    private boolean boxDragged;

    private static boolean isMultiCaretGesture(java.awt.event.MouseEvent e) {
        return javax.swing.SwingUtilities.isMiddleMouseButton(e)
                || (javax.swing.SwingUtilities.isLeftMouseButton(e) && e.isAltDown() && e.isShiftDown());
    }

    private boolean placeholderPress;
    private boolean swallowClick;

    @Override
    public void mousePressed(java.awt.event.MouseEvent e) {
        swallowClick = false;
        if (javax.swing.SwingUtilities.isLeftMouseButton(e) && !e.isShiftDown() && !e.isAltDown()) {
            int fold = area.foldPlaceholderAt(e.getPoint());
            if (fold >= 0) {
                placeholderPress = true; // the click unfolds; it must not move the caret or select
                area.unfoldFromPlaceholder(fold);
                e.consume();
                return;
            }
        }
        if (isMultiCaretGesture(e) && area.isEnabled()) {
            boxAnchor = e.getPoint();
            boxDragged = false;
            area.requestFocusInWindow();
            e.consume();
            return;
        }
        if (!e.isShiftDown() || !javax.swing.SwingUtilities.isLeftMouseButton(e)) {
            area.getMultiCaret().clear();
        }
        super.mousePressed(e);
    }

    @Override
    public void mouseDragged(java.awt.event.MouseEvent e) {
        if (placeholderPress) {
            e.consume();
            return;
        }
        if (boxAnchor != null) {
            boxDragged = true;
            area.getMultiCaret().boxSelect(boxAnchor, e.getPoint());
            e.consume();
            return;
        }
        super.mouseDragged(e);
    }

    @Override
    public void mouseReleased(java.awt.event.MouseEvent e) {
        if (placeholderPress) {
            placeholderPress = false;
            swallowClick = true; // the click event that may follow belongs to the unfold
            e.consume();
            return;
        }
        if (boxAnchor != null) {
            if (!boxDragged && javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                area.getMultiCaret().toggleCaretAt(e.getPoint());
            }
            boxAnchor = null;
            e.consume();
            return;
        }
        super.mouseReleased(e);
    }

    @Override
    public void mouseClicked(java.awt.event.MouseEvent e) {
        if (swallowClick) {
            swallowClick = false;
            e.consume();
            return;
        }
        if (isMultiCaretGesture(e)) {
            e.consume();
            return;
        }
        super.mouseClicked(e);
    }

    /**
     * Paints a caret in the current style at an offset (used for the primary and for
     * secondary carets).
     *
     * @param g   the graphics context
     * @param dot document offset
     */
    void paintAt(Graphics g, int dot) {
        Rectangle2D r;
        try {
            r = area.modelToView2D(dot);
        } catch (BadLocationException e) {
            return; // caret outside document: nothing to paint
        }
        if (r == null) {
            return;
        }
        int x = (int) r.getX();
        int y = (int) r.getY();
        int h = (int) r.getHeight();
        int w = cellWidth(dot, r);
        g.setColor(area.getCaretColor());
        switch (activeStyle()) {
            case VERTICAL_LINE -> g.fillRect(x, y, 2, h);
            case THICK_VERTICAL_LINE -> g.fillRect(x, y, thickWidth(), h);
            case UNDERLINE -> {
                int t = Math.max(2, h / 10);
                g.fillRect(x, y + h - t, w, t);
            }
            case BLOCK_BORDER -> g.drawRect(x, y, w - 1, h - 1);
            case BLOCK -> {
                g.fillRect(x, y, w, h);
                paintCharInverted(g, dot, x, y, w, h);
            }
            default -> throw new IllegalStateException("Unknown caret style");
        }
    }

    /** Redraws the character under a filled block caret in the background colour. */
    private void paintCharInverted(Graphics g, int dot, int x, int y, int w, int h) {
        char c = area.charAt(dot);
        if (c == '\0' || c == '\n' || Character.isWhitespace(c)) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
            if (hints instanceof Map<?, ?> m) {
                g2.addRenderingHints(m);
            } else {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            }
            Shape oldClip = g2.getClip();
            g2.clipRect(x, y, w, h);
            g2.setFont(area.getFont());
            g2.setColor(area.getBackground());
            String s = Character.isHighSurrogate(c) ? area.textBetween(dot, dot + 2) : String.valueOf(c);
            g2.drawString(s, x, y + area.getFontMetrics(area.getFont()).getAscent());
            g2.setClip(oldClip);
        } finally {
            g2.dispose();
        }
    }

    /**
     * Width of the character cell under the caret: the distance to the next caret position on
     * the same row, or the width of {@code 'm'} at the end of a line.
     */
    private int cellWidth(int dot, Rectangle2D at) {
        FontMetrics fm = area.getFontMetrics(area.getFont());
        int fallback = Math.max(2, fm.charWidth('m'));
        char c = area.charAt(dot);
        if (c == '\0' || c == '\n') {
            return fallback;
        }
        int next = Character.isHighSurrogate(c) ? dot + 2 : dot + 1;
        try {
            Rectangle2D r = area.modelToView2D(Math.min(next, area.getDocument().getLength()));
            if (r != null && r.getY() == at.getY() && r.getX() > at.getX()) {
                return (int) Math.ceil(r.getX() - at.getX());
            }
        } catch (BadLocationException e) {
            // fall back to a regular cell
        }
        return fallback;
    }

    private int thickWidth() {
        return Math.max(3, area.getFontMetrics(area.getFont()).charWidth('m') / 4);
    }

    @Override
    protected synchronized void damage(Rectangle r) {
        if (r == null) {
            return;
        }
        int w;
        switch (activeStyle()) {
            case VERTICAL_LINE -> w = 2;
            case THICK_VERTICAL_LINE -> w = thickWidth();
            default -> w = cellWidth(getDot(), r);
        }
        x = r.x - DAMAGE_PAD;
        y = r.y;
        width = w + 2 * DAMAGE_PAD;
        height = r.height;
        repaint();
    }

    /** Repaints the caret area immediately, e.g. after the style changed. */
    void refresh() {
        try {
            Rectangle2D r = area.modelToView2D(getDot());
            if (r != null) {
                Rectangle b = r.getBounds();
                int w = Math.max(cellWidth(getDot(), r), thickWidth());
                area.repaint(b.x - DAMAGE_PAD, b.y, w + 2 * DAMAGE_PAD, b.height);
            }
        } catch (BadLocationException e) {
            area.repaint();
        }
    }
}
