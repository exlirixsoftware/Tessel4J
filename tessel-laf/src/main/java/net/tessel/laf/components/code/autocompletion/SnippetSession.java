package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.CodeTextArea;
import net.tessel.laf.components.code.Theme;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Highlighter;
import javax.swing.text.JTextComponent;

/**
 * An active snippet in a text area: highlights the placeholders, selects the current one,
 * moves between them with {@link #next()} / {@link #previous()} (Tab / Shift+Tab), mirrors
 * edits into linked placeholders, and ends when the final position is passed, on
 * {@link #end()} (Enter / Esc) or when the user edits outside the current placeholder.
 * Navigation logic lives in the Swing-free {@link SnippetFields}. EDT only.
 */
public final class SnippetSession {

    private final CodeTextArea area;
    private final SnippetFields fields;
    private final Consumer<SnippetSession> onEnd;
    private final Consumer<SnippetFields.Range> onChoice;
    private final List<Object> highlights = new ArrayList<>();
    private boolean mirroring;
    private boolean ended;
    private final DocumentListener listener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            boolean inside = fields.inserted(e.getOffset(), e.getLength());
            afterEdit(inside);
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            boolean inside = fields.removed(e.getOffset(), e.getLength());
            afterEdit(inside);
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // attributes are irrelevant
        }
    };

    /**
     * Starts a session for a snippet that was just inserted at {@code base}.
     *
     * @param area     the text area
     * @param snippet  the parsed snippet as inserted
     * @param base     offset of the snippet's first character
     * @param onEnd    called once when the session ends
     * @param onChoice called when a choice placeholder becomes current (to offer its choices)
     */
    public SnippetSession(CodeTextArea area, SnippetParser.ParsedSnippet snippet, int base,
                          Consumer<SnippetSession> onEnd, Consumer<SnippetFields.Range> onChoice) {
        this.area = area;
        this.fields = new SnippetFields(snippet, base);
        this.onEnd = onEnd;
        this.onChoice = onChoice;
        area.getDocument().addDocumentListener(listener);
        if (!snippet.hasTabStops()) {
            selectCurrent();
            end();
            return;
        }
        selectCurrent();
        repaintHighlights();
    }

    /**
     * Returns whether the session is still running.
     *
     * @return {@code true} until it ended
     */
    public boolean isActive() {
        return !ended;
    }

    /**
     * Returns the navigation model.
     *
     * @return the fields
     */
    public SnippetFields fields() {
        return fields;
    }

    /** Moves to the next placeholder; ends the session after the final position. */
    public void next() {
        if (ended) {
            return;
        }
        if (!fields.next()) {
            end();
            return;
        }
        selectCurrent();
        repaintHighlights();
        if (fields.atEnd()) {
            end();
        }
    }

    /** Moves to the previous placeholder. */
    public void previous() {
        if (!ended && fields.previous()) {
            selectCurrent();
            repaintHighlights();
        }
    }

    /** Ends the session, leaving the caret where it is. */
    public void end() {
        if (ended) {
            return;
        }
        ended = true;
        area.getDocument().removeDocumentListener(listener);
        clearHighlights();
        onEnd.accept(this);
    }

    /** Ends the session and moves the caret to the final position ($0). */
    public void finish() {
        if (ended) {
            return;
        }
        while (fields.next()) {
            // advance to $0
        }
        SnippetFields.Range r = fields.primary();
        area.setCaretPosition(clamp(r.end()));
        end();
    }

    private int clamp(int offset) {
        return Math.max(0, Math.min(offset, area.getDocument().getLength()));
    }

    private void selectCurrent() {
        SnippetFields.Range r = fields.primary();
        area.select(clamp(r.start()), clamp(r.end()));
        if (r.index() != 0 && !r.choices().isEmpty()) {
            SwingUtilities.invokeLater(() -> {
                if (!ended) {
                    onChoice.accept(r);
                }
            });
        }
    }

    private void afterEdit(boolean insideCurrent) {
        if (ended) {
            return;
        }
        if (mirroring) {
            return;
        }
        if (!insideCurrent) {
            SwingUtilities.invokeLater(this::end);
            return;
        }
        SwingUtilities.invokeLater(() -> {
            mirror();
            repaintHighlights();
        });
    }

    /** Copies the current primary placeholder's text into its linked placeholders. */
    private void mirror() {
        if (ended || fields.mirrors().isEmpty()) {
            return;
        }
        SnippetFields.Range p = fields.primary();
        String value = text(p.start(), p.end());
        mirroring = true;
        try {
            List<SnippetFields.Range> mirrors = new ArrayList<>(fields.mirrors());
            mirrors.sort((a, b) -> Integer.compare(b.start(), a.start())); // back to front
            int caret = area.getCaretPosition();
            for (SnippetFields.Range m : mirrors) {
                String old = text(m.start(), m.end());
                if (old.equals(value)) {
                    continue;
                }
                int s = m.start();
                area.getDocument().remove(s, m.end() - s);
                area.getDocument().insertString(s, value, null);
                fields.setRange(m, s, s + value.length());
                if (s < caret) {
                    caret += value.length() - old.length();
                }
            }
            area.setCaretPosition(clamp(caret));
        } catch (BadLocationException e) {
            end();
        } finally {
            mirroring = false;
        }
    }

    private String text(int s, int e) {
        return area.textBetween(clamp(s), clamp(e));
    }

    private void clearHighlights() {
        Highlighter h = area.getHighlighter();
        for (Object tag : highlights) {
            h.removeHighlight(tag);
        }
        highlights.clear();
        area.repaint();
    }

    private void repaintHighlights() {
        clearHighlights();
        Theme theme = area.getTheme();
        Highlighter h = area.getHighlighter();
        int current = fields.currentIndex();
        for (SnippetFields.Range r : fields.all()) {
            if (r.index() == 0) {
                continue;
            }
            try {
                highlights.add(h.addHighlight(clamp(r.start()), clamp(r.end()),
                        new PlaceholderPainter(theme.snippetPlaceholder(),
                                r.index() == current ? theme.snippetPlaceholderActive() : null)));
            } catch (BadLocationException e) {
                // range outside the document after an edit
            }
        }
    }

    /** Draws a placeholder as an outlined box (filled when current); empty ones as a thin bar. */
    private static final class PlaceholderPainter implements Highlighter.HighlightPainter {
        private final Color border;
        private final Color fill;

        PlaceholderPainter(Color border, Color fill) {
            this.border = border;
            this.fill = fill;
        }

        @Override
        public void paint(Graphics g, int p0, int p1, Shape bounds, JTextComponent c) {
            try {
                Rectangle2D r0 = c.modelToView2D(p0);
                Rectangle2D r1 = c.modelToView2D(p1);
                if (r0 == null || r1 == null) {
                    return;
                }
                int x = (int) r0.getX();
                int y = (int) r0.getY();
                int h = (int) r0.getHeight();
                int w = r1.getY() == r0.getY() ? (int) Math.max(2, r1.getX() - r0.getX()) : 2;
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    if (fill != null) {
                        g2.setColor(fill);
                        g2.fillRect(x, y, w, h);
                    }
                    g2.setColor(border);
                    g2.drawRect(x - 1, y, w + 1, h - 1);
                } finally {
                    g2.dispose();
                }
            } catch (BadLocationException e) {
                // stale offsets during an edit
            }
        }
    }
}
