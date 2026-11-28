package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.Theme;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.IntConsumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;

/**
 * The completion list popup: up to {@value #MAX_ROWS} rows, a footer with the item count (or
 * "Loading…"), and an optional documentation panel on the right. Anchored below the caret,
 * flipped above it when there is no room, and re-anchored when the caret or window moves.
 * Nothing in it is focusable, so the editor keeps the keyboard focus. EDT only.
 */
final class CompletionPopup {

    static final int MAX_ROWS = 12;
    private static final int MIN_WIDTH = 260;
    private static final int MAX_WIDTH = 640;
    private static final int DOC_WIDTH = 340;

    private final JComponent owner;
    private final DefaultListModel<CompletionRanker.Ranked> model = new DefaultListModel<>();
    private final JList<CompletionRanker.Ranked> list = new JList<>(model);
    private final CompletionCellRenderer renderer = new CompletionCellRenderer();
    private final JScrollPane listScroll = new JScrollPane(list);
    private final JLabel footer = new JLabel(" ");
    private final JEditorPane doc = new JEditorPane("text/html", "");
    private final JScrollPane docScroll = new JScrollPane(doc);
    private final JPanel content = new JPanel(new BorderLayout());
    private Popup popup;
    private Rectangle shownBounds;
    private Rectangle anchor;
    private boolean docVisible;
    private boolean userChose;

