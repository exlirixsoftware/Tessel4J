package net.tessel.laf.components.code;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.beans.PropertyChangeListener;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.JViewport;
import javax.swing.event.CaretListener;
import javax.swing.event.ChangeListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;

/**
 * A minimap: a miniature of the whole document next to the editor, drawn as coloured blocks
 * (one pixel per character column, {@value #ROW_HEIGHT} pixels per line) in the token colours
 * of the theme, with a translucent slider showing the visible part.
 *
 * <p>Click to jump to a place, drag the slider (or anywhere) to scroll, and use the mouse
 * wheel over it like over the editor. When the document is taller than the minimap, the
 * minimap itself scrolls proportionally with the editor, so the slider always stays inside
 * it. Folded lines are skipped, matching the editor's rows.</p>
 *
 * <p>Only the visible minimap rows are painted, straight from the highlighter's token cache,
 * so the minimap costs about as much as painting one screen of text. Call {@link #dispose()}
 * to remove its listeners.</p>
 */
public final class Minimap extends JComponent {

    private static final long serialVersionUID = 1L;
    /** Height of one document line in the minimap, in pixels. */
    static final int ROW_HEIGHT = 3;
    /** Width of one character column, in pixels. */
    static final int COLUMN_WIDTH = 1;
    /** Height of the drawn bar within a row; the rest is a gap between lines. */
    private static final int BAR_HEIGHT = Math.max(1, ROW_HEIGHT - 1);
    private static final int DEFAULT_WIDTH = 110;
    private static final int LEFT_PAD = 6;

    private final CodeTextArea area;
    private final JViewport viewport;
    private transient Document document;
    private final transient Map<TokenType, Color> colors = new EnumMap<>(TokenType.class);
    private transient Theme colorTheme;
    private boolean hover;
    private int dragOffset = -1;
    private int lastCaretLine = -1;

