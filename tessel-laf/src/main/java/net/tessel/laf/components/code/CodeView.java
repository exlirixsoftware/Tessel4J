package net.tessel.laf.components.code;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.Map;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.text.BadLocationException;
import javax.swing.text.Caret;
import javax.swing.text.Document;
import javax.swing.text.Element;
import javax.swing.text.Position;
import javax.swing.text.Segment;
import javax.swing.text.TabExpander;
import javax.swing.text.Utilities;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;

/**
 * The single view that renders a {@link CodeTextArea}'s document.
 *
 * <p>It paints only the rows intersecting the clip, takes token colours from the
 * {@link SyntaxHighlighter} cache, honours folded regions from the {@link FoldModel}, draws
 * visible whitespace and fold placeholders, and implements model/view mapping and vertical
 * caret navigation with folds taken into account. Lines are never wrapped.</p>
 */
final class CodeView extends View implements TabExpander {

    private final CodeTextArea area;
    private final Segment lineSeg = new Segment();
    private final Segment partSeg = new Segment();
    private Font font;
    private FontMetrics metrics;
    private int lineHeight;
    private int ascent;
    private int charWidth;
    private int maxColumns = -1;
    private final FoldModel noFolds = new FoldModel();

    CodeView(Element elem, CodeTextArea area) {
        super(elem);
        this.area = area;
    }

    // ------------------------------------------------------------------ metrics helpers

    private void updateMetrics() {
        Font f = area.getFont();
        if (f != font || metrics == null) {
            font = f;
            metrics = area.getFontMetrics(f);
            lineHeight = Math.max(1, metrics.getHeight());
            ascent = metrics.getAscent();
            charWidth = Math.max(1, metrics.charWidth('m'));
            maxColumns = -1;
        }
    }

    private FoldModel folds() {
        FoldModel f = area.getFoldModel();
        return f != null ? f : noFolds;
    }

    private Element root() {
        return getDocument().getDefaultRootElement();
    }

    private int lineCount() {
        return root().getElementCount();
    }

    private int lineEnd(Element line) {
        return Math.min(line.getEndOffset() - 1, getDocument().getLength());
    }

    private void loadLine(Element line, Segment seg) {
        int start = line.getStartOffset();
        try {
            getDocument().getText(start, Math.max(0, lineEnd(line) - start), seg);
        } catch (BadLocationException e) {
            seg.array = new char[0];
            seg.offset = 0;
            seg.count = 0;
        }
    }

    private int tabPixels() {
        return charWidth * Math.max(1, area.getTabSize());
    }

    private int tabBase() {
        return area.getInsets().left;
    }

    @Override
    public float nextTabStop(float x, int tabOffset) {
        int tp = tabPixels();
        int base = tabBase();
        int n = (int) ((x - base) / tp);
        return base + (float) (n + 1) * tp;
    }

    private int columnsOf(int line) {
        Element el = root().getElement(line);
        loadLine(el, lineSeg);
        int tab = Math.max(1, area.getTabSize());
        int col = 0;
        for (int i = 0; i < lineSeg.count; i++) {
            col = lineSeg.array[lineSeg.offset + i] == '\t' ? (col / tab + 1) * tab : col + 1;
        }
        return col;
    }

    /** Computes the widest line (in columns, tabs expanded) in one pass over the document. */
    private int scanMaxColumns() {
        Document doc = getDocument();
        int tab = Math.max(1, area.getTabSize());
        Segment seg = new Segment();
        seg.setPartialReturn(true);
        int max = 0;
        int col = 0;
        int offset = 0;
        int len = doc.getLength();
        try {
            while (offset < len) {
                doc.getText(offset, len - offset, seg);
                char[] a = seg.array;
                int end = seg.offset + seg.count;
                for (int i = seg.offset; i < end; i++) {
                    char c = a[i];
                    if (c == '\n') {
                        if (col > max) {
                            max = col;
                        }
                        col = 0;
                    } else if (c == '\t') {
                        col = (col / tab + 1) * tab;
                    } else {
                        col++;
                    }
                }
                offset += seg.count;
            }
        } catch (BadLocationException e) {
            return max;
        }
        return Math.max(max, col);
    }

    // ------------------------------------------------------------------ layout

    @Override
    public float getPreferredSpan(int axis) {
        updateMetrics();
        if (axis == X_AXIS) {
            if (maxColumns < 0) {
                maxColumns = scanMaxColumns();
            }
            return (float) (maxColumns + 3) * charWidth;
        }
        return (float) folds().visibleRowCount(lineCount()) * lineHeight;
    }