    CompletionPopup(JComponent owner, IntConsumer onAccept, IntConsumer onSelection) {
        this.owner = owner;
        list.setCellRenderer(renderer);
        list.setFocusable(false);
        list.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        listScroll.setFocusable(false);
        listScroll.getVerticalScrollBar().setFocusable(false);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        listScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        doc.setEditable(false);
        doc.setFocusable(false);
        docScroll.setFocusable(false);
        footer.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        JPanel left = new JPanel(new BorderLayout());
        left.add(listScroll, BorderLayout.CENTER);
        left.add(footer, BorderLayout.SOUTH);
        content.add(left, BorderLayout.CENTER);
        content.add(docScroll, BorderLayout.EAST);
        content.setFocusable(false);
        docScroll.setVisible(false);
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onSelection.accept(list.getSelectedIndex());
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                userChose = true;
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (i >= 0 && e.getClickCount() >= 2) {
                    onAccept.accept(i);
                }
            }
        });
    }

    /** The popup's content, for checking whether a component belongs to it. */
    JComponent content() {
        return content;
    }

    boolean isVisible() {
        return popup != null;
    }

    int size() {
        return model.size();
    }

    /** Whether the user moved the selection (keys or mouse) since the popup opened or the prefix changed. */
    boolean userChose() {
        return userChose;
    }

    void clearUserChoice() {
        userChose = false;
    }

    int selectedIndex() {
        return list.getSelectedIndex();
    }

    CompletionRanker.Ranked selected() {
        int i = list.getSelectedIndex();
        return i >= 0 && i < model.size() ? model.get(i) : null;
    }

    CompletionRanker.Ranked itemAt(int i) {
        return i >= 0 && i < model.size() ? model.get(i) : null;
    }

    List<CompletionRanker.Ranked> items() {
        return java.util.Collections.list(model.elements());
    }

    /**
     * Shows or updates the popup.
     *
     * @param items    ranked items (may be empty while loading)
     * @param loading  whether providers are still pending
     * @param caret    caret rectangle in owner coordinates
     * @param theme    colours
     * @param font     list font
     * @param keepSelectionLabel label to keep selected if still present, or {@code null}
     */
    void show(List<CompletionRanker.Ranked> items, boolean loading, Rectangle caret, Theme theme, Font font,
              String keepSelectionLabel) {
        renderer.configure(theme, font);
        model.clear();
        int keep = 0;
        int maxW = MIN_WIDTH;
        for (int i = 0; i < items.size(); i++) {
            CompletionRanker.Ranked r = items.get(i);
            model.addElement(r);
            if (r.item().label().equals(keepSelectionLabel)) {
                keep = i;
            }
            if (i < 400) {
                maxW = Math.max(maxW, renderer.widthOf(r));
            }
        }
        int width = Math.min(MAX_WIDTH, maxW + 18);
        int rowH = renderer.rowHeight();
        list.setFixedCellHeight(rowH);
        list.setFixedCellWidth(width);
        list.setBackground(theme.completionBackground());
        list.setVisibleRowCount(Math.max(1, Math.min(MAX_ROWS, items.size())));
        listScroll.getViewport().setBackground(theme.completionBackground());
        if (!items.isEmpty()) {
            list.setSelectedIndex(keep);
            list.ensureIndexIsVisible(keep);
        }
        footer.setText(loading ? "Loading…" + (items.isEmpty() ? "" : "  " + items.size() + " items")
                : items.size() + (items.size() == 1 ? " item" : " items"));
        footer.setFont(font.deriveFont(Math.max(10f, font.getSize2D() - 2)));
        footer.setForeground(theme.completionDetail());
        footer.setOpaque(true);
        footer.setBackground(theme.completionBackground());
        int rows = Math.max(1, Math.min(MAX_ROWS, items.size()));
        listScroll.setPreferredSize(new Dimension(width + (items.size() > MAX_ROWS ? 14 : 2), rows * rowH + 2));
        doc.setBackground(theme.completionBackground());
        docScroll.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, theme.completionBorder()));
        docScroll.setPreferredSize(new Dimension(DOC_WIDTH, rows * rowH + footer.getPreferredSize().height));
        content.setBorder(BorderFactory.createLineBorder(theme.completionBorder()));
        content.setBackground(theme.completionBackground());
        anchor = caret;
        relayout();
    }

    /** Sets the documentation HTML, or hides the panel for {@code null}. */
    void setDocumentation(String html, Theme theme) {
        boolean show = html != null && !html.isBlank();
        if (show) {
            String color = String.format("#%06x", theme.completionForeground().getRGB() & 0xFFFFFF);
            doc.setText(html.replaceFirst("<body>", "<body style='font-family:sans-serif;font-size:11pt;color:"
                    + color + ";margin:6px'>"));
            doc.setCaretPosition(0);
        }
        if (show != docVisible) {
            docVisible = show;
            docScroll.setVisible(show);
            relayout();
        } else if (show) {
            content.repaint();
        }
    }

    void move(int delta) {
        if (model.isEmpty()) {
            return;
        }
        int i = list.getSelectedIndex();
        int n = model.size();
        int next;
        if (delta == Integer.MIN_VALUE) {
            next = 0;
        } else if (delta == Integer.MAX_VALUE) {
            next = n - 1;
        } else if (Math.abs(delta) == 1) {
            next = Math.floorMod(i + delta, n); // wrap around with the arrow keys
        } else {
            next = Math.max(0, Math.min(n - 1, i + delta));
        }
        list.setSelectedIndex(next);
        list.ensureIndexIsVisible(next);
        userChose = true;
    }

    /** Follows the caret (after typing, scrolling or moving the window). */
    void reanchor(Rectangle caret) {
        if (popup != null && caret != null) {
            anchor = caret;
            relayout();
        }
    }

    void hide() {
        if (popup != null) {
            popup.hide();
            popup = null;
        }
        shownBounds = null;
        userChose = false;
        docVisible = false;
        docScroll.setVisible(false);
    }

    private void relayout() {
        if (anchor == null || !owner.isShowing()) {
            hide();
            return;
        }
        content.invalidate();
        Dimension size = content.getPreferredSize();
        Point below = new Point(anchor.x - CompletionCellRenderer.PAD - CompletionCellRenderer.ICON_SIZE
                - CompletionCellRenderer.PAD, anchor.y + anchor.height);
        SwingUtilities.convertPointToScreen(below, owner);
        Point above = new Point(0, anchor.y);
        SwingUtilities.convertPointToScreen(above, owner);
        int x = below.x;
        int y = below.y;
        GraphicsConfiguration gc = owner.getGraphicsConfiguration();
        if (gc != null) {
            Rectangle screen = gc.getBounds();
            if (y + size.height > screen.y + screen.height) {
                y = Math.max(screen.y, above.y - size.height);
            }
            x = Math.max(screen.x, Math.min(x, screen.x + screen.width - size.width));
        }
        Rectangle bounds = new Rectangle(x, y, size.width, size.height);
        if (popup != null && bounds.equals(shownBounds)) {
            content.revalidate();
            content.repaint();
            return;
        }
        if (popup != null) {
            popup.hide(); // the content component can only live in one popup at a time
        }
        popup = PopupFactory.getSharedInstance().getPopup(owner, content, x, y);
        popup.show();
        shownBounds = bounds;
    }
}
