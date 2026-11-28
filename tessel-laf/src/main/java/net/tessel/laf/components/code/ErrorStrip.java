package net.tessel.laf.components.code;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;
import javax.swing.JComponent;
import javax.swing.ToolTipManager;
import javax.swing.event.CaretListener;
import javax.swing.event.ChangeListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;

/**
 * Overview ruler shown to the right of the editor: one mark per line that has problems in the
 * {@link ErrorStripModel}, coloured by its most severe marker, plus find matches and the caret
 * line, all scaled to the height of the whole file. A status square at the top shows the worst
 * severity in the file (green when there are none).
 *
 * <p>Hovering shows the messages under the mouse; clicking a mark jumps to its line, clicking
 * the status square jumps to the next problem of the worst severity, and clicking elsewhere
 * scrolls the editor to that part of the file. When the file fits on screen the marks line
 * up with the text rows. Folded lines are taken into account.</p>
 *
 * <p>Call {@link #dispose()} to remove its listeners.</p>
 */
public final class ErrorStrip extends JComponent {

    private static final long serialVersionUID = 1L;
    private static final int STRIP_WIDTH = 14;
    private static final int STATUS_SIZE = 10;
    private static final int MARK_HEIGHT = 3;
    private static final int HIT_SLOP = 3;
    private static final Color NO_PROBLEMS = new Color(0x59A869);

    private final CodeTextArea area;
    private final transient ErrorStripModel model;
    private final transient IntConsumer navigator;
    private transient Document document;
    private boolean cacheValid;
    private int[] markLines = new int[0];
    private int[] markYs = new int[0];
    private Color[] markColors = new Color[0];
    private final BitSet matchRows = new BitSet();
    private int lastCaretLine = -1;