    // ------------------------------------------------------------------ painting

    @Override
    public void paint(Graphics g, Shape a) {
        updateMetrics();
        Rectangle alloc = a instanceof Rectangle r ? r : a.getBounds();
        Rectangle clip = g.getClipBounds();
        if (clip == null) {
            clip = alloc;
        }
        Graphics2D g2 = (Graphics2D) g;
        Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
        if (hints instanceof Map<?, ?> m) {
            g2.addRenderingHints(m);
        } else {
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }
        g2.setFont(font);

        FoldModel fm = folds();
        int rows = fm.visibleRowCount(lineCount());
        int firstRow = Math.max(0, (clip.y - alloc.y) / lineHeight);
        int lastRow = Math.min(rows - 1, (clip.y + clip.height - alloc.y) / lineHeight);
        int n = lineCount();
        for (int row = firstRow; row <= lastRow; row++) {
            int line = fm.rowToLine(row);
            if (line >= n) {
                break;
            }
            int y = alloc.y + row * lineHeight;
            paintLine(g2, line, alloc.x, y, clip);
        }
    }

    private void paintLine(Graphics2D g, int line, int x0, int top, Rectangle clip) {
        Theme theme = area.getTheme();
        Element el = root().getElement(line);
        int start = el.getStartOffset();
        loadLine(el, lineSeg);
        SyntaxHighlighter sh = area.getSyntaxHighlighter();
        Token[] tokens = sh != null ? sh.getTokens(line) : new Token[0];
        int baseline = top + ascent;
        float x = x0;
        int pos = 0;
        int count = lineSeg.count;
        float right = clip.x + clip.width;
        for (Token t : tokens) {
            if (x > right) {
                break;
            }
            int ts = Math.min(t.start(), count);
            int te = Math.min(t.end(), count);
            if (ts > pos) {
                g.setColor(theme.foreground());
                x = drawPart(g, pos, ts, x, baseline, start);
            }
            if (te > ts) {
                if (t.type() != TokenType.WHITESPACE) {
                    g.setColor(theme.colorFor(t.type()));
                    x = drawPart(g, ts, te, x, baseline, start);
                } else {
                    x = measurePart(ts, te, x, start);
                }
            }
            pos = Math.max(pos, te);
        }
        if (pos < count && x <= right) {
            g.setColor(theme.foreground());
            x = drawPart(g, pos, count, x, baseline, start);
        }
        if (area.isShowWhitespace()) {
            paintWhitespace(g, x0, top, theme.whitespace(), clip);
        }
        for (ErrorStripModel problems : area.allSquiggleModels()) {
            List<ErrorStripModel.Marker> markers = problems.getMarkers(line);
            if (!markers.isEmpty()) {
                paintSquiggles(g, markers, x0, top, start);
            }
        }
        if (folds().isCollapsed(line)) {
            float endX = measurePart(0, count, x0, start);
            paintFoldPlaceholder(g, line, (int) endX + charWidth, top, theme);
        }
    }

    private float drawPart(Graphics2D g, int from, int to, float x, int baseline, int lineStart) {
        partSeg.array = lineSeg.array;
        partSeg.offset = lineSeg.offset + from;
        partSeg.count = to - from;
        return Utilities.drawTabbedText(partSeg, x, baseline, g, this, lineStart + from);
    }

    private float measurePart(int from, int to, float x, int lineStart) {
        partSeg.array = lineSeg.array;
        partSeg.offset = lineSeg.offset + from;
        partSeg.count = to - from;
        return x + Utilities.getTabbedTextWidth(partSeg, metrics, x, this, lineStart + from);
    }

    private void paintWhitespace(Graphics2D g, int x0, int top, Color color, Rectangle clip) {
        g.setColor(color);
        float x = x0;
        int mid = top + lineHeight / 2;
        int spaceW = metrics.charWidth(' ');
        Stroke old = g.getStroke();
        g.setStroke(new BasicStroke(1f));
        for (int i = 0; i < lineSeg.count && x <= clip.x + clip.width; i++) {
            char c = lineSeg.array[lineSeg.offset + i];
            if (c == ' ') {
                int cx = (int) (x + spaceW / 2f);
                g.fillRect(cx - 1, mid - 1, 2, 2);
                x += spaceW;
            } else if (c == '\t') {
                float next = nextTabStop(x, i);
                int x1 = (int) x + 2;
                int x2 = (int) next - 3;
                if (x2 > x1) {
                    g.drawLine(x1, mid, x2, mid);
                    g.drawLine(x2 - 3, mid - 3, x2, mid);
                    g.drawLine(x2 - 3, mid + 3, x2, mid);
                }
                x = next;
            } else {
                x += metrics.charWidth(c);
            }
        }
        g.setStroke(old);
    }