    private final transient ChangeListener viewportListener = e -> repaint();
    private final transient ChangeListener foldListener = e -> repaint();
    private final transient SyntaxHighlighter.Listener tokenListener = (first, last) -> repaint();
    private final transient CaretListener caretListener = this::onCaretMoved;
    private final transient PropertyChangeListener areaListener = e -> {
        if ("document".equals(e.getPropertyName())) {
            attach((Document) e.getNewValue());
        }
        repaint();
    };
    private final transient DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            repaint();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            repaint();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // nothing
        }
    };

    /**
     * Creates a minimap.
     *
     * @param area     the text area to summarise
     * @param viewport the viewport the text area scrolls in
     */
    public Minimap(CodeTextArea area, JViewport viewport) {
        this.area = Objects.requireNonNull(area);
        this.viewport = Objects.requireNonNull(viewport);
        setOpaque(true);
        viewport.addChangeListener(viewportListener);
        area.getFoldModel().addChangeListener(foldListener);
        area.getSyntaxHighlighter().addListener(tokenListener);
        area.addCaretListener(caretListener);
        for (String p : new String[] {"document", "font", "background", "tabSize"}) {
            area.addPropertyChangeListener(p, areaListener);
        }
        attach(area.getDocument());
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                    pressAt(e.getY());
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragOffset >= 0) {
                    scrollToSliderTop(e.getY() - dragOffset);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                dragOffset = -1;
                repaint();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                int lines = e.getScrollType() == MouseWheelEvent.WHEEL_UNIT_SCROLL
                        ? e.getUnitsToScroll() : e.getWheelRotation() * visibleRows();
                Rectangle vis = viewport.getViewRect();
                scrollTo(vis.y + lines * area.getLineHeight());
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
    }

    private void attach(Document doc) {
        if (document != null) {
            document.removeDocumentListener(documentListener);
        }
        document = doc;
        if (doc != null) {
            doc.addDocumentListener(documentListener);
        }
    }

    /** Removes all listeners. */
    public void dispose() {
        viewport.removeChangeListener(viewportListener);
        area.getFoldModel().removeChangeListener(foldListener);
        area.getSyntaxHighlighter().removeListener(tokenListener);
        area.removeCaretListener(caretListener);
        for (String p : new String[] {"document", "font", "background", "tabSize"}) {
            area.removePropertyChangeListener(p, areaListener);
        }
        attach(null);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(DEFAULT_WIDTH, 0);
    }

    private void onCaretMoved(javax.swing.event.CaretEvent e) {
        int line = area.lineOf(e.getDot());
        if (line != lastCaretLine) {
            lastCaretLine = line;
            repaint();
        }
    }

    // ------------------------------------------------------------------ geometry

    private int rows() {
        return area.getFoldModel().visibleRowCount(area.getLineCount());
    }

    private int visibleRows() {
        return Math.max(1, viewport.getExtentSize().height / Math.max(1, area.getLineHeight()));
    }

    private int maxScroll() {
        return Math.max(0, area.getHeight() - viewport.getExtentSize().height);
    }

    /** How far the miniature is scrolled (in minimap pixels) so the slider stays visible. */
    int contentOffset() {
        int contentH = rows() * ROW_HEIGHT;
        int h = getHeight();
        int max = maxScroll();
        if (contentH <= h || max == 0) {
            return 0;
        }
        double ratio = (double) viewport.getViewPosition().y / max;
        return (int) Math.round(ratio * (contentH - h));
    }

    /** Top of the viewport slider in minimap coordinates. */
    int sliderTop() {
        int lh = Math.max(1, area.getLineHeight());
        int firstRow = Math.max(0, viewport.getViewPosition().y - area.getInsets().top) / lh;
        return firstRow * ROW_HEIGHT - contentOffset();
    }

    /** Height of the viewport slider. */
    int sliderHeight() {
        return Math.max(4, visibleRows() * ROW_HEIGHT);
    }

    /** Scrolls the editor so that the slider's top is at {@code top}. */
    void scrollToSliderTop(int top) {
        int contentH = rows() * ROW_HEIGHT;
        int h = getHeight();
        int lh = area.getLineHeight();
        int track = h - sliderHeight();
        if (contentH > h && track > 0) {
            double ratio = Math.max(0, Math.min(1, (double) top / track));
            scrollTo((int) Math.round(ratio * maxScroll()));
        } else {
            scrollTo(area.getInsets().top + Math.max(0, top) / ROW_HEIGHT * lh);
        }
    }

    private void scrollTo(int y) {
        int clamped = Math.max(0, Math.min(maxScroll(), y));
        Point p = viewport.getViewPosition();
        if (p.y != clamped) {
            viewport.setViewPosition(new Point(p.x, clamped));
        }
    }

    /** Pressing on the slider starts a drag; pressing elsewhere centres the slider there first. */
    private void pressAt(int y) {
        int top = sliderTop();
        int sh = sliderHeight();
        if (y < top || y >= top + sh) {
            int contentH = rows() * ROW_HEIGHT;
            if (contentH > getHeight()) {
                scrollToSliderTop(y - sh / 2);
            } else {
                int row = (y + contentOffset()) / ROW_HEIGHT;
                int lh = area.getLineHeight();
                scrollTo(area.getInsets().top + row * lh - viewport.getExtentSize().height / 2);
            }
            top = sliderTop();
        }
        dragOffset = Math.max(0, Math.min(sh, y - top));
        repaint();
    }

    // ------------------------------------------------------------------ painting

    private Color colorFor(Theme theme, TokenType type) {
        if (theme != colorTheme) {
            colors.clear();
            colorTheme = theme;
        }
        return colors.computeIfAbsent(type, t -> {
            Color c = theme.colorFor(t);
            Color bg = theme.background();
            // blend 15% towards the background so the miniature reads as a texture, not text
            return new Color((c.getRed() * 85 + bg.getRed() * 15) / 100,
                    (c.getGreen() * 85 + bg.getGreen() * 15) / 100,
                    (c.getBlue() * 85 + bg.getBlue() * 15) / 100);
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        Theme theme = area.getTheme();
        Rectangle clip = g.getClipBounds();
        if (clip == null) {
            clip = new Rectangle(0, 0, getWidth(), getHeight());
        }
        g.setColor(theme.background());
        g.fillRect(clip.x, clip.y, clip.width, clip.height);
        g.setColor(theme.gutterBorder());
        g.drawLine(0, clip.y, 0, clip.y + clip.height);

        FoldModel folds = area.getFoldModel();
        int lineCount = area.getLineCount();
        int rows = rows();
        int off = contentOffset();
        int firstRow = Math.max(0, (clip.y + off) / ROW_HEIGHT);
        int lastRow = Math.min(rows - 1, (clip.y + clip.height + off) / ROW_HEIGHT);
        int maxCols = (getWidth() - LEFT_PAD) / COLUMN_WIDTH;
        int tabSize = Math.max(1, area.getTabSize());
        SyntaxHighlighter sh = area.getSyntaxHighlighter();

        int caretRow = folds.lineToRow(area.lineOf(area.getCaretPosition()));
        if (caretRow >= firstRow && caretRow <= lastRow) {
            g.setColor(theme.currentLine());
            g.fillRect(1, caretRow * ROW_HEIGHT - off, getWidth() - 1, ROW_HEIGHT);
        }

        for (int row = firstRow; row <= lastRow; row++) {
            int line = folds.rowToLine(row);
            if (line >= lineCount) {
                break;
            }
            String text = area.lineText(line);
            Token[] tokens = sh.getTokens(line);
            int y = row * ROW_HEIGHT - off;
            int col = 0;
            int pos = 0;
            for (Token t : tokens) {
                if (col >= maxCols) {
                    break;
                }
                int end = Math.min(t.end(), text.length());
                if (t.type() == TokenType.WHITESPACE) {
                    for (; pos < end; pos++) {
                        col = text.charAt(pos) == '\t' ? (col / tabSize + 1) * tabSize : col + 1;
                    }
                    continue;
                }
                g.setColor(colorFor(theme, t.type()));
                int runStart = -1;
                for (; pos < end && col < maxCols; pos++) {
                    char c = text.charAt(pos);
                    boolean blank = c == ' ' || c == '\t';
                    if (!blank && runStart < 0) {
                        runStart = col;
                    } else if (blank && runStart >= 0) {
                        g.fillRect(LEFT_PAD + runStart * COLUMN_WIDTH, y, (col - runStart) * COLUMN_WIDTH, BAR_HEIGHT);
                        runStart = -1;
                    }
                    col = c == '\t' ? (col / tabSize + 1) * tabSize : col + 1;
                }
                if (runStart >= 0) {
                    g.fillRect(LEFT_PAD + runStart * COLUMN_WIDTH, y, (Math.min(col, maxCols) - runStart) * COLUMN_WIDTH,
                            BAR_HEIGHT);
                }
                pos = Math.max(pos, end);
            }
        }

        // viewport slider
        int top = sliderTop();
        int sh2 = sliderHeight();
        Color fg = theme.foreground();
        int alpha = dragOffset >= 0 ? 60 : hover ? 42 : 26;
        g.setColor(new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), alpha));
        g.fillRect(1, top, getWidth() - 1, sh2);
    }
}