    private final transient ChangeListener modelListener = e -> invalidateCache();
    private final transient ChangeListener foldListener = e -> invalidateCache();
    private final transient CaretListener caretListener = this::onCaretMoved;
    private final transient PropertyChangeListener areaListener = e -> {
        if ("document".equals(e.getPropertyName())) {
            attach((Document) e.getNewValue());
        }
        invalidateCache();
    };
    private final transient DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            structural(e);
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            structural(e);
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // nothing
        }
    };

    /**
     * Creates an error strip.
     *
     * @param area      the text area it summarises
     * @param model     the problem markers
     * @param navigator called with a zero-based line when the user clicks a marker
     */
    public ErrorStrip(CodeTextArea area, ErrorStripModel model, IntConsumer navigator) {
        this.area = Objects.requireNonNull(area);
        this.model = Objects.requireNonNull(model);
        this.navigator = Objects.requireNonNull(navigator);
        setOpaque(true);
        model.addChangeListener(modelListener);
        area.getFoldModel().addChangeListener(foldListener);
        area.addCaretListener(caretListener);
        for (String p : new String[] {"document", "searchMatches", "font", "background"}) {
            area.addPropertyChangeListener(p, areaListener);
        }
        attach(area.getDocument());
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                invalidateCache();
            }
        });
        ToolTipManager.sharedInstance().registerComponent(this);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                onClick(e);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                boolean hand = inStatus(e.getY()) || markAt(e.getY()) >= 0;
                setCursor(Cursor.getPredefinedCursor(hand ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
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
        model.install(doc);
    }

    /** Removes all listeners. */
    public void dispose() {
        model.removeChangeListener(modelListener);
        area.getFoldModel().removeChangeListener(foldListener);
        area.removeCaretListener(caretListener);
        for (String p : new String[] {"document", "searchMatches", "font", "background"}) {
            area.removePropertyChangeListener(p, areaListener);
        }
        ToolTipManager.sharedInstance().unregisterComponent(this);
        attach(null);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(STRIP_WIDTH, 0);
    }

    private void onCaretMoved(javax.swing.event.CaretEvent e) {
        int line = area.lineOf(e.getDot());
        if (line != lastCaretLine) {
            lastCaretLine = line;
            repaint();
        }
    }

    private void structural(DocumentEvent e) {
        if (e.getChange(e.getDocument().getDefaultRootElement()) != null) {
            invalidateCache();
        }
    }

    private void invalidateCache() {
        cacheValid = false;
        repaint();
    }

    // ------------------------------------------------------------------ geometry

    private int trackTop() {
        return STATUS_SIZE + 6;
    }

    private int trackHeight() {
        return Math.max(1, getHeight() - trackTop() - MARK_HEIGHT - 2);
    }

    private int rows() {
        return area.getFoldModel().visibleRowCount(area.getLineCount());
    }

    /** Pixels per visible row: the real line height when the file fits, else compressed. */
    private double pixelsPerRow() {
        return Math.min(area.getLineHeight(), (double) trackHeight() / Math.max(1, rows()));
    }

    /** Whether the whole file fits, so marks can line up with the text rows. */
    private boolean fits() {
        int lh = area.getLineHeight();
        return area.getInsets().top + (long) rows() * lh <= getHeight() - MARK_HEIGHT;
    }

    private int yForLine(int line) {
        int row = area.getFoldModel().lineToRow(Math.min(line, area.getLineCount() - 1));
        int lh = area.getLineHeight();
        if (fits()) {
            // aligned with the row; the first rows may be pushed below the status square
            return Math.max(trackTop(), area.getInsets().top + row * lh + (lh - MARK_HEIGHT) / 2);
        }
        double px = pixelsPerRow();
        return trackTop() + (int) (row * px + (px - MARK_HEIGHT) / 2);
    }

    private int rowForY(int y) {
        int row = fits()
                ? (y - area.getInsets().top) / Math.max(1, area.getLineHeight())
                : (int) ((y - trackTop()) / pixelsPerRow());
        return Math.max(0, Math.min(rows() - 1, row));
    }

    private boolean inStatus(int y) {
        return y < trackTop() - 2;
    }

    private void ensureCache() {
        if (cacheValid) {
            return;
        }
        Map<Integer, List<ErrorStripModel.Marker>> all = model.asMap();
        // paint order: least severe first so errors end up on top
        List<int[]> order = new ArrayList<>();
        List<Color> colors = new ArrayList<>();
        int lineCount = area.getLineCount();
        for (MarkerSeverity sev : MarkerSeverity.values()) {
            for (Map.Entry<Integer, List<ErrorStripModel.Marker>> e : all.entrySet()) {
                ErrorStripModel.Marker worst = worst(e.getValue());
                if (worst.severity() == sev && e.getKey() < lineCount && !area.getFoldModel().isHidden(e.getKey())) {
                    order.add(new int[] {e.getKey(), yForLine(e.getKey())});
                    colors.add(worst.effectiveColor());
                }
            }
        }
        markLines = new int[order.size()];
        markYs = new int[order.size()];
        markColors = colors.toArray(new Color[0]);
        for (int i = 0; i < markLines.length; i++) {
            markLines[i] = order.get(i)[0];
            markYs[i] = order.get(i)[1];
        }
        matchRows.clear();
        int[] starts = area.searchMatchStarts();
        int len = area.getDocument().getLength();
        int lastLine = -1;
        for (int s : starts) {
            int line = area.lineOf(Math.min(s, len));
            if (line != lastLine) {
                lastLine = line;
                matchRows.set(Math.max(0, yForLine(line)));
            }
        }
        cacheValid = true;
    }

    private static ErrorStripModel.Marker worst(List<ErrorStripModel.Marker> list) {
        ErrorStripModel.Marker w = list.get(0);
        for (ErrorStripModel.Marker m : list) {
            if (m.severity().compareTo(w.severity()) > 0) {
                w = m;
            }
        }
        return w;
    }

    /** Returns the index of the topmost-painted mark near {@code y}, or -1. */
    private int markAt(int y) {
        ensureCache();
        int best = -1;
        for (int i = 0; i < markYs.length; i++) {
            if (y >= markYs[i] - HIT_SLOP && y <= markYs[i] + MARK_HEIGHT + HIT_SLOP) {
                best = i; // later entries are more severe and painted on top
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ interaction

    private void onClick(MouseEvent e) {
        if (inStatus(e.getY())) {
            MarkerSeverity max = model.maxSeverity();
            if (max != null) {
                int caretLine = area.lineOf(area.getCaretPosition());
                int line = model.nextLine(caretLine, true, max);
                if (line >= 0) {
                    navigator.accept(line);
                }
            }
            return;
        }
        int idx = markAt(e.getY());
        if (idx >= 0) {
            navigator.accept(markLines[idx]);
            return;
        }
        int row = rowForY(e.getY());
        int lh = area.getLineHeight();
        Rectangle vis = area.getVisibleRect();
        int y = area.getInsets().top + row * lh - vis.height / 2;
        area.scrollRectToVisible(new Rectangle(vis.x, Math.max(0, y), vis.width, vis.height));
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        if (inStatus(e.getY())) {
            Map<MarkerSeverity, Integer> c = model.counts();
            int errors = c.get(MarkerSeverity.ERROR);
            int warnings = c.get(MarkerSeverity.WARNING);
            int infos = c.get(MarkerSeverity.INFO);
            if (errors + warnings + infos == 0) {
                return "No problems";
            }
            return plural(errors, "error") + ", " + plural(warnings, "warning") + ", " + plural(infos, "hint");
        }
        ensureCache();
        StringBuilder sb = new StringBuilder("<html>");
        int shown = 0;
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int i = markYs.length - 1; i >= 0 && shown < 10; i--) {
            if (e.getY() >= markYs[i] - HIT_SLOP && e.getY() <= markYs[i] + MARK_HEIGHT + HIT_SLOP
                    && seen.add(markLines[i])) {
                for (ErrorStripModel.Marker m : model.getMarkers(markLines[i])) {
                    if (shown > 0) {
                        sb.append("<br>");
                    }
                    sb.append("<b>").append(label(m.severity())).append("</b> line ")
                            .append(markLines[i] + 1).append(": ").append(escape(m.message()));
                    shown++;
                }
            }
        }
        return shown == 0 ? null : sb.append("</html>").toString();
    }

    private static String plural(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    private static String label(MarkerSeverity s) {
        return switch (s) {
            case ERROR -> "Error";
            case WARNING -> "Warning";
            case INFO -> "Hint";
        };
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ------------------------------------------------------------------ painting

    @Override
    protected void paintComponent(Graphics g) {
        ensureCache();
        Theme theme = area.getTheme();
        Rectangle clip = g.getClipBounds();
        if (clip == null) {
            clip = new Rectangle(0, 0, getWidth(), getHeight());
        }
        Graphics2D g2 = (Graphics2D) g;
        int w = getWidth();
        g2.setColor(theme.gutterBackground());
        g2.fillRect(clip.x, clip.y, clip.width, clip.height);
        g2.setColor(theme.gutterBorder());
        g2.drawLine(0, clip.y, 0, clip.y + clip.height);

        // status square
        MarkerSeverity max = model.maxSeverity();
        Graphics2D sq = (Graphics2D) g2.create();
        sq.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        sq.setColor(max == null ? NO_PROBLEMS : max.color());
        sq.fillRoundRect((w - STATUS_SIZE) / 2 + 1, 3, STATUS_SIZE, STATUS_SIZE, 3, 3);
        sq.dispose();

        // find matches: short ticks on the left half
        Color match = theme.darkMode() ? theme.searchMatch().brighter() : theme.searchMatch().darker();
        g2.setColor(match);
        for (int y = matchRows.nextSetBit(Math.max(0, clip.y - MARK_HEIGHT)); y >= 0 && y <= clip.y + clip.height;
             y = matchRows.nextSetBit(y + 1)) {
            g2.fillRect(2, y, w / 2 - 1, 2);
        }

        // caret line
        int caretY = yForLine(area.lineOf(area.getCaretPosition()));
        g2.setColor(theme.gutterCurrentLine());
        g2.fillRect(1, caretY + 1, w - 1, 1);

        // problem marks, least severe first
        for (int i = 0; i < markYs.length; i++) {
            int y = markYs[i];
            if (y + MARK_HEIGHT < clip.y || y > clip.y + clip.height) {
                continue;
            }
            g2.setColor(markColors[i]);
            g2.fillRect(2, y, w - 3, MARK_HEIGHT);
        }
    }
}