    /**
     * Underlines problem ranges of the current line ({@link #lineSeg}): errors and warnings
     * with a wave, hints with a dotted line. Less severe markers are drawn first so errors end
     * up on top.
     */
    private void paintSquiggles(Graphics2D g, List<ErrorStripModel.Marker> markers, int x0, int top, int lineStart) {
        int y = top + lineHeight - 3;
        for (MarkerSeverity sev : MarkerSeverity.values()) {
            for (ErrorStripModel.Marker m : markers) {
                if (m.severity() != sev) {
                    continue;
                }
                int[] r = CodeTextArea.squiggleRange(m, lineSeg);
                int x1 = (int) measurePart(0, r[0], x0, lineStart);
                int x2 = r[1] > r[0] ? (int) measurePart(0, r[1], x0, lineStart) : x1 + charWidth;
                g.setColor(m.effectiveColor());
                if (sev == MarkerSeverity.INFO) {
                    for (int x = x1; x < x2; x += 3) {
                        g.fillRect(x, y + 1, 2, 1);
                    }
                } else {
                    boolean up = true;
                    for (int x = x1; x < x2; x += 2) {
                        int xe = Math.min(x + 2, x2);
                        g.drawLine(x, up ? y + 2 : y, xe, up ? y : y + 2);
                        up = !up;
                    }
                }
            }
        }
    }

    /**
     * Paints the clickable "…" / "…}" button of a collapsed fold; it is filled while the mouse
     * hovers over it. The geometry is shared with {@link CodeTextArea#foldPlaceholderBounds}.
     */
    private void paintFoldPlaceholder(Graphics2D g, int line, int x, int top, Theme theme) {
        String text = area.foldPlaceholderText(line);
        Rectangle b = CodeTextArea.placeholderRect(x, top, lineHeight, metrics, text);
        Graphics2D pg = (Graphics2D) g.create();
        try {
            pg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (area.getHoveredFoldLine() == line) {
                pg.setColor(theme.selection());
                pg.fillRoundRect(b.x, b.y, b.width, b.height, 6, 6);
            }
            pg.setColor(theme.foldMarker());
            pg.drawRoundRect(b.x, b.y, b.width - 1, b.height - 1, 6, 6);
            pg.drawString(text, b.x + 4, top + ascent);
        } finally {
            pg.dispose();
        }
    }

    // ------------------------------------------------------------------ model <-> view

    @Override
    public Shape modelToView(int pos, Shape a, Position.Bias b) throws BadLocationException {
        updateMetrics();
        Document doc = getDocument();
        if (pos < 0 || pos > doc.getLength() + 1) {
            throw new BadLocationException("Invalid offset", pos);
        }
        pos = Math.min(pos, doc.getLength());
        Rectangle alloc = a instanceof Rectangle r ? r : a.getBounds();
        FoldModel fm = folds();
        int line = root().getElementIndex(pos);
        int row = fm.lineToRow(line);
        if (fm.isHidden(line)) {
            line = fm.rowToLine(row);
            pos = lineEnd(root().getElement(line));
        }
        Element el = root().getElement(line);
        int start = el.getStartOffset();
        try {
            doc.getText(start, Math.max(0, pos - start), lineSeg);
        } catch (BadLocationException e) {
            lineSeg.count = 0;
        }
        float x = alloc.x + Utilities.getTabbedTextWidth(lineSeg, metrics, (float) alloc.x, this, start);
        return new Rectangle2D.Float(x, alloc.y + (float) row * lineHeight, 1, lineHeight);
    }

    @Override
    public int viewToModel(float fx, float fy, Shape a, Position.Bias[] bias) {
        updateMetrics();
        if (bias != null && bias.length > 0) {
            bias[0] = Position.Bias.Forward;
        }
        Rectangle alloc = a instanceof Rectangle r ? r : a.getBounds();
        FoldModel fm = folds();
        int rows = fm.visibleRowCount(lineCount());
        int row = (int) Math.floor((fy - alloc.y) / lineHeight);
        row = Math.max(0, Math.min(rows - 1, row));
        int line = Math.min(lineCount() - 1, fm.rowToLine(row));
        Element el = root().getElement(line);
        int start = el.getStartOffset();
        int end = lineEnd(el);
        if (fx <= alloc.x) {
            return start;
        }
        loadLine(el, lineSeg);
        int off = Utilities.getTabbedTextOffset(lineSeg, metrics, (float) alloc.x, fx, this, start, true);
        return Math.min(start + off, end);
    }

