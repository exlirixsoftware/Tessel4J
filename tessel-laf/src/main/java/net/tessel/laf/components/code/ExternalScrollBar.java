package net.tessel.laf.components.code;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;

/**
 * The editor's vertical scrollbar, placed outside its {@link JScrollPane} so that it can sit to
 * the right of the minimap.
 *
 * <p>It shares the scroll pane's own vertical scrollbar model, so both always show the same
 * position and either one scrolls the view. The scroll pane's own bar stays "visible" but is
 * given zero width: that keeps the scroll pane's mouse-wheel handling scrolling vertically. This
 * bar is shown exactly when the scroll pane would show its own bar, and its arrow, track and
 * wheel steps follow the text area's line height and page size.</p>
 */
final class ExternalScrollBar extends JScrollBar {

    private static final long serialVersionUID = 1L;

    private final JScrollPane scrollPane;
    private final CodeTextArea area;
    private final transient JScrollBar inner;
    private final transient ComponentListener innerVisibility = new ComponentAdapter() {
        @Override
        public void componentShown(ComponentEvent e) {
            setVisible(true);
        }

        @Override
        public void componentHidden(ComponentEvent e) {
            setVisible(false);
        }
    };
    private final transient MouseWheelListener wheel = this::onWheel;

    ExternalScrollBar(JScrollPane scrollPane, CodeTextArea area) {
        super(SwingConstants.VERTICAL);
        this.scrollPane = scrollPane;
        this.area = area;
        this.inner = scrollPane.getVerticalScrollBar();
        setModel(inner.getModel());
        inner.setPreferredSize(new Dimension(0, 0));
        inner.setFocusable(false);
        inner.addComponentListener(innerVisibility);
        addMouseWheelListener(wheel);
        setVisible(inner.isVisible());
    }

    @Override
    public int getUnitIncrement(int direction) {
        Rectangle vis = scrollPane.getViewport().getViewRect();
        return area.getScrollableUnitIncrement(vis, SwingConstants.VERTICAL, direction);
    }

    @Override
    public int getBlockIncrement(int direction) {
        Rectangle vis = scrollPane.getViewport().getViewRect();
        return area.getScrollableBlockIncrement(vis, SwingConstants.VERTICAL, direction);
    }

    private void onWheel(MouseWheelEvent e) {
        int delta = e.getScrollType() == MouseWheelEvent.WHEEL_UNIT_SCROLL
                ? e.getUnitsToScroll() * getUnitIncrement(e.getWheelRotation())
                : e.getWheelRotation() * getBlockIncrement(e.getWheelRotation());
        int max = getMaximum() - getVisibleAmount();
        setValue(Math.max(getMinimum(), Math.min(max, getValue() + delta)));
    }

    /** Detaches from the scroll pane's own scrollbar. */
    void dispose() {
        inner.removeComponentListener(innerVisibility);
        removeMouseWheelListener(wheel);
    }
}
