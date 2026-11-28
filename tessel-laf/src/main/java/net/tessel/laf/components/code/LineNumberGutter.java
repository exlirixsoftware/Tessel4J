package net.tessel.laf.components.code;

import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.geom.AffineTransform;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.ToolTipManager;
import javax.swing.event.CaretListener;
import javax.swing.event.ChangeListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;

/**
 * Row header for a {@link CodeTextArea}: an optional icon column (see {@link LineIconModel}),
 * line numbers, a current-line marker and clickable fold markers. Only the rows intersecting
 * the clip are painted; caret moves repaint just the old and new row.
 *
 * <p>Layout from left to right: icons, line numbers, fold markers. The icon column is shown
 * while at least one icon exists, or always if {@link #setIconColumnAlwaysVisible(boolean)} is
 * set (needed when users should be able to click an empty line to add an icon). Icons are
 * scaled to the line height and show their tooltip on hover.</p>
 *
 * <p>Clicking a fold marker toggles that fold; clicking a line number selects the line; clicks
 * on the icon column or line numbers are reported to {@link GutterClickListener}s.
 * Call {@link #dispose()} to remove its listeners from the text area.</p>
 */
public final class LineNumberGutter extends JComponent {

    private static final long serialVersionUID = 1L;
    private static final int PAD_LEFT = 8;
    private static final int PAD_RIGHT = 4;
    private static final int ICON_PAD = 3;

    /** Listener for clicks on the gutter. */
    @FunctionalInterface
    public interface GutterClickListener {
        /**
         * Called when the icon column or a line number is clicked.
         *
         * @param line     zero-based document line
         * @param iconArea {@code true} if the click was in the icon column
         * @param event    the mouse event (button, click count, modifiers)
         */
        void gutterClicked(int line, boolean iconArea, MouseEvent event);
    }

    private final CodeTextArea area;
    private int digits = -1;
    private int caretRow = -1;
    private transient Document document;
    private final transient LineIconModel icons = new LineIconModel();
    private final transient List<GutterClickListener> clickListeners = new ArrayList<>();
    private boolean iconColumnAlwaysVisible;
    private boolean iconColumnShown;
    private int lineNumberOffset;
    private boolean showFoldMarkers = true;
    private FoldMarkerStyle foldMarkerStyle = FoldMarkerStyle.BOX;