    @Override
    public int getNextVisualPositionFrom(int pos, Position.Bias b, Shape a, int direction,
                                         Position.Bias[] biasRet) throws BadLocationException {
        biasRet[0] = Position.Bias.Forward;
        Document doc = getDocument();
        FoldModel fm = folds();
        switch (direction) {
            case SwingConstants.NORTH, SwingConstants.SOUTH -> {
                if (pos < 0) {
                    return direction == SwingConstants.NORTH ? doc.getLength() : 0;
                }
                updateMetrics();
                Rectangle alloc = a instanceof Rectangle r ? r : a.getBounds();
                Caret caret = area.getCaret();
                Point magic = caret != null ? caret.getMagicCaretPosition() : null;
                Rectangle2D r = modelToView(pos, a, b).getBounds2D();
                float x = magic != null ? magic.x : (float) r.getX();
                int row = fm.lineToRow(root().getElementIndex(pos));
                int target = direction == SwingConstants.NORTH ? row - 1 : row + 1;
                int rows = fm.visibleRowCount(lineCount());
                if (target < 0) {
                    return 0;
                }
                if (target >= rows) {
                    return doc.getLength();
                }
                float y = alloc.y + target * (float) lineHeight + lineHeight / 2f;
                return viewToModel(x, y, a, biasRet);
            }
            case SwingConstants.EAST, SwingConstants.WEST -> {
                int np;
                if (pos < 0) {
                    np = direction == SwingConstants.EAST ? 0 : doc.getLength();
                } else if (direction == SwingConstants.EAST) {
                    np = Math.min(doc.getLength(), pos + 1);
                    if (np < doc.getLength() && Character.isLowSurrogate(charAt(np))) {
                        np++;
                    }
                } else {
                    np = Math.max(0, pos - 1);
                    if (np > 0 && Character.isLowSurrogate(charAt(np))) {
                        np--;
                    }
                }
                int line = root().getElementIndex(np);
                if (fm.isHidden(line)) {
                    int row = fm.lineToRow(line);
                    if (direction == SwingConstants.EAST) {
                        int next = fm.rowToLine(row + 1);
                        np = next < lineCount() ? root().getElement(next).getStartOffset() : doc.getLength();
                    } else {
                        np = lineEnd(root().getElement(fm.rowToLine(row)));
                    }
                }
                return np;
            }
            default -> throw new IllegalArgumentException("Bad direction: " + direction);
        }
    }

    private char charAt(int offset) {
        try {
            return getDocument().getText(offset, 1).charAt(0);
        } catch (BadLocationException e) {
            return '\0';
        }
    }

    // ------------------------------------------------------------------ document changes

    @Override
    public void insertUpdate(DocumentEvent e, Shape a, ViewFactory f) {
        updateMetrics();
        if (maxColumns >= 0) {
            int first = root().getElementIndex(e.getOffset());
            int last = root().getElementIndex(Math.min(e.getOffset() + e.getLength(), getDocument().getLength()));
            if (last - first > 1_000) {
                maxColumns = -1;
            } else {
                for (int i = first; i <= last; i++) {
                    maxColumns = Math.max(maxColumns, columnsOf(i));
                }
            }
        }
        changed(e);
    }

    @Override
    public void removeUpdate(DocumentEvent e, Shape a, ViewFactory f) {
        if (e.getChange(root()) != null) {
            maxColumns = -1;
        }
        changed(e);
    }

    @Override
    public void changedUpdate(DocumentEvent e, Shape a, ViewFactory f) {
        area.repaint();
    }

    private void changed(DocumentEvent e) {
        if (e.getChange(root()) != null) {
            preferenceChanged(null, true, true);
            area.repaint();
        } else {
            preferenceChanged(null, true, false);
            int row = folds().lineToRow(root().getElementIndex(e.getOffset()));
            area.repaint(0, area.getInsets().top + row * lineHeight, area.getWidth(), lineHeight);
        }
    }

    /** Forces a full width recomputation on the next layout. */
    void invalidateWidth() {
        maxColumns = -1;
        metrics = null;
    }
}
