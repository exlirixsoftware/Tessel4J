package net.tessel.laf.components;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import net.tessel.laf.Palette;
import net.tessel.laf.Tessel;
import net.tessel.laf.ui.UIUtils;

/**
 * A {@link VirtualKeyboard} in a small window of its own. The window never takes the focus, so the text field
 * you are typing into keeps it; drag the window by the gaps between the keys, and close it with the key at the
 * bottom right.
 *
 * <pre>{@code
 * FloatingKeyboard keyboard = new FloatingKeyboard(frame);
 * keyboard.open(searchField);          // types into searchField, shown at the bottom of the frame
 * // or: keyboard.open(null);          // types into whichever text field has the focus
 * }</pre>
 */
public class FloatingKeyboard extends JWindow {

    private static final int SHADOW = 14;

    private final VirtualKeyboard keyboard;
    private final boolean translucent;
    private Point dragOffset;

    public FloatingKeyboard(Window owner) {
        this(owner, VirtualKeyboard.KeyLayout.forLocale(java.util.Locale.getDefault()));
    }

    public FloatingKeyboard(Window owner, VirtualKeyboard.KeyLayout layout) {
        super(owner);
        setFocusableWindowState(false);
        setAutoRequestFocus(false);
        boolean ok;
        try {
            setBackground(new Color(0, 0, 0, 0));
            ok = true;
        } catch (UnsupportedOperationException e) {
            ok = false; // no per-pixel transparency: the window is a plain rectangle
        }
        translucent = ok;

        keyboard = new VirtualKeyboard(layout);
        keyboard.setSurfaceVisible(false);
        keyboard.setCloseKeyVisible(true);
        keyboard.addKeyPressListener(key -> {
            if (key.getSpecial() == VirtualKeyboard.Special.CLOSE) setVisible(false);
        });

        Surface surface = new Surface();
        surface.add(keyboard, BorderLayout.CENTER);
        setContentPane(surface);

        MouseAdapter drag = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                dragOffset = null;
                if (e.getSource() == keyboard && keyboard.isOverKey(e.getPoint())) return;
                Point screen = e.getLocationOnScreen();
                dragOffset = new Point(screen.x - getX(), screen.y - getY());
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragOffset == null) return;
                Point screen = e.getLocationOnScreen();
                setLocation(screen.x - dragOffset.x, screen.y - dragOffset.y);
            }
        };
        surface.addMouseListener(drag);
        surface.addMouseMotionListener(drag);
        keyboard.addMouseListener(drag);
        keyboard.addMouseMotionListener(drag);
        pack();
    }

    public VirtualKeyboard getKeyboard() {
        return keyboard;
    }

    /**
     * Shows the keyboard at the bottom of the window it belongs to.
     *
     * @param target the text component to type into, or null to follow the keyboard focus
     */
    public void open(JTextComponent target) {
        keyboard.setTarget(target);
        Window reference = target != null ? SwingUtilities.getWindowAncestor(target) : getOwner();
        pack();
        positionAtBottom(reference != null ? reference : getOwner());
        setVisible(true);
    }

    /** Centers the keyboard horizontally near the bottom edge of {@code reference}, kept on its screen. */
    public void positionAtBottom(Window reference) {
        Dimension size = getPreferredSize();
        Rectangle bounds = reference != null ? reference.getBounds()
                : new Rectangle(java.awt.Toolkit.getDefaultToolkit().getScreenSize());
        int x = bounds.x + (bounds.width - size.width) / 2;
        int y = bounds.y + bounds.height - size.height - 16;
        GraphicsConfiguration gc = reference != null ? reference.getGraphicsConfiguration() : getGraphicsConfiguration();
        if (gc != null) {
            Rectangle screen = gc.getBounds();
            Insets in = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc);
            x = Math.max(screen.x, Math.min(x, screen.x + screen.width - size.width));
            y = Math.max(screen.y + in.top, Math.min(y, screen.y + screen.height - in.bottom - size.height));
        }
        setLocation(x, y);
    }

    /** The rounded, shadowed surface behind the keys. */
    private final class Surface extends JPanel {
        Surface() {
            super(new BorderLayout());
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(SHADOW, SHADOW, SHADOW, SHADOW));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Palette p = Tessel.palette();
            Graphics2D g2 = UIUtils.create(g);
            try {
                if (!translucent) {
                    g2.setColor(p.background);
                    g2.fillRect(0, 0, getWidth(), getHeight());
                }
                int x = SHADOW - 2;
                int y = SHADOW - 2;
                int w = getWidth() - 2 * (SHADOW - 2);
                int h = getHeight() - 2 * (SHADOW - 2);
                if (translucent) UIUtils.paintShadow(g2, x, y, w, h, 12, SHADOW - 4);
                g2.setColor(p.subtle);
                UIUtils.fillRound(g2, x, y, w, h, 12);
                g2.setColor(p.borderStrong);
                UIUtils.strokeRound(g2, x, y, w, h, 12, 1f);
            } finally {
                g2.dispose();
            }
        }
    }
}
