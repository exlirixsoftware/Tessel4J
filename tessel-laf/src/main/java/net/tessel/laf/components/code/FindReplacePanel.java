package net.tessel.laf.components.code;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;

/**
 * Inline find / replace bar shown above the editor (not a dialog).
 *
 * <p>Supports case-sensitive, whole-word and regex search, next/previous with wrap-around,
 * replace, replace-all as a single undo step, a match counter and highlighting of all
 * matches. Enter = next, Shift+Enter = previous, Esc closes.</p>
 */
public final class FindReplacePanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final int MAX_HIGHLIGHTS = 100_000;

    private final CodeTextArea area;
    private final JTextField findField = new JTextField(22);
    private final JTextField replaceField = new JTextField(22);
    private final JCheckBox matchCase = new JCheckBox("Match case");
    private final JCheckBox wholeWord = new JCheckBox("Words");
    private final JCheckBox regex = new JCheckBox("Regex");
    private final JLabel countLabel = new JLabel(" ");
    private final JPanel findRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    private final JPanel replaceRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    private final transient Timer refreshTimer;
    private transient Pattern pattern;
    private transient List<int[]> matches = Collections.emptyList();
    private int anchor;
    private boolean selfEdit;
    private transient Document document;
    private Color normalCountColor;

    private final transient DocumentListener queryListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            queryChanged();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            queryChanged();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            queryChanged();
        }
    };
    private final transient DocumentListener textListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            textChanged();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            textChanged();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // attributes are irrelevant
        }
    };
    private final transient PropertyChangeListener documentSwap = e -> {
        attach((Document) e.getNewValue());
        textChanged();
    };

    /**
     * Creates a find bar operating on a text area. The bar starts hidden.
     *
     * @param area the text area
     */
    public FindReplacePanel(CodeTextArea area) {
        super(new BorderLayout());
        this.area = area;
        refreshTimer = new Timer(200, e -> refresh(false));
        refreshTimer.setRepeats(false);
        setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));

        JPanel rows = new JPanel();
        rows.setOpaque(false);
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        findRow.setOpaque(false);
        replaceRow.setOpaque(false);

        JButton prev = button("↑", "Previous match (Shift+Enter)", () -> findNext(false));
        JButton next = button("↓", "Next match (Enter)", () -> findNext(true));
        JButton close = button("✕", "Close (Esc)", this::hideBar);
        JLabel findLabel = new JLabel("Find:");
        JLabel replaceLabel = new JLabel("Replace:");
        Dimension ld = new Dimension(Math.max(findLabel.getPreferredSize().width, replaceLabel.getPreferredSize().width),
                findLabel.getPreferredSize().height);
        findLabel.setPreferredSize(ld);
        replaceLabel.setPreferredSize(ld);
        findRow.add(findLabel);
        findRow.add(findField);
        findRow.add(prev);
        findRow.add(next);
        for (JCheckBox cb : new JCheckBox[] {matchCase, wholeWord, regex}) {
            cb.setOpaque(false);
            cb.setFocusable(false);
            cb.addActionListener(e -> refresh(true));
            findRow.add(cb);
        }
        findRow.add(Box.createHorizontalStrut(8));
        findRow.add(countLabel);
        normalCountColor = countLabel.getForeground();

        replaceRow.add(replaceLabel);
        replaceRow.add(replaceField);
        replaceRow.add(button("Replace", "Replace current match", this::replaceCurrent));
        replaceRow.add(button("Replace all", "Replace all matches (one undo step)", this::replaceAll));

        rows.add(findRow);
        rows.add(replaceRow);
        add(rows, BorderLayout.CENTER);
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 2));
        east.setOpaque(false);
        east.add(close);
        add(east, BorderLayout.EAST);

        findField.getDocument().addDocumentListener(queryListener);
        keys(findField, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "next", () -> findNext(true));
        keys(findField, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "prev", () -> findNext(false));
        keys(replaceField, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "replace", this::replaceCurrent);
        keys(this, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close", this::hideBar);
        keys(this, KeyStroke.getKeyStroke(KeyEvent.VK_F3, 0), "f3", () -> findNext(true));
        keys(this, KeyStroke.getKeyStroke(KeyEvent.VK_F3, InputEvent.SHIFT_DOWN_MASK), "sf3", () -> findNext(false));

        area.addPropertyChangeListener("document", documentSwap);
        attach(area.getDocument());
        setVisible(false);
    }

    private static JButton button(String text, String tip, Runnable r) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.setFocusable(false);
        b.setMargin(new java.awt.Insets(1, 6, 1, 6));
        b.addActionListener(e -> r.run());
        return b;
    }

    private static void keys(JComponent c, KeyStroke k, String name, Runnable r) {
        int cond = c instanceof JTextField ? JComponent.WHEN_FOCUSED : JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT;
        c.getInputMap(cond).put(k, name);
        c.getActionMap().put(name, new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    private void attach(Document doc) {
        if (document != null) {
            document.removeDocumentListener(textListener);
        }
        document = doc;
        if (doc != null) {
            doc.addDocumentListener(textListener);
        }
    }

    /** Removes listeners and stops timers. */
    public void dispose() {
        refreshTimer.stop();
        area.removePropertyChangeListener("document", documentSwap);
        attach(null);
        findField.getDocument().removeDocumentListener(queryListener);
    }

    /**
     * Applies theme colours to the bar.
     *
     * @param theme the theme
     */
    public void applyTheme(Theme theme) {
        setBackground(theme.statusBarBackground());
        normalCountColor = theme.statusBarForeground();
        countLabel.setForeground(normalCountColor);
        for (JPanel row : new JPanel[] {findRow, replaceRow}) {
            for (Component c : row.getComponents()) {
                if (c instanceof JLabel || c instanceof JCheckBox) {
                    c.setForeground(theme.statusBarForeground());
                }
            }
        }
    }

    // ------------------------------------------------------------------ public operations

    /**
     * Shows the bar, pre-filling the query with a single-line selection.
     *
     * @param replaceMode {@code true} to show the replace row
     */
    public void showBar(boolean replaceMode) {
        String sel = area.getSelectedText();
        anchor = area.getSelectionStart();
        if (sel != null && !sel.isEmpty() && sel.indexOf('\n') < 0) {
            selfEdit = true;
            findField.setText(regex.isSelected() ? Pattern.quote(sel) : sel);
            selfEdit = false;
        }
        replaceRow.setVisible(replaceMode);
        setVisible(true);
        revalidate();
        findField.requestFocusInWindow();
        findField.selectAll();
        refresh(false);
    }

    /** Hides the bar, clears match highlights and returns focus to the editor. */
    public void hideBar() {
        if (isVisible()) {
            setVisible(false);
            refreshTimer.stop();
            area.clearSearchMatches();
            area.requestFocusInWindow();
        }
    }

    /**
     * Returns the current options from the check boxes.
     *
     * @return the options
     */
    public SearchOptions getOptions() {
        return new SearchOptions(matchCase.isSelected(), wholeWord.isSelected(), regex.isSelected());
    }

    /**
     * Moves the selection to the next / previous match of the current query.
     *
     * @param forward direction
     * @return {@code true} if a match was found
     */
    public boolean findNext(boolean forward) {
        if (refreshTimer.isRunning()) {
            refreshTimer.stop();
            refresh(false);
        }
        if (pattern == null) {
            return false;
        }
        int from = forward ? area.getSelectionEnd() : area.getSelectionStart();
        int[] m = SearchOptions.findNext(pattern, area.getText(), from, forward);
        if (m == null) {
            area.getToolkit().beep();
            updateCount();
            return false;
        }
        select(m[0], m[1]);
        updateCount();
        return true;
    }

    // ------------------------------------------------------------------ internals

    private void select(int s, int e) {
        area.select(s, e);
        try {
            Rectangle2D r = area.modelToView2D(s);
            if (r != null) {
                area.scrollRectToVisible(r.getBounds());
            }
        } catch (BadLocationException ex) {
            // ignore
        }
    }

    private void queryChanged() {
        if (selfEdit) {
            return;
        }
        refresh(true);
    }

    private void textChanged() {
        if (isVisible()) {
            refreshTimer.restart();
        }
    }

    /** Recompiles the query and recomputes matches; optionally jumps to the first match from the anchor. */
    private void refresh(boolean jump) {
        String q = findField.getText();
        pattern = null;
        matches = Collections.emptyList();
        countLabel.setForeground(normalCountColor);
        if (q.isEmpty()) {
            area.clearSearchMatches();
            countLabel.setText(" ");
            return;
        }
        try {
            pattern = getOptions().compile(q);
        } catch (PatternSyntaxException ex) {
            area.clearSearchMatches();
            countLabel.setForeground(Color.RED);
            countLabel.setText("Invalid regex");
            return;
        }
        String text = area.getText();
        matches = SearchOptions.findAll(pattern, text, MAX_HIGHLIGHTS);
        area.setSearchMatches(matches);
        if (jump && !matches.isEmpty()) {
            int[] m = SearchOptions.findNext(pattern, text, anchor, true);
            if (m != null) {
                select(m[0], m[1]);
            }
        }
        updateCount();
    }

    private void updateCount() {
        if (pattern == null) {
            return;
        }
        if (matches.isEmpty()) {
            countLabel.setForeground(new Color(0xD0, 0x40, 0x40));
            countLabel.setText("No results");
            return;
        }
        countLabel.setForeground(normalCountColor);
        int s = area.getSelectionStart();
        int e = area.getSelectionEnd();
        int lo = 0;
        int hi = matches.size() - 1;
        int idx = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int[] m = matches.get(mid);
            if (m[0] < s) {
                lo = mid + 1;
            } else if (m[0] > s) {
                hi = mid - 1;
            } else {
                idx = m[1] == e ? mid : -1;
                break;
            }
        }
        String total = matches.size() >= MAX_HIGHLIGHTS ? MAX_HIGHLIGHTS + "+" : String.valueOf(matches.size());
        countLabel.setText(idx >= 0 ? (idx + 1) + " of " + total : total + " matches");
    }

    private void replaceCurrent() {
        if (!area.isEditable() || pattern == null) {
            return;
        }
        int s = area.getSelectionStart();
        int e = area.getSelectionEnd();
        String text = area.getText();
        if (s != e) {
            String repl = getOptions().expandReplacement(pattern, text, s, replaceField.getText());
            int[] m = SearchOptions.findNext(pattern, text, s, true);
            if (repl != null && m != null && m[0] == s && m[1] == e) {
                area.runAsSingleEdit(() -> area.replaceSelection(repl));
                refresh(false);
                findNext(true);
                return;
            }
        }
        findNext(true);
    }

    private void replaceAll() {
        if (!area.isEditable() || pattern == null) {
            return;
        }
        String text = area.getText();
        List<SearchOptions.Replacement> plan = getOptions().planReplaceAll(pattern, text, replaceField.getText());
        if (plan.isEmpty()) {
            area.getToolkit().beep();
            return;
        }
        int first = plan.get(0).start();
        int last = plan.get(plan.size() - 1).end();
        StringBuilder sb = new StringBuilder(last - first + 16);
        int pos = first;
        for (SearchOptions.Replacement r : plan) {
            sb.append(text, pos, r.start()).append(r.text());
            pos = r.end();
        }
        String region = sb.toString();
        area.runAsSingleEdit(() -> area.replaceRange(region, first, last));
        area.setCaretPosition(Math.min(first, area.getDocument().getLength()));
        refresh(false);
        countLabel.setForeground(normalCountColor);
        countLabel.setText("Replaced " + plan.size());
    }
}
