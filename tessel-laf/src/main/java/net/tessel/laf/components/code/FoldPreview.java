package net.tessel.laf.components.code;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.BadLocationException;

/**
 * Hover preview of a collapsed fold: a popup with a read-only {@link CodeTextArea} and a
 * {@link LineNumberGutter} showing the hidden lines with their real line numbers, syntax
 * colours, font, tab size and theme.
 *
 * <p>One preview editor is created lazily per text area and reused for every hover, so showing
 * a preview only replaces its text. At most {@value #MAX_LINES} lines are shown; longer folds
 * end with a "… N more lines" note. Highlighting continues the lexer state of the real
 * document, so a preview that starts inside a block comment or text block is coloured
 * correctly.</p>
 */
final class FoldPreview {

    /** Maximum number of hidden lines shown in the popup. */
    static final int MAX_LINES = 30;
    private static final int SHOW_DELAY_MS = 350;

    private final CodeTextArea owner;
    private final Timer showTimer;
    private CodeTextArea previewArea;
    private LineNumberGutter previewGutter;
    private JPanel panel;
    private JLabel more;
    private Popup popup;
    private int pendingLine = -1;
    private int shownLine = -1;

    FoldPreview(CodeTextArea owner) {
        this.owner = owner;
        showTimer = new Timer(SHOW_DELAY_MS, e -> show(pendingLine));
        showTimer.setRepeats(false);
    }

    /**
     * Called when the mouse enters (line &gt;= 0) or leaves (-1) a fold placeholder; the
     * preview appears after a short delay.
     */
    void hoverChanged(int line) {
        if (line >= 0 && line == shownLine && popup != null) {
            return;
        }
        hide();
        pendingLine = line;
        if (line >= 0) {
            showTimer.restart();
        }
    }

    /** Hides the popup and cancels a pending one. */
    void hide() {
        showTimer.stop();
        if (popup != null) {
            popup.hide();
            popup = null;
        }
        shownLine = -1;
    }

    /** Returns whether a preview is currently on screen. */
    boolean isShowing() {
        return popup != null;
    }

    /** Returns the preview editor (created on first use), for tests. */
    CodeTextArea previewArea() {
        return previewArea;
    }

    void dispose() {
        hide();
        if (previewArea != null) {
            previewGutter.dispose();
            previewArea.dispose();
            previewArea = null;
        }
    }

    private void ensureComponents() {
        if (previewArea != null) {
            return;
        }
        previewArea = new CodeTextArea(owner.getSyntaxHighlighter().getLexer());
        previewArea.setPreviewMode(true);
        previewGutter = new LineNumberGutter(previewArea);
        previewGutter.setShowFoldMarkers(false);
        more = new JLabel();
        more.setBorder(BorderFactory.createEmptyBorder(1, 8, 2, 8));
        panel = new JPanel(new BorderLayout());
        panel.add(previewGutter, BorderLayout.WEST);
        panel.add(previewArea, BorderLayout.CENTER);
        panel.add(more, BorderLayout.SOUTH);
    }

    /** Builds and shows the preview for the fold starting at {@code line}. */
    void show(int line) {
        FoldModel folds = owner.getFoldModel();
        if (line < 0 || !owner.isShowing() || !folds.isCollapsed(line)) {
            return;
        }
        int first = line + 1;
        int last = folds.collapsedEndLine(line);
        if (last < first) {
            return;
        }
        int shownLast = Math.min(last, first + MAX_LINES - 1);
        ensureComponents();

        Theme theme = owner.getTheme();
        previewArea.setTheme(theme);
        previewArea.setFont(owner.getFont());
        previewArea.setTabSize(owner.getTabSize());
        previewArea.setShowWhitespace(owner.isShowWhitespace());
        SyntaxHighlighter sh = owner.getSyntaxHighlighter();
        if (previewArea.getSyntaxHighlighter().getLexer() != sh.getLexer()) {
            previewArea.setLexer(sh.getLexer());
        }
        previewArea.getSyntaxHighlighter().setInitialState(sh.getStartState(first));
        previewArea.setTextWithoutUndo(owner.textBetween(owner.lineStart(first), owner.lineEnd(shownLast)));
        previewGutter.setLineNumberOffset(first);

        int hiddenMore = last - shownLast;
        more.setVisible(hiddenMore > 0);
        more.setText("… " + hiddenMore + (hiddenMore == 1 ? " more line" : " more lines"));
        more.setForeground(theme.gutterForeground());
        more.setOpaque(true);
        more.setBackground(theme.gutterBackground());
        panel.setBorder(BorderFactory.createLineBorder(theme.foldMarker()));
        panel.setBackground(theme.background());

        Rectangle visible = owner.getVisibleRect();
        int gutterWidth = previewGutter.getPreferredSize().width;
        panel.setPreferredSize(null); // measure afresh: the panel is reused between previews
        Dimension pref = panel.getPreferredSize();
        pref.width = Math.min(pref.width, Math.max(200, visible.width + gutterWidth));
        panel.setPreferredSize(pref);

        Point at = location(line, gutterWidth, pref);
        if (at == null) {
            return;
        }
        popup = PopupFactory.getSharedInstance().getPopup(owner, panel, at.x, at.y);
        popup.show();
        shownLine = line;
    }

    /**
     * Screen position: directly below the fold's first line, shifted left by the preview's
     * gutter width so the text columns line up with the editor; moved above the line when
     * there is no room below.
     */
    private Point location(int line, int gutterWidth, Dimension size) {
        Rectangle2D r;
        try {
            r = owner.modelToView2D(owner.lineStart(line));
        } catch (BadLocationException e) {
            return null;
        }
        if (r == null) {
            return null;
        }
        Point p = new Point(owner.getVisibleRect().x, (int) r.getMaxY());
        SwingUtilities.convertPointToScreen(p, owner);
        p.x -= gutterWidth + 1;
        GraphicsConfiguration gc = owner.getGraphicsConfiguration();
        if (gc != null) {
            Rectangle screen = gc.getBounds();
            if (p.y + size.height > screen.y + screen.height) {
                Point top = new Point(0, (int) r.getY());
                SwingUtilities.convertPointToScreen(top, owner);
                p.y = Math.max(screen.y, top.y - size.height);
            }
            p.x = Math.max(screen.x, Math.min(p.x, screen.x + screen.width - size.width));
        }
        return p;
    }
}
