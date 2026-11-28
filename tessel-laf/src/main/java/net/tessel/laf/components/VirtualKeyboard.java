package net.tessel.laf.components;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleRole;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.JTextComponent;
import net.tessel.laf.Fonts;
import net.tessel.laf.Palette;
import net.tessel.laf.Tessel;
import net.tessel.laf.ui.UIUtils;

/**
 * An on-screen keyboard for touch screens and kiosks. It types into a {@code JTextComponent}: either the one
 * that has the keyboard focus (the default), or a fixed one set with {@link #setTarget(JTextComponent)}. The
 * keys never take the focus away from the text field, so the caret keeps blinking while you tap.
 *
 * <pre>{@code
 * VirtualKeyboard keyboard = new VirtualKeyboard();
 * panel.add(keyboard, BorderLayout.SOUTH);                 // types into whichever text field is focused
 *
 * keyboard.setKeyLayout(VirtualKeyboard.KeyLayout.NUMPAD); // QWERTY, QWERTZ, AZERTY or NUMPAD
 * keyboard.setTarget(amountField);                         // or always into one field
 * }</pre>
 *
 * <ul>
 *   <li><b>Shift</b> capitalizes the next letter; tap it twice for caps lock.</li>
 *   <li><b>&amp;123</b> switches to digits and symbols; the key above it there shows a second page of symbols.</li>
 *   <li>Hold a letter or symbol for accented variants (a: à á â ä ...), drag to one and release.</li>
 *   <li>Backspace and the arrow keys repeat while held.</li>
 *   <li>Enter accepts a {@code JTextField} (fires its action) and inserts a line break in multi-line text.</li>
 * </ul>
 *
 * Applications that do not type into a text component can listen with
 * {@link #addKeyPressListener(KeyPressListener)}. {@link FloatingKeyboard} shows the keyboard in a window of its
 * own that never takes the focus.
 */
public class VirtualKeyboard extends JComponent {

    /** The arrangement of the letter keys. */
    public enum KeyLayout {
        QWERTY, QWERTZ, AZERTY,
        /** Digits, a decimal point, minus, arrows and enter. */
        NUMPAD;

        /** QWERTZ for German, AZERTY for French, NUMPAD never, QWERTY otherwise. */
        public static KeyLayout forLocale(Locale locale) {
            String language = locale == null ? "" : locale.getLanguage();
            if (language.equals("de")) return QWERTZ;
            if (language.equals("fr")) return AZERTY;
            return QWERTY;
        }
    }

    /** Keys that do something other than type a character. */
    public enum Special { BACKSPACE, ENTER, SPACE, SHIFT, SYMBOLS, LEFT, RIGHT, CLOSE }

    /** A key press, as reported to {@link KeyPressListener}. */
    public static final class KeyPress {
        private final Special special;
        private final String text;

        KeyPress(Special special, String text) {
            this.special = special;
            this.text = text;
        }

        /** The special key, or null when the key types {@link #getText() text}. */
        public Special getSpecial() {
            return special;
        }

        /** The typed character (or a single space for the space bar), or null for the other special keys. */
        public String getText() {
            return text;
        }
    }

    public interface KeyPressListener {
        /** Called for every key that types a character or does something; shift and &amp;123 are not reported. */
        void keyPressed(KeyPress key);
    }

    private enum Shift { OFF, ONCE, LOCKED }

    private static final float HEIGHT_TO_FONT = 0.40f;
    private static final int LONG_PRESS_DELAY = 450;
    private static final int REPEAT_DELAY = 450;
    private static final int REPEAT_INTERVAL = 55;
    private static final int DOUBLE_TAP = 400;
    private static final float GAP = 6f;
    private static final int PADDING = 10;

    private static final Map<String, String> ALTERNATES = new HashMap<>();