    private final transient DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            linesChanged(e);
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            linesChanged(e);
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // nothing to do
        }
    };
    private final transient CaretListener caretListener = this::onCaretMoved;
    private final transient ChangeListener foldListener = e -> {
        revalidate();
        repaint();
    };
    private final transient ChangeListener iconListener = e -> {
        if (iconColumnVisible() != iconColumnShown) {
            revalidate();
        }
        repaint();
    };
    private final transient PropertyChangeListener areaPropertyListener = e -> {
        if ("document".equals(e.getPropertyName())) {
            attach((Document) e.getNewValue());
        }
        digits = -1;
        revalidate();
        repaint();
    };
    private final transient ComponentListener resizeListener = new ComponentAdapter() {
        @Override
        public void componentResized(java.awt.event.ComponentEvent e) {
            revalidate();
            repaint();
        }
    };

    /**
     * Creates a gutter for a text area.
     *
     * @param area the text area
     */
    public LineNumberGutter(CodeTextArea area) {
        this.area = area;
        setOpaque(true);
        area.addCaretListener(caretListener);
        area.getFoldModel().addChangeListener(foldListener);
        area.addPropertyChangeListener("document", areaPropertyListener);
        area.addPropertyChangeListener("font", areaPropertyListener);
        area.addComponentListener(resizeListener);
        icons.addChangeListener(iconListener);
        attach(area.getDocument());
        ToolTipManager.sharedInstance().registerComponent(this);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                onClick(e);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                boolean marker = e.getX() >= markerX() && regionAtY(e.getY()) != null;
                boolean icon = e.getX() < iconColumnWidth() && !clickListeners.isEmpty() && lineAtY(e.getY()) >= 0;
                setCursor(Cursor.getPredefinedCursor(marker || icon ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    private void attach(Document doc) {
        if (document != null) {
            document.removeDocumentListener(documentListener);
        }
        document = doc;
        if (doc != null) {
            doc.addDocumentListener(documentListener);
        }
        icons.install(doc);
    }

    /**
     * Returns the line icons shown in this gutter.
     *
     * @return the icon model (zero-based lines)
     */
    public LineIconModel getIconModel() {
        return icons;
    }

    /**
     * Shifts the displayed line numbers, for text areas that show an excerpt of a larger file
     * (line 0 is displayed as {@code offset + 1}).
     *
     * @param offset the number of lines before the excerpt
     */
    public void setLineNumberOffset(int offset) {
        lineNumberOffset = Math.max(0, offset);
        digits = -1;
        revalidate();
        repaint();
    }

    /**
     * Sets how fold markers are drawn.
     *
     * @param style the style (default {@link FoldMarkerStyle#BOX})
     */
    public void setFoldMarkerStyle(FoldMarkerStyle style) {
        foldMarkerStyle = Objects.requireNonNull(style);
        repaint();
    }

    /**
     * Returns how fold markers are drawn.
     *
     * @return the style
     */
    public FoldMarkerStyle getFoldMarkerStyle() {
        return foldMarkerStyle;
    }

    /**
     * Shows or hides the fold markers column.
     *
     * @param show {@code true} to show fold markers (the default)
     */
    public void setShowFoldMarkers(boolean show) {
        showFoldMarkers = show;
        revalidate();
        repaint();
    }

    /**
     * Keeps the icon column visible even when no icon is set.
     *
     * @param always {@code true} to always reserve space for icons
     */
    public void setIconColumnAlwaysVisible(boolean always) {
        iconColumnAlwaysVisible = always;
        revalidate();
        repaint();
    }

    /**
     * Returns whether the icon column is always visible.
     *
     * @return {@code true} if always visible
     */
    public boolean isIconColumnAlwaysVisible() {
        return iconColumnAlwaysVisible;
    }

    /**
     * Adds a click listener.
     *
     * @param l the listener
     */
    public void addGutterClickListener(GutterClickListener l) {
        clickListeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a click listener.
     *
     * @param l the listener
     */
    public void removeGutterClickListener(GutterClickListener l) {
        clickListeners.remove(l);
    }

    private boolean iconColumnVisible() {
        return iconColumnAlwaysVisible || !icons.isEmpty();
    }

    private int iconSize() {
        return Math.max(8, area.getLineHeight() - 2);
    }

    private int iconColumnWidth() {
        return iconColumnVisible() ? iconSize() + 2 * ICON_PAD : 0;
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        if (e.getX() >= iconColumnWidth()) {
            return null;
        }
        int line = lineAtY(e.getY());
        LineIconModel.LineIcon li = line < 0 ? null : icons.getIcon(line);
        return li == null ? null : li.tooltip();
    }

    /** Removes all listeners from the text area and its document. */
    public void dispose() {
        area.removeCaretListener(caretListener);
        area.getFoldModel().removeChangeListener(foldListener);
        area.removePropertyChangeListener("document", areaPropertyListener);
        area.removePropertyChangeListener("font", areaPropertyListener);
        area.removeComponentListener(resizeListener);
        ToolTipManager.sharedInstance().unregisterComponent(this);
        attach(null);
        icons.dispose();
        clickListeners.clear();
    }

    private void onCaretMoved(javax.swing.event.CaretEvent e) {
        int row = area.getFoldModel().lineToRow(area.lineOf(e.getDot()));
        if (row != caretRow) {
            repaintRow(caretRow);
            repaintRow(row);
            caretRow = row;
        }
    }

    private void linesChanged(DocumentEvent e) {
        if (e.getChange(e.getDocument().getDefaultRootElement()) != null) {
            int d = digitsFor(area.getLineCount() + lineNumberOffset);
            if (d != digits) {
                revalidate();
            }
            repaint();
        }
    }

    private static int digitsFor(int lines) {
        return Math.max(3, String.valueOf(Math.max(1, lines)).length());
    }

    private FontMetrics fm() {
        return getFontMetrics(area.getFont());
    }

    private int markerSize() {
        return Math.max(9, fm().getHeight() / 2 + 1);
    }

    private int markerX() {
        return iconColumnWidth() + PAD_LEFT + digitsFor(area.getLineCount() + lineNumberOffset) * fm().charWidth('0') + 6;
    }

    @Override
    public Dimension getPreferredSize() {
        digits = digitsFor(area.getLineCount() + lineNumberOffset);
        iconColumnShown = iconColumnVisible();
        int w = markerX() + (showFoldMarkers ? markerSize() + 4 : 0) + PAD_RIGHT;
        int h = Math.max(area.getHeight(), area.getPreferredSize().height);
        return new Dimension(w, h);
    }

    private void repaintRow(int row) {
        if (row >= 0) {
            int lh = area.getLineHeight();
            repaint(0, area.getInsets().top + row * lh, getWidth(), lh);
        }
    }

    private FoldModel.FoldRegion regionAtY(int y) {
        int line = lineAtY(y);
        return line < 0 ? null : area.getFoldModel().regionAt(line);
    }

    private int lineAtY(int y) {
        int lh = area.getLineHeight();
        int row = (y - area.getInsets().top) / lh;
        FoldModel folds = area.getFoldModel();
        if (row < 0 || row >= folds.visibleRowCount(area.getLineCount())) {
            return -1;
        }
        int line = folds.rowToLine(row);
        return line < area.getLineCount() ? line : -1;
    }

    private void onClick(MouseEvent e) {
        int line = lineAtY(e.getY());
        if (line < 0) {
            return;
        }
        FoldModel folds = area.getFoldModel();
        if (showFoldMarkers && e.getX() >= markerX() - 2 && folds.regionAt(line) != null) {
            folds.toggle(line);
            return;
        }
        boolean iconArea = e.getX() < iconColumnWidth();
        for (GutterClickListener l : List.copyOf(clickListeners)) {
            l.gutterClicked(line, iconArea, e);
        }
        if (iconArea) {
            return;
        }
        int start = area.lineStart(line);
        int nextVisible = folds.rowToLine(folds.lineToRow(line) + 1);
        int end = nextVisible < area.getLineCount() ? area.lineStart(nextVisible) : area.getDocument().getLength();
        area.requestFocusInWindow();
        area.setCaretPosition(end);
        area.moveCaretPosition(start);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Theme theme = area.getTheme();
        Rectangle clip = g.getClipBounds();
        if (clip == null) {
            clip = new Rectangle(0, 0, getWidth(), getHeight());
        }
        Graphics2D g2 = (Graphics2D) g;
        Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
        if (hints instanceof Map<?, ?> m) {
            g2.addRenderingHints(m);
        }
        g2.setColor(theme.gutterBackground());
        g2.fillRect(clip.x, clip.y, clip.width, clip.height);
        g2.setColor(theme.gutterBorder());
        g2.drawLine(getWidth() - 1, clip.y, getWidth() - 1, clip.y + clip.height);

        g2.setFont(area.getFont());
        FontMetrics fm = fm();
        int lh = fm.getHeight();
        Insets ins = area.getInsets();
        FoldModel folds = area.getFoldModel();
        int lineCount = area.getLineCount();
        int rows = folds.visibleRowCount(lineCount);
        int firstRow = Math.max(0, (clip.y - ins.top) / lh);
        int lastRow = Math.min(rows - 1, (clip.y + clip.height - ins.top) / lh);
        int caretLine = area.lineOf(area.getCaretPosition());
        int numbersRight = markerX() - 6;
        int ms = markerSize();
        int mx = markerX();
        Map<Integer, LineIconModel.LineIcon> lineIcons = icons.asMap();
        int iconSize = iconSize();
        for (int row = firstRow; row <= lastRow; row++) {
            int line = folds.rowToLine(row);
            if (line >= lineCount) {
                break;
            }
            int top = ins.top + row * lh;
            String num = Integer.toString(line + 1 + lineNumberOffset);
            boolean current = line == caretLine && !area.isPreviewMode();
            if (current) {
                g2.setColor(theme.currentLine());
                g2.fillRect(0, top, getWidth() - 1, lh);
            }
            g2.setColor(current ? theme.gutterCurrentLine() : theme.gutterForeground());
            g2.drawString(num, numbersRight - fm.stringWidth(num), top + fm.getAscent());
            LineIconModel.LineIcon li = lineIcons.isEmpty() ? null : lineIcons.get(line);
            if (li != null) {
                paintIcon(g2, li.icon(), ICON_PAD, top + (lh - iconSize) / 2, iconSize);
            }
            if (showFoldMarkers && folds.regionAt(line) != null) {
                g2.setColor(theme.foldMarker());
                paintFoldMarker(g2, mx, top + (lh - ms) / 2, ms, folds.isCollapsed(line));
            }
        }
    }

    /** Paints one fold marker in the current {@link FoldMarkerStyle} inside a size x size square. */
    private void paintFoldMarker(Graphics2D g, int x, int y, int size, boolean collapsed) {
        int cx = x + size / 2;
        int cy = y + size / 2;
        switch (foldMarkerStyle) {
            case BOX -> {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                g.drawRect(x, y, size - 1, size - 1);
                g.drawLine(x + 2, cy, x + size - 3, cy);
                if (collapsed) {
                    g.drawLine(cx, y + 2, cx, y + size - 3);
                }
            }
            case CHEVRON -> {
                Graphics2D cg = (Graphics2D) g.create();
                try {
                    cg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    cg.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    cg.setStroke(new java.awt.BasicStroke(Math.max(1.2f, size / 8f),
                            java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                    float half = size * 0.38f;
                    float depth = size * 0.22f;
                    java.awt.geom.Path2D.Float p = new java.awt.geom.Path2D.Float();
                    if (collapsed) {          // pointing right: >
                        p.moveTo(cx - depth, cy - half);
                        p.lineTo(cx + depth, cy);
                        p.lineTo(cx - depth, cy + half);
                    } else {                  // pointing down: v
                        p.moveTo(cx - half, cy - depth);
                        p.lineTo(cx, cy + depth);
                        p.lineTo(cx + half, cy - depth);
                    }
                    cg.draw(p);
                } finally {
                    cg.dispose();
                }
            }
            case TRIANGLE -> {
                Graphics2D tg = (Graphics2D) g.create();
                try {
                    tg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    float half = size * 0.40f;
                    float depth = size * 0.30f;
                    java.awt.geom.Path2D.Float p = new java.awt.geom.Path2D.Float();
                    if (collapsed) {          // pointing right
                        p.moveTo(cx - depth, cy - half);
                        p.lineTo(cx + depth + 1, cy);
                        p.lineTo(cx - depth, cy + half);
                    } else {                  // pointing down
                        p.moveTo(cx - half, cy - depth);
                        p.lineTo(cx + half, cy - depth);
                        p.lineTo(cx, cy + depth + 1);
                    }
                    p.closePath();
                    tg.fill(p);
                } finally {
                    tg.dispose();
                }
            }
            default -> throw new IllegalStateException("Unknown fold marker style");
        }
    }

    /** Paints an icon scaled (up or down) to fit a {@code size} x {@code size} square. */
    private void paintIcon(Graphics2D g, Icon icon, int x, int y, int size) {
        int w = icon.getIconWidth();
        int h = icon.getIconHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        Graphics2D ig = (Graphics2D) g.create();
        try {
            ig.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            ig.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            double scale = (double) size / Math.max(w, h);
            int dx = x + (int) Math.round((size - w * scale) / 2);
            int dy = y + (int) Math.round((size - h * scale) / 2);
            ig.translate(dx, dy);
            if (scale != 1.0) {
                ig.transform(AffineTransform.getScaleInstance(scale, scale));
            }
            icon.paintIcon(this, ig, 0, 0);
        } finally {
            ig.dispose();
        }
    }
}
