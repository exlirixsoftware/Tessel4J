package net.tessel.laf.components.code;

import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSeparator;
import javax.swing.SwingConstants;

/**
 * Status bar of a {@link CodeEditor}: caret line:column, selection size, language, encoding,
 * line separator and insert/overwrite mode. The language and line-separator fields can open
 * popup menus supplied by the editor.
 */
public final class StatusBar extends JPanel {

    private static final long serialVersionUID = 1L;

    private final JLabel position = label("Ln 1, Col 1");
    private final JLabel selection = label("");
    private final JLabel carets = label("");
    private final JLabel language = label("");
    private final JLabel encoding = label("UTF-8");
    private final JLabel lineEnding = label("LF");
    private final JLabel mode = label("INS");
    private final JLabel readOnly = label("");
    private final JLabel recording = label("");
    private boolean recordingOn;
    private java.awt.Color statusForeground = java.awt.Color.GRAY;
    private static final java.awt.Color RECORDING_COLOR = new java.awt.Color(0xE5484D);
    private final transient java.util.Map<JLabel, JSeparator> separators = new java.util.IdentityHashMap<>();

    /** Creates a status bar. */
    public StatusBar() {
        super(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        JLabel[] all = {recording, readOnly, carets, selection, position, language, encoding, lineEnding, mode};
        for (int i = 0; i < all.length; i++) {
            JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
            sep.setPreferredSize(new java.awt.Dimension(1, 14));
            separators.put(all[i], sep);
            if (i > 0) {
                add(sep);
            }
            add(all[i]);
        }
        setText(recording, "");
        setText(readOnly, "");
        setText(selection, "");
        setText(carets, "");
    }

    /** Sets a field's text, hiding the field and its separator when empty. */
    private void setText(JLabel label, String text) {
        label.setText(text);
        boolean show = !text.isEmpty();
        label.setVisible(show);
        JSeparator sep = separators.get(label);
        if (sep != null) {
            sep.setVisible(show);
        }
    }

    private static JLabel label(String text) {
        JLabel l = new JLabel(text);
        l.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        return l;
    }

    /**
     * Shows the caret position.
     *
     * @param line   one-based line
     * @param column one-based (visual) column
     */
    public void setPosition(int line, int column) {
        position.setText("Ln " + line + ", Col " + column);
    }

    /**
     * Shows the selection size; hidden when nothing is selected.
     *
     * @param chars number of selected characters
     * @param lines number of lines touched by the selection
     */
    public void setSelection(int chars, int lines) {
        if (chars == 0) {
            setText(selection, "");
        } else if (lines > 1) {
            setText(selection, chars + " chars, " + lines + " lines selected");
        } else {
            setText(selection, chars + " chars selected");
        }
    }

    /**
     * Shows the language name.
     *
     * @param name the language
     */
    public void setLanguage(String name) {
        language.setText(name);
    }

    /**
     * Shows the charset name.
     *
     * @param name the charset
     */
    public void setEncoding(String name) {
        encoding.setText(name);
    }

    /**
     * Shows the line separator label.
     *
     * @param label e.g. {@code "CRLF"}
     */
    public void setLineEnding(String label) {
        lineEnding.setText(label);
    }

    /**
     * Shows the number of carets; hidden when there is only one.
     *
     * @param count number of carets
     */
    public void setCaretCount(int count) {
        setText(carets, count > 1 ? count + " carets" : "");
    }

    /**
     * Shows insert or overwrite mode.
     *
     * @param overwrite {@code true} for overwrite
     */
    public void setOverwrite(boolean overwrite) {
        mode.setText(overwrite ? "OVR" : "INS");
    }

    /**
     * Shows or hides the macro recording marker.
     *
     * @param on {@code true} while a macro is being recorded
     */
    public void setRecording(boolean on) {
        recordingOn = on;
        setText(recording, on ? "\u25CF REC" : "");
        recording.setForeground(on ? RECORDING_COLOR : statusForeground);
    }

    /**
     * Shows or hides the read-only marker.
     *
     * @param ro {@code true} if read-only
     */
    public void setReadOnly(boolean ro) {
        setText(readOnly, ro ? "Read-only" : "");
    }

    /**
     * Makes the language field open a popup menu when clicked.
     *
     * @param menu supplies the popup to show
     */
    public void setLanguageMenu(Supplier<JPopupMenu> menu) {
        popupOn(language, menu);
    }

    /**
     * Makes the line-separator field open a popup menu when clicked.
     *
     * @param menu supplies the popup to show
     */
    public void setLineEndingMenu(Supplier<JPopupMenu> menu) {
        popupOn(lineEnding, menu);
    }

    private static void popupOn(JLabel label, Supplier<JPopupMenu> menu) {
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                JPopupMenu p = menu.get();
                p.show(label, 0, -p.getPreferredSize().height);
            }
        });
    }

    /**
     * Applies theme colours.
     *
     * @param theme the theme
     */
    public void applyTheme(Theme theme) {
        setBackground(theme.statusBarBackground());
        statusForeground = theme.statusBarForeground();
        for (java.awt.Component c : getComponents()) {
            c.setForeground(c == recording && recordingOn ? RECORDING_COLOR : theme.statusBarForeground());
            if (c instanceof JSeparator s) {
                s.setBackground(theme.statusBarBackground());
            }
        }
    }
}