    static {
        alt("a", "àáâäãåæā");
        alt("c", "çćč");
        alt("d", "ð");
        alt("e", "èéêëēę€");
        alt("i", "ìíîïī");
        alt("l", "ł");
        alt("n", "ñń");
        alt("o", "òóôöõøœō");
        alt("s", "ßśš");
        alt("t", "þ");
        alt("u", "ùúûüū");
        alt("y", "ýÿ");
        alt("z", "źżž");
        alt("0", "°");
        alt(".", ",…:;!?");
        alt(",", ";");
        alt("?", "¿");
        alt("!", "¡");
        alt("-", "–—•");
        alt("'", "‘’‚");
        alt("\"", "“”„«»");
        alt("$", "€£¥¢");
        alt("%", "‰");
        alt("&", "§");
        alt("=", "≈≠≤≥");
        alt("+", "±");
        alt("/", "÷");
        alt("*", "×");
    }

    private static void alt(String base, String variants) {
        ALTERNATES.put(base, variants);
    }

    /** A key of the current page. */
    private static final class Key {
        final Special special;
        final String text;
        final String label;
        final double weight;
        final boolean spacer;
        float x;
        float y;
        float w;
        float h;

        Key(Special special, String text, String label, double weight, boolean spacer) {
            this.special = special;
            this.text = text;
            this.label = label;
            this.weight = weight;
            this.spacer = spacer;
        }

        boolean contains(float px, float py) {
            return !spacer && px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private final List<KeyPressListener> listeners = new CopyOnWriteArrayList<>();
    private List<List<Key>> rows = new ArrayList<>();
    private KeyLayout keyLayout = KeyLayout.forLocale(Locale.getDefault());
    private boolean numberRow = true;
    private boolean closeKey;
    private boolean surfaceVisible = true;
    private int keyHeight = 50;
    private Shift shift = Shift.OFF;
    private boolean symbols;
    private boolean moreSymbols;
    private long lastShiftPress;

    private JTextComponent fixedTarget;
    private JTextComponent focusTarget;
    private boolean followFocus = true;

    private Key hoverKey;
    private Key pressedKey;
    private Point mouse;
    private boolean layoutDirty = true;
    private int laidOutWidth = -1;
    private int laidOutHeight = -1;

    // Accented variants: shown above the pressed key while it is held.
    private List<String> overlayItems;
    private Rectangle2D overlayBounds;
    private int overlayIndex;

    private final Timer longPress = new Timer(LONG_PRESS_DELAY, e -> openOverlay());
    private final Timer repeat = new Timer(REPEAT_INTERVAL, e -> repeatKey());

    private final PropertyChangeListener focusListener = e -> {
        if (e.getNewValue() instanceof JTextComponent) trackFocus((JTextComponent) e.getNewValue());
    };

    public VirtualKeyboard() {
        this(KeyLayout.forLocale(Locale.getDefault()));
    }

    public VirtualKeyboard(KeyLayout layout) {
        this.keyLayout = layout == null ? KeyLayout.QWERTY : layout;
        setOpaque(false);
        setFocusable(false);
        setRequestFocusEnabled(false);
        longPress.setRepeats(false);
        repeat.setInitialDelay(REPEAT_DELAY);

        MouseAdapter mouseHandler = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                onPress(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                onRelease(e);
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                onDrag(e);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                setMouse(e.getPoint());
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (pressedKey == null) setMouse(null);
            }
        };
        addMouseListener(mouseHandler);
        addMouseMotionListener(mouseHandler);
        rebuild();
    }

