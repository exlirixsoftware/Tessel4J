package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.Theme;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;

/**
 * Tooltip-like popup above the caret showing a call signature with the active parameter
 * highlighted, and "1/3" with Up/Down arrows when there are overloads. EDT only.
 */
final class SignatureHelpPopup {

    private final JComponent owner;
    private final View view = new View();
    private Popup popup;
    private SignatureHelp help;
    private int shownSignature;
    private int openParen = -1;

    private static final class View extends JComponent {
        private static final long serialVersionUID = 1L;
        private transient Theme theme;
        private Font font;
        private transient SignatureInformation sig;
        private int active;
        private String counter = "";

        @Override
        public Dimension getPreferredSize() {
            if (sig == null || font == null) {
                return new Dimension(10, 10);
            }
            FontMetrics fm = getFontMetrics(font.deriveFont(Font.BOLD));
            int w = fm.stringWidth(counter + sig.label()) + 16;
            return new Dimension(w, fm.getHeight() + 8);
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (sig == null || theme == null) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g;
            Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
            if (hints instanceof Map<?, ?> m) {
                g2.addRenderingHints(m);
            } else {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            }
            g2.setColor(theme.completionBackground());
            g2.fillRect(0, 0, getWidth(), getHeight());
            Font boldFont = font.deriveFont(Font.BOLD);
            FontMetrics fm = g2.getFontMetrics(font);
            int y = 4 + fm.getAscent();
            int x = 8;
            if (!counter.isEmpty()) {
                g2.setFont(font);
                g2.setColor(theme.completionDetail());
                g2.drawString(counter, x, y);
                x += fm.stringWidth(counter);
            }
            x = draw(g2, sig.name() + "(", x, y, font, theme.completionForeground());
            for (int i = 0; i < sig.parameters().size(); i++) {
                if (i > 0) {
                    x = draw(g2, ", ", x, y, font, theme.completionForeground());
                }
                boolean on = i == active || (sig.varargs() && i == sig.parameters().size() - 1 && active > i);
                x = draw(g2, sig.parameters().get(i).label(), x, y, on ? boldFont : font,
                        on ? theme.signatureActiveParameter() : theme.completionForeground());
            }
            x = draw(g2, ")", x, y, font, theme.completionForeground());
            if (sig.returnType() != null) {
                draw(g2, " : " + sig.returnType(), x, y, font, theme.completionDetail());
            }
        }

        private int draw(Graphics2D g2, String s, int x, int y, Font f, java.awt.Color c) {
            g2.setFont(f);
            g2.setColor(c);
            g2.drawString(s, x, y);
            return x + g2.getFontMetrics(f).stringWidth(s);
        }
    }

    SignatureHelpPopup(JComponent owner) {
        this.owner = owner;
    }

    boolean isVisible() {
        return popup != null;
    }

    SignatureHelp help() {
        return help;
    }

    int shownSignature() {
        return shownSignature;
    }

    /**
     * Shows signature help.
     *
     * @param h         the help
     * @param callParen offset of the call's '(' (keeps the user's overload choice while
     *                  typing in the same call)
     * @param caret     caret rectangle in owner coordinates
     * @param theme     colours
     * @param font      font
     */
    void show(SignatureHelp h, int callParen, Rectangle caret, Theme theme, Font font) {
        boolean sameCall = popup != null && callParen == openParen && help != null
                && help.signatures().size() == h.signatures().size();
        int chosen = sameCall ? shownSignature : h.activeSignature();
        help = h;
        openParen = callParen;
        shownSignature = Math.max(0, Math.min(chosen, h.signatures().size() - 1));
        if (sameCall && h.signatures().get(shownSignature).parameters().size() <= h.activeParameter()
                && !h.signatures().get(shownSignature).varargs()) {
            shownSignature = h.activeSignature();
        }
        view.theme = theme;
        view.font = font;
        render(caret);
    }

    /** Shows the next (+1) or previous (-1) overload. */
    void cycle(int delta, Rectangle caret) {
        if (help == null || help.signatures().size() < 2) {
            return;
        }
        shownSignature = Math.floorMod(shownSignature + delta, help.signatures().size());
        render(caret);
    }

    private void render(Rectangle caret) {
        if (!owner.isShowing() || caret == null || help == null || help.signatures().isEmpty()) {
            hide();
            return;
        }
        view.sig = help.signatures().get(shownSignature);
        view.active = help.activeParameter();
        int n = help.signatures().size();
        view.counter = n > 1 ? (shownSignature + 1) + "/" + n + "  ▲▼  " : "";
        view.setBorder(BorderFactory.createLineBorder(view.theme.completionBorder()));
        Dimension size = view.getPreferredSize();
        Point above = new Point(caret.x - 8, caret.y);
        SwingUtilities.convertPointToScreen(above, owner);
        int y = above.y - size.height - 2;
        Point below = new Point(caret.x - 8, caret.y + caret.height);
        SwingUtilities.convertPointToScreen(below, owner);
        GraphicsConfiguration gc = owner.getGraphicsConfiguration();
        int x = above.x;
        if (gc != null) {
            Rectangle screen = gc.getBounds();
            if (y < screen.y) {
                y = below.y + 2;
            }
            x = Math.max(screen.x, Math.min(x, screen.x + screen.width - size.width));
        }
        if (popup != null) {
            popup.hide();
        }
        view.setPreferredSize(null);
        popup = PopupFactory.getSharedInstance().getPopup(owner, view, x, y);
        popup.show();
    }

    void hide() {
        if (popup != null) {
            popup.hide();
            popup = null;
        }
        openParen = -1;
    }
}