    @Override
    public AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override
                public AccessibleRole getAccessibleRole() {
                    return AccessibleRole.PANEL;
                }
            };
            accessibleContext.setAccessibleName("Virtual keyboard");
        }
        return accessibleContext;
    }

    // ------------------------------------------------------------------ API

    public KeyLayout getKeyLayout() {
        return keyLayout;
    }

    /** Changes the key arrangement and goes back to the letters page. */
    public void setKeyLayout(KeyLayout layout) {
        if (layout == null || layout == keyLayout) return;
        KeyLayout old = keyLayout;
        keyLayout = layout;
        symbols = false;
        moreSymbols = false;
        shift = Shift.OFF;
        rebuild();
        revalidate();
        firePropertyChange("keyLayout", old, layout);
    }

    public boolean isNumberRowVisible() {
        return numberRow;
    }

    /** Shows the row of digits above the letters (the default). Has no effect on {@link KeyLayout#NUMPAD}. */
    public void setNumberRowVisible(boolean visible) {
        if (numberRow == visible) return;
        numberRow = visible;
        rebuild();
        revalidate();
    }

    public boolean isCloseKeyVisible() {
        return closeKey;
    }

    /** Shows a key that reports {@link Special#CLOSE}; {@link FloatingKeyboard} uses it to hide itself. */
    public void setCloseKeyVisible(boolean visible) {
        if (closeKey == visible) return;
        closeKey = visible;
        rebuild();
    }

    public int getKeyHeight() {
        return keyHeight;
    }

    /** The preferred height of one key in pixels (default 50). */
    public void setKeyHeight(int height) {
        keyHeight = Math.max(24, height);
        revalidate();
        repaint();
    }

    public boolean isSurfaceVisible() {
        return surfaceVisible;
    }

    /** Paints the rounded panel behind the keys (the default); turn it off to put the keys on your own surface. */
    public void setSurfaceVisible(boolean visible) {
        surfaceVisible = visible;
        repaint();
    }

    /** The text component that receives the keys: the fixed target, else the last focused one; may be null. */
    public JTextComponent getTarget() {
        return fixedTarget != null ? fixedTarget : focusTarget;
    }

    /** Always types into {@code target}. Pass null to follow the keyboard focus again. */
    public void setTarget(JTextComponent target) {
        JTextComponent old = getTarget();
        fixedTarget = target;
        firePropertyChange("target", old, getTarget());
    }

    public boolean isFollowFocus() {
        return followFocus;
    }

    /** When true (the default) and no fixed target is set, the keys go to the text component that has the focus. */
    public void setFollowFocus(boolean follow) {
        followFocus = follow;
        if (follow && isDisplayable()) {
            java.awt.Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getPermanentFocusOwner();
            if (owner instanceof JTextComponent) trackFocus((JTextComponent) owner);
        }
    }

    /** Back to the letters page with shift off. */
    public void reset() {
        symbols = false;
        moreSymbols = false;
        shift = Shift.OFF;
        rebuild();
    }

    public void addKeyPressListener(KeyPressListener listener) {
        listeners.add(listener);
    }

    public void removeKeyPressListener(KeyPressListener listener) {
        listeners.remove(listener);
    }

    /** True when {@code p} (component coordinates) is over a key rather than the gaps and the border. */
    public boolean isOverKey(Point p) {
        return keyAt(p) != null;
    }

    // ------------------------------------------------------------------ focus tracking

    @Override
    public void addNotify() {
        super.addNotify();
        KeyboardFocusManager manager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        manager.addPropertyChangeListener("permanentFocusOwner", focusListener);
        if (manager.getPermanentFocusOwner() instanceof JTextComponent) {
            trackFocus((JTextComponent) manager.getPermanentFocusOwner());
        }
    }

    @Override
    public void removeNotify() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("permanentFocusOwner", focusListener);
        stopTimers();
        super.removeNotify();
    }

    private void trackFocus(JTextComponent c) {
        if (!followFocus || SwingUtilities.isDescendingFrom(c, this)) return;
        // The keyboard may sit in its own window: text of that window is not what the user is typing into.
        if (SwingUtilities.getWindowAncestor(c) == SwingUtilities.getWindowAncestor(this)
                && SwingUtilities.getWindowAncestor(this) instanceof FloatingKeyboard) {
            return;
        }
        JTextComponent old = getTarget();
        focusTarget = c;
        if (fixedTarget == null) firePropertyChange("target", old, c);
    }

    // ------------------------------------------------------------------ layouts

    private void rebuild() {
        rows = keyLayout == KeyLayout.NUMPAD ? numpad() : symbols ? symbolRows() : letterRows();
        layoutDirty = true;
        if (mouse != null) hoverKey = keyAt(mouse);
        repaint();
    }

    private static Key text(String t, double weight, boolean upper) {
        String value = upper ? t.toUpperCase(Locale.ROOT) : t;
        return new Key(null, value, value, weight, false);
    }

    private static Key spacer(double weight) {
        return new Key(null, null, null, weight, true);
    }

    private static Key special(Special s, String label, double weight) {
        return new Key(s, null, label, weight, false);
    }

    private void addChars(List<Key> row, String chars, boolean upper) {
        for (int i = 0; i < chars.length(); i++) row.add(text(chars.substring(i, i + 1), 1, upper));
    }

    private List<List<Key>> letterRows() {
        boolean upper = shift != Shift.OFF;
        String[] r = rowsOf(keyLayout);
        List<List<Key>> out = new ArrayList<>();

        if (numberRow) {
            List<Key> row = new ArrayList<>();
            addChars(row, upper ? r[4] : r[3], false);
            row.add(special(Special.BACKSPACE, null, 1.5));
            out.add(row);
        }
        List<Key> top = new ArrayList<>();
        if (numberRow) top.add(spacer(0.75));
        addChars(top, r[0], upper);
        if (numberRow) top.add(spacer(0.75));
        else top.add(special(Special.BACKSPACE, null, 1.5));
        out.add(top);

        List<Key> home = new ArrayList<>();
        addChars(home, r[1], upper);
        home.add(special(Special.ENTER, null, 11.5 - r[1].length()));
        out.add(home);

        List<Key> bottom = new ArrayList<>();
        bottom.add(special(Special.SHIFT, null, 1.5));
        addChars(bottom, r[2], upper);
        addChars(bottom, upper ? r[6] : r[5], false);
        out.add(bottom);

        out.add(bottomRow("&123"));
        return out;
    }

    /** {top, home, bottom letters, digits, shifted digits, punctuation, shifted punctuation} */
    private static String[] rowsOf(KeyLayout layout) {
        switch (layout) {
            case QWERTZ:
                return new String[]{"qwertzuiop", "asdfghjkl", "yxcvbnm", "1234567890", "!\"§$%&/()=", ",.-", ";:_"};
            case AZERTY:
                return new String[]{"azertyuiop", "qsdfghjklm", "wxcvbn", "&é\"'(-è_çà", "1234567890", ",;:!", "?.:/"};
            default:
                return new String[]{"qwertyuiop", "asdfghjkl", "zxcvbnm", "1234567890", "!@#$%^&*()", ",.?", ";:!"};
        }
    }

    private List<List<Key>> symbolRows() {
        String[] page = moreSymbols
                ? new String[]{"€£¥¢©®°±§¶", "×÷≈≠≤≥∞µ‰", "«»‹›¿¡…•–—"}
                : new String[]{"@#$%&*-+()", "\"':;!?/_=", "~`|\\{}[]<>"};
        List<List<Key>> out = new ArrayList<>();
        List<Key> digits = new ArrayList<>();
        addChars(digits, "1234567890", false);
        digits.add(special(Special.BACKSPACE, null, 1.5));
        out.add(digits);

        List<Key> top = new ArrayList<>();
        top.add(spacer(0.75));
        addChars(top, page[0], false);
        top.add(spacer(0.75));
        out.add(top);

        List<Key> home = new ArrayList<>();
        addChars(home, page[1], false);
        home.add(special(Special.ENTER, null, 11.5 - page[1].length()));
        out.add(home);

        List<Key> bottom = new ArrayList<>();
        bottom.add(special(Special.SHIFT, moreSymbols ? "2/2" : "1/2", 1.5));
        addChars(bottom, page[2], false);
        out.add(bottom);

        out.add(bottomRow("ABC"));
        return out;
    }

    private List<Key> bottomRow(String pageLabel) {
        List<Key> row = new ArrayList<>();
        row.add(special(Special.SYMBOLS, pageLabel, 1.5));
        row.add(special(Special.LEFT, null, 1));
        row.add(special(Special.SPACE, null, closeKey ? 6 : 7.5));
        row.add(special(Special.RIGHT, null, 1));
        if (closeKey) row.add(special(Special.CLOSE, null, 1.5));
        return row;
    }

    private List<List<Key>> numpad() {
        List<List<Key>> out = new ArrayList<>();
        List<Key> r0 = new ArrayList<>();
        addChars(r0, "789", false);
        r0.add(special(Special.BACKSPACE, null, 1));
        out.add(r0);
        List<Key> r1 = new ArrayList<>();
        addChars(r1, "456", false);
        r1.add(special(Special.LEFT, null, 1));
        out.add(r1);
        List<Key> r2 = new ArrayList<>();
        addChars(r2, "123", false);
        r2.add(special(Special.RIGHT, null, 1));
        out.add(r2);
        List<Key> r3 = new ArrayList<>();
        addChars(r3, "-0.", false);
        r3.add(special(Special.ENTER, null, 1));
        out.add(r3);
        if (closeKey) {
            List<Key> r4 = new ArrayList<>();
            r4.add(special(Special.CLOSE, null, 1));
            out.add(r4);
        }
        return out;
    }

    // ------------------------------------------------------------------ geometry

    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) return super.getPreferredSize();
        int n = rows.size();
        int height = n * keyHeight + (int) ((n - 1) * GAP) + 2 * PADDING;
        double units = 0;
        for (List<Key> row : rows) units = Math.max(units, rowWeight(row));
        int unit = keyLayout == KeyLayout.NUMPAD ? keyHeight + 14 : keyHeight + 6;
        int width = (int) Math.round(units * unit + (rows.isEmpty() ? 0 : maxGaps()) * GAP) + 2 * PADDING;
        return new Dimension(width, height);
    }

    @Override
    public Dimension getMinimumSize() {
        if (isMinimumSizeSet()) return super.getMinimumSize();
        Dimension d = getPreferredSize();
        return new Dimension(d.width / 2, rows.size() * 28 + 2 * PADDING);
    }

    private int maxGaps() {
        int gaps = 0;
        for (List<Key> row : rows) gaps = Math.max(gaps, gapCount(row));
        return gaps;
    }

    private static double rowWeight(List<Key> row) {
        double total = 0;
        for (Key k : row) total += k.weight;
        return total;
    }

    private static int gapCount(List<Key> row) {
        int gaps = 0;
        for (int i = 1; i < row.size(); i++) {
            if (!row.get(i).spacer && !row.get(i - 1).spacer) gaps++;
        }
        return gaps;
    }

    private void ensureLayout() {
        if (!layoutDirty && laidOutWidth == getWidth() && laidOutHeight == getHeight()) return;
        layoutDirty = false;
        laidOutWidth = getWidth();
        laidOutHeight = getHeight();
        int n = rows.size();
        if (n == 0) return;
        float keyH = (getHeight() - 2f * PADDING - GAP * (n - 1)) / n;
        float y = PADDING;
        for (List<Key> row : rows) {
            float unit = (getWidth() - 2f * PADDING - GAP * gapCount(row)) / (float) rowWeight(row);
            float x = PADDING;
            Key previous = null;
            for (Key k : row) {
                if (previous != null && !previous.spacer && !k.spacer) x += GAP;
                k.x = x;
                k.y = y;
                k.w = (float) (unit * k.weight);
                k.h = keyH;
                x += k.w;
                previous = k;
            }
            y += keyH + GAP;
        }
    }

    private Key keyAt(Point p) {
        if (p == null) return null;
        ensureLayout();
        for (List<Key> row : rows) {
            for (Key k : row) {
                if (k.contains(p.x, p.y)) return k;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ mouse

    private void setMouse(Point p) {
        mouse = p;
        Key over = keyAt(p);
        if (over != hoverKey) {
            hoverKey = over;
            repaint();
        }
    }

    private void onPress(MouseEvent e) {
        if (!isEnabled() || !SwingUtilities.isLeftMouseButton(e)) return;
        mouse = e.getPoint();
        Key k = keyAt(e.getPoint());
        hoverKey = k;
        if (k == null) return;
        pressedKey = k;
        if (k.special != null) {
            pressSpecial(k);
            if (k.special == Special.BACKSPACE || k.special == Special.LEFT || k.special == Special.RIGHT) repeat.restart();
        } else if (!alternatesOf(k).isEmpty()) {
            longPress.restart();
        }
        repaint();
    }

    private void onDrag(MouseEvent e) {
        mouse = e.getPoint();
        if (overlayItems != null) {
            double slot = overlayBounds.getWidth() / overlayItems.size();
            int index = (int) Math.floor((e.getX() - overlayBounds.getX()) / slot);
            overlayIndex = Math.max(0, Math.min(overlayItems.size() - 1, index));
            repaint();
            return;
        }
        Key over = keyAt(e.getPoint());
        if (over != hoverKey) {
            hoverKey = over;
            repaint();
        }
        if (pressedKey != null && over != pressedKey) {
            // Slid off the key: nothing is typed any more.
            stopTimers();
            pressedKey = null;
        }
    }

    private void onRelease(MouseEvent e) {
        if (!SwingUtilities.isLeftMouseButton(e)) return;
        stopTimers();
        Key k = pressedKey;
        pressedKey = null;
        if (overlayItems != null) {
            String chosen = overlayItems.get(overlayIndex);
            overlayItems = null;
            overlayBounds = null;
            typeText(chosen);
        } else if (k != null && k.special == null && keyAt(e.getPoint()) == k) {
            typeText(k.text);
        }
        setMouse(e.getPoint());
        repaint();
    }

    private void stopTimers() {
        longPress.stop();
        repeat.stop();
    }

    private void repeatKey() {
        if (pressedKey == null || pressedKey.special == null) {
            repeat.stop();
            return;
        }
        repeat.setDelay(REPEAT_INTERVAL);
        fire(new KeyPress(pressedKey.special, null));
    }

    // ------------------------------------------------------------------ key handling

    private void pressSpecial(Key k) {
        switch (k.special) {
            case SHIFT:
                if (symbols) {
                    moreSymbols = !moreSymbols;
                } else {
                    long now = System.currentTimeMillis();
                    if (shift == Shift.ONCE && now - lastShiftPress < DOUBLE_TAP) shift = Shift.LOCKED;
                    else shift = shift == Shift.OFF ? Shift.ONCE : Shift.OFF;
                    lastShiftPress = now;
                }
                rebuild();
                break;
            case SYMBOLS:
                symbols = !symbols;
                moreSymbols = false;
                shift = Shift.OFF;
                rebuild();
                break;
            case SPACE:
                fire(new KeyPress(Special.SPACE, " "));
                break;
            default:
                fire(new KeyPress(k.special, null));
                break;
        }
    }

    private void typeText(String text) {
        if (text == null) return;
        fire(new KeyPress(null, text));
        if (shift == Shift.ONCE) {
            shift = Shift.OFF;
            rebuild();
        }
    }

    private void fire(KeyPress key) {
        for (KeyPressListener l : listeners) l.keyPressed(key);
        apply(key);
    }

    private void apply(KeyPress key) {
        JTextComponent t = getTarget();
        if (t == null || !t.isEnabled() || !t.isEditable() && key.special != Special.LEFT && key.special != Special.RIGHT) return;
        if (key.special == null || key.special == Special.SPACE) {
            if (key.text != null) t.replaceSelection(key.text);
            return;
        }
        switch (key.special) {
            case BACKSPACE:
                run(t, DefaultEditorKit.deletePrevCharAction);
                break;
            case ENTER:
                run(t, t instanceof JTextField ? JTextField.notifyAction : DefaultEditorKit.insertBreakAction);
                break;
            case LEFT:
                run(t, DefaultEditorKit.backwardAction);
                break;
            case RIGHT:
                run(t, DefaultEditorKit.forwardAction);
                break;
            default:
                break;
        }
    }

    private static void run(JTextComponent t, String name) {
        Action a = t.getActionMap().get(name);
        if (a != null) a.actionPerformed(new ActionEvent(t, ActionEvent.ACTION_PERFORMED, name));
    }

    // ------------------------------------------------------------------ accented variants

    private List<String> alternatesOf(Key k) {
        List<String> out = new ArrayList<>();
        if (k.special != null || k.text == null || keyLayout == KeyLayout.NUMPAD) return out;
        String base = k.text.toLowerCase(Locale.ROOT);
        String variants = ALTERNATES.get(base);
        if (variants == null) return out;
        boolean upper = !k.text.equals(base);
        out.add(k.text);
        for (int i = 0; i < variants.length(); i++) {
            char c = variants.charAt(i);
            out.add(String.valueOf(upper ? Character.toUpperCase(c) : c));
        }
        return out;
    }

    private void openOverlay() {
        if (pressedKey == null) return;
        List<String> items = alternatesOf(pressedKey);
        if (items.isEmpty()) return;
        float slot = Math.max(pressedKey.w, 40f);
        float width = slot * items.size();
        float x = pressedKey.x + pressedKey.w / 2f - width / 2f;
        x = Math.max(2, Math.min(getWidth() - width - 2, x));
        float y = Math.max(2, pressedKey.y - pressedKey.h - 8);
        overlayItems = items;
        overlayBounds = new Rectangle2D.Float(x, y, width, pressedKey.h);
        overlayIndex = 0;
        repaint();
    }

    // ------------------------------------------------------------------ painting

    @Override
    protected void paintComponent(Graphics g) {
        ensureLayout();
        Palette p = Tessel.palette();
        Graphics2D g2 = UIUtils.create(g);
        try {
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            UIUtils.applyEnabledAlpha(g2, this);
            if (surfaceVisible) {
                g2.setColor(p.subtle);
                UIUtils.fillRound(g2, 0, 0, getWidth(), getHeight(), 10);
                g2.setColor(p.border);
                UIUtils.strokeRound(g2, 0, 0, getWidth(), getHeight(), 10, 1f);
            }
            for (List<Key> row : rows) {
                for (Key k : row) {
                    if (!k.spacer) paintKey(g2, p, k);
                }
            }
            if (overlayItems != null) paintOverlay(g2, p);
        } finally {
            g2.dispose();
        }
    }

    private void paintKey(Graphics2D g2, Palette p, Key k) {
        boolean pressed = k == pressedKey && overlayItems == null;
        boolean hover = k == hoverKey && isEnabled();
        boolean accent = k.special == Special.ENTER || k.special == Special.SHIFT && shift == Shift.LOCKED && !symbols;
        boolean active = k.special == Special.SHIFT && shift == Shift.ONCE && !symbols;
        boolean isSpecial = k.special != null && k.special != Special.SPACE;

        Color fill;
        Color border = p.border;
        Color fg = p.text;
        if (accent) {
            fill = pressed ? p.accentPressed : hover ? p.accentHover : p.accent;
            border = fill;
            fg = p.onAccent;
        } else if (active) {
            fill = p.accentSubtle;
            border = p.accent;
            fg = p.accent;
        } else if (isSpecial) {
            Color base = Palette.mix(p.subtle, p.borderStrong, p.dark ? 0.45 : 0.28);
            fill = pressed ? p.controlPressed : hover ? p.controlHover : base;
        } else {
            fill = pressed ? p.controlPressed : hover ? p.controlHover : p.controlBackground;
        }
        g2.setColor(fill);
        UIUtils.fillRound(g2, k.x, k.y, k.w, k.h, 6);
        g2.setColor(border);
        UIUtils.strokeRound(g2, k.x, k.y, k.w, k.h, 6, 1f);

        g2.setColor(fg);
        if (k.special == null || k.label != null) {
            if (k.label != null) drawLabel(g2, k, k.label, k.special == null ? HEIGHT_TO_FONT : 0.30f);
            return;
        }
        paintGlyph(g2, k, fg);
    }

    private void drawLabel(Graphics2D g2, Key k, String label, float fontRatio) {
        Font font = Fonts.regular(Math.max(11f, k.h * fontRatio));
        g2.setFont(font);
        FontMetrics fm = g2.getFontMetrics();
        float x = k.x + (k.w - fm.stringWidth(label)) / 2f;
        float y = k.y + (k.h - fm.getHeight()) / 2f + fm.getAscent();
        g2.drawString(label, x, y);
    }

    /** The vector glyph of a special key. */
    private void paintGlyph(Graphics2D g2, Key k, Color fg) {
        float cx = k.x + k.w / 2f;
        float cy = k.y + k.h / 2f;
        float s = Math.min(k.h * 0.34f, 14f);
        g2.setColor(fg);
        g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D path = new Path2D.Float();
        switch (k.special) {
            case BACKSPACE: {
                float w = s * 1.9f;
                float left = cx - w / 2f;
                float right = cx + w / 2f;
                path.moveTo(left, cy);
                path.lineTo(left + s * 0.7f, cy - s * 0.85f);
                path.lineTo(right, cy - s * 0.85f);
                path.lineTo(right, cy + s * 0.85f);
                path.lineTo(left + s * 0.7f, cy + s * 0.85f);
                path.closePath();
                g2.draw(path);
                float mx = cx + s * 0.35f;
                float d = s * 0.38f;
                g2.draw(new java.awt.geom.Line2D.Float(mx - d, cy - d, mx + d, cy + d));
                g2.draw(new java.awt.geom.Line2D.Float(mx - d, cy + d, mx + d, cy - d));
                break;
            }
            case ENTER: {
                float right = cx + s * 0.95f;
                float left = cx - s * 0.95f;
                float top = cy - s * 0.7f;
                path.moveTo(right, top);
                path.lineTo(right, cy + s * 0.2f);
                path.lineTo(left, cy + s * 0.2f);
                g2.draw(path);
                Path2D head = new Path2D.Float();
                head.moveTo(left + s * 0.55f, cy - s * 0.35f);
                head.lineTo(left, cy + s * 0.2f);
                head.lineTo(left + s * 0.55f, cy + s * 0.75f);
                g2.draw(head);
                break;
            }
            case SHIFT: {
                float stem = s * 0.42f;
                path.moveTo(cx, cy - s * 0.95f);
                path.lineTo(cx + s * 0.95f, cy);
                path.lineTo(cx + stem, cy);
                path.lineTo(cx + stem, cy + s * 0.8f);
                path.lineTo(cx - stem, cy + s * 0.8f);
                path.lineTo(cx - stem, cy);
                path.lineTo(cx - s * 0.95f, cy);
                path.closePath();
                if (shift != Shift.OFF) g2.fill(path);
                g2.draw(path);
                if (shift == Shift.LOCKED) {
                    g2.draw(new java.awt.geom.Line2D.Float(cx - stem, cy + s * 1.1f, cx + stem, cy + s * 1.1f));
                }
                break;
            }
            case LEFT:
                path.moveTo(cx + s * 0.35f, cy - s * 0.7f);
                path.lineTo(cx - s * 0.35f, cy);
                path.lineTo(cx + s * 0.35f, cy + s * 0.7f);
                g2.draw(path);
                break;
            case RIGHT:
                path.moveTo(cx - s * 0.35f, cy - s * 0.7f);
                path.lineTo(cx + s * 0.35f, cy);
                path.lineTo(cx - s * 0.35f, cy + s * 0.7f);
                g2.draw(path);
                break;
            case CLOSE:
                path.moveTo(cx - s * 0.8f, cy - s * 0.3f);
                path.lineTo(cx, cy + s * 0.5f);
                path.lineTo(cx + s * 0.8f, cy - s * 0.3f);
                g2.draw(path);
                break;
            default:
                break;
        }
    }

    private void paintOverlay(Graphics2D g2, Palette p) {
        Rectangle2D b = overlayBounds;
        UIUtils.paintShadow(g2, b.getX(), b.getY(), b.getWidth(), b.getHeight(), 8, 5);
        g2.setColor(p.surface);
        UIUtils.fillRound(g2, b.getX(), b.getY(), b.getWidth(), b.getHeight(), 8);
        g2.setColor(p.borderStrong);
        UIUtils.strokeRound(g2, b.getX(), b.getY(), b.getWidth(), b.getHeight(), 8, 1f);
        float slot = (float) (b.getWidth() / overlayItems.size());
        Font font = Fonts.regular(Math.max(11f, (float) b.getHeight() * HEIGHT_TO_FONT));
        g2.setFont(font);
        FontMetrics fm = g2.getFontMetrics();
        for (int i = 0; i < overlayItems.size(); i++) {
            float x = (float) b.getX() + i * slot;
            if (i == overlayIndex) {
                g2.setColor(p.accent);
                UIUtils.fillRound(g2, x + 3, b.getY() + 3, slot - 6, b.getHeight() - 6, 6);
                g2.setColor(p.onAccent);
            } else {
                g2.setColor(p.text);
            }
            String s = overlayItems.get(i);
            g2.drawString(s, x + (slot - fm.stringWidth(s)) / 2f,
                    (float) b.getY() + ((float) b.getHeight() - fm.getHeight()) / 2f + fm.getAscent());
        }
    }
}
