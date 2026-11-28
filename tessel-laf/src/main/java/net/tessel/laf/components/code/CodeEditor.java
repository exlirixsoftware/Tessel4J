package net.tessel.laf.components.code;

import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.event.CaretListener;
import net.tessel.laf.Fonts;
import net.tessel.laf.Tessel;
import net.tessel.laf.ui.UIUtils;
import javax.swing.text.BadLocationException;
import javax.swing.text.PlainDocument;
import javax.swing.undo.UndoableEdit;
import net.tessel.laf.components.code.autocompletion.CompletionManager;
import net.tessel.laf.components.code.macro.MacroManager;
import net.tessel.laf.components.code.spelling.SpellCheckManager;

/**
 * A complete, embeddable code editor component.
 *
 * <p>Combines a {@link CodeTextArea} in a scroll pane with a {@link LineNumberGutter} row
 * header, an inline {@link FindReplacePanel} and a {@link StatusBar}. File operations run on
 * background threads and report completion through {@link CompletableFuture}s that complete
 * on the Event Dispatch Thread.</p>
 *
 * <pre>{@code
 * CodeEditor editor = new CodeEditor();
 * editor.setLanguage("Java");
 * editor.setText("class A {}");
 * frame.add(editor);
 * }</pre>
 *
 * <p>The editor follows the Tessel theme: its colours come from {@link Theme#tessel()} and change with
 * {@code Tessel.setTheme} and {@code Tessel.setAccent}, until {@link #setTheme(Theme)} pins a theme of your
 * own (or {@link #setFollowTesselTheme(boolean)} switches following off). The text is drawn in the Tessel
 * monospaced font and the editor is framed by the rounded outline the other Tessel inputs have.</p>
 *
 * <p>All methods must be called on the EDT. Call {@link #dispose()} when the editor is
 * discarded so that listeners and background work are released.</p>
 */
public class CodeEditor extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final int DEFAULT_FONT_SIZE = 14;
    private static final double RADIUS = 6;
    private static final int INSET = 2;
    private static final int MIN_FONT_SIZE = 6;
    private static final int MAX_FONT_SIZE = 72;

    /** Listener for dirty-state changes. */
    @FunctionalInterface
    public interface DirtyListener {
        /**
         * Called when the editor becomes dirty or clean.
         *
         * @param editor the editor
         * @param dirty  the new state
         */
        void dirtyChanged(CodeEditor editor, boolean dirty);
    }

    /** Listener for clicks on the gutter (icon column or line numbers). */
    @FunctionalInterface
    public interface GutterClickListener {
        /**
         * Called when the icon column or a line number is clicked. Fold-marker clicks are not
         * reported.
         *
         * @param line     one-based line number
         * @param iconArea {@code true} if the click was in the icon column
         * @param event    the mouse event (button, click count, modifiers)
         */
        void gutterClicked(int line, boolean iconArea, MouseEvent event);
    }

    /** Listener for caret movements. */
    @FunctionalInterface
    public interface CaretPositionListener {
        /**
         * Called when the caret moves.
         *
         * @param line   one-based line
         * @param column one-based visual column (tabs expanded)
         * @param offset document offset
         */
        void caretMoved(int line, int column, int offset);
    }

    private final transient LanguageRegistry registry;
    private transient Language language;
    private final CodeTextArea area;
    private final LineNumberGutter gutter;
    private final JScrollPane scrollPane;
    private final FindReplacePanel findBar;
    private final StatusBar statusBar;
    private final transient ErrorStripModel problems = new ErrorStripModel();
    private final ErrorStrip errorStrip;
    private final Minimap minimap;
    private final ExternalScrollBar verticalBar;
    private final transient CompletionManager completionManager;
    private final transient MacroManager macroManager;
    private final transient SpellCheckManager spellCheckManager;
    private final transient EditorActions actions;
    private final transient DocumentModel model = new DocumentModel();
    private transient UndoableEdit savePoint;
    private boolean metaDirty;
    private int baseFontSize = DEFAULT_FONT_SIZE;
    private final transient List<DirtyListener> dirtyListeners = new ArrayList<>();
    private final transient List<CaretPositionListener> caretListeners = new ArrayList<>();
    private transient Consumer<List<Path>> fileDropHandler;
    private final transient Map<GutterClickListener, LineNumberGutter.GutterClickListener> gutterClickAdapters =
            new IdentityHashMap<>();

    private final transient Runnable editListener = this::updateDirty;
    private final transient Consumer<Boolean> modelDirtyListener = this::fireDirty;
    private final transient CaretListener caretListener = e -> updateCaretStatus();
    private final transient Runnable tesselThemeListener = () -> {
        if (this.followTessel) {
            applyTheme(Theme.tessel());
        }
    };
    private final transient java.awt.event.FocusListener focusRepaint = new java.awt.event.FocusAdapter() {
        @Override
        public void focusGained(java.awt.event.FocusEvent e) {
            repaint();
        }

        @Override
        public void focusLost(java.awt.event.FocusEvent e) {
            repaint();
        }
    };
    private boolean followTessel;

    /** Creates an editor with the default language registry and the Tessel theme. */
    public CodeEditor() {
        this(LanguageRegistry.createDefault());
    }

    /**
     * Creates an editor that follows the Tessel theme.
     *
     * @param registry the languages available to this editor
     */
    public CodeEditor(LanguageRegistry registry) {
        this(registry, Theme.tessel());
        followTessel = true;
    }

    /**
     * Creates an editor with a theme of your own; it does not follow the Tessel theme
     * (see {@link #setFollowTesselTheme(boolean)}).
     *
     * @param registry the languages available to this editor
     * @param theme    the initial theme
     */
    public CodeEditor(LanguageRegistry registry, Theme theme) {
        super(new BorderLayout());
        setOpaque(false);
        setBorder(new OutlineBorder());
        this.registry = Objects.requireNonNull(registry);
        this.language = registry.plainText();
        area = new CodeTextArea(language.lexer());
        area.setFont(Fonts.mono(DEFAULT_FONT_SIZE));
        gutter = new LineNumberGutter(area);
        scrollPane = new JScrollPane(area);
        scrollPane.setRowHeaderView(gutter);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        findBar = new FindReplacePanel(area);
        statusBar = new StatusBar();
        errorStrip = new ErrorStrip(area, problems, this::navigateToLineIndex);
        area.setProblemModel(problems);
        JPanel center = new JPanel(new BorderLayout());
        center.add(scrollPane, BorderLayout.CENTER);
        minimap = new Minimap(area, scrollPane.getViewport());
        // right-hand side, left to right: minimap, vertical scrollbar, error strip
        verticalBar = new ExternalScrollBar(scrollPane, area);
        JPanel east = new JPanel();
        east.setLayout(new javax.swing.BoxLayout(east, javax.swing.BoxLayout.X_AXIS));
        east.add(minimap);
        east.add(verticalBar);
        east.add(errorStrip);
        center.add(east, BorderLayout.EAST);
        add(findBar, BorderLayout.NORTH);
        add(center, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);

        actions = new EditorActions(this);
        actions.install();
        area.addEditListener(editListener);
        area.addCaretListener(caretListener);
        area.getMultiCaret().addChangeListener(e -> updateCaretStatus());
        area.addPropertyChangeListener("overwriteMode", e -> statusBar.setOverwrite(area.isOverwriteMode()));
        model.addDirtyListener(modelDirtyListener);

        TransferHandler textHandler = area.getTransferHandler();
        area.setTransferHandler(new FileDropTransferHandler(textHandler));
        gutter.setTransferHandler(new FileDropTransferHandler(null));

        statusBar.setLanguageMenu(this::languageMenu);
        statusBar.setLineEndingMenu(this::lineEndingMenu);
        applyTheme(theme);
        area.addFocusListener(focusRepaint);
        updateCaretStatus();
        updateFileStatus();
        completionManager = new CompletionManager(this);
        macroManager = new MacroManager(this);
        spellCheckManager = new SpellCheckManager(this);
    }

    /**
     * Returns the completion manager of this editor (autocomplete, snippets, signature help).
     * Register custom providers on it, change its settings, or disable it with
     * {@code getCompletionManager().setEnabled(false)}.
     *
     * @return the completion manager
     */
    public CompletionManager getCompletionManager() {
        return completionManager;
    }

    /**
     * Returns the macro manager of this editor: recording, playing and storing macros.
     *
     * @return the macro manager
     */
    public MacroManager getMacroManager() {
        return macroManager;
    }

    /**
     * Returns the spell check manager of this editor (off until {@code setEnabled(true)}).
     *
     * @return the spell check manager
     */
    public SpellCheckManager getSpellCheckManager() {
        return spellCheckManager;
    }

    /**
     * Inserts text as if the user typed it: auto-closing brackets, skipping over closers, dedenting a typed
     * {@code }} and typing at every caret all apply. Use {@code getTextArea().replaceSelection} for a plain
     * insertion.
     *
     * @param text the text to type
     */
    public void insertTyped(String text) {
        actions.typeText(text);
    }

    /**
     * Sets the observer that is told about every character the user types, before it is inserted. The macro
     * recorder uses it; there is room for one observer.
     *
     * @param observer the observer, or {@code null} to remove it
     */
    public void setTypedTextObserver(java.util.function.Consumer<String> observer) {
        actions.setTypedObserver(observer);
    }

    /**
     * Shows or hides the "REC" marker in the status bar.
     *
     * @param recording {@code true} while a macro is being recorded
     */
    public void setRecordingIndicator(boolean recording) {
        statusBar.setRecording(recording);
    }

    // ------------------------------------------------------------------ text & settings

    /**
     * Returns the full text ({@code \n} line separators).
     *
     * @return the text
     */
    public String getText() {
        return area.getText();
    }

    /**
     * Replaces the content, clears undo history and marks the editor clean.
     *
     * @param text the new text; any line separators are normalised to {@code \n}
     */
    public void setText(String text) {
        String t = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        area.setTextWithoutUndo(t);
        savePoint = area.getUndoManager().currentEdit();
        metaDirty = false;
        updateDirty();
    }

    /**
     * Selects the language by name; unknown names fall back to plain text.
     *
     * @param name a language name registered in the registry, e.g. {@code "Java"}
     */
    public void setLanguage(String name) {
        Language l = registry.byName(name).orElse(registry.plainText());
        if (!l.equals(language)) {
            Language old = language;
            language = l;
            area.setLexer(l.lexer());
            firePropertyChange("language", old == null ? null : old.name(), l.name());
        }
        updateFileStatus();
    }

    /**
     * Returns the current language.
     *
     * @return the language
     */
    public Language getLanguage() {
        return language;
    }

    /**
     * Returns the language registry.
     *
     * @return the registry
     */
    public LanguageRegistry getLanguageRegistry() {
        return registry;
    }

    /**
     * Applies a theme to all parts of the editor and stops it following the Tessel theme.
     *
     * @param theme the theme
     */
    public void setTheme(Theme theme) {
        followTessel = false;
        applyTheme(theme);
    }

    private void applyTheme(Theme theme) {
        Theme old = area.getTheme();
        area.setTheme(theme);
        scrollPane.getViewport().setBackground(theme.background());
        scrollPane.setBackground(theme.background());
        findBar.applyTheme(theme);
        statusBar.applyTheme(theme);
        gutter.repaint();
        repaint();
        firePropertyChange("theme", old, theme);
    }

    /**
     * Returns whether the colours follow the Tessel theme.
     *
     * @return {@code true} when the editor re-themes itself on every Tessel theme or accent change
     */
    public boolean isFollowTesselTheme() {
        return followTessel;
    }

    /**
     * Makes the editor follow the Tessel theme (the default for editors created without a theme), or pins the
     * current colours. Turning it on applies the current Tessel theme immediately.
     *
     * @param follow {@code true} to follow {@code Tessel.setTheme} and {@code Tessel.setAccent}
     */
    public void setFollowTesselTheme(boolean follow) {
        followTessel = follow;
        if (follow) {
            applyTheme(Theme.tessel());
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        Tessel.addThemeListener(tesselThemeListener);
        if (followTessel) {
            applyTheme(Theme.tessel()); // the theme may have changed while the editor was not on screen
        }
    }

    @Override
    public void removeNotify() {
        Tessel.removeThemeListener(tesselThemeListener);
        super.removeNotify();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = UIUtils.create(g);
        try {
            g2.setColor(area.getTheme().background());
            UIUtils.fillRound(g2, 0, 0, getWidth(), getHeight(), RADIUS);
        } finally {
            g2.dispose();
        }
    }

    /**
     * The rounded outline. It is a border, not something painted over the children: the parts repaint
     * themselves (caret blink, scrolling) without repainting the editor, so an outline drawn over them would be
     * overpainted piecemeal. The inset keeps their rectangular corners inside the curve.
     */
    private static final class OutlineBorder extends javax.swing.border.AbstractBorder {
        private static final long serialVersionUID = 1L;

        @Override
        public java.awt.Insets getBorderInsets(java.awt.Component c, java.awt.Insets insets) {
            insets.set(INSET, INSET, INSET, INSET);
            return insets;
        }

        @Override
        public void paintBorder(java.awt.Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = UIUtils.create(g);
            try {
                g2.setColor(UIUtils.hasFocusWithin(c) ? Tessel.palette().accent : Tessel.palette().border);
                UIUtils.strokeRound(g2, x, y, w, h, RADIUS, 1f);
            } finally {
                g2.dispose();
            }
        }
    }

    /**
     * Returns the active theme.
     *
     * @return the theme
     */
    public Theme getTheme() {
        return area.getTheme();
    }

    /**
     * Sets the base font size (also the size restored by Ctrl+0).
     *
     * @param size the size in points
     */
    public void setFontSize(int size) {
        baseFontSize = clampFont(size);
        applyFontSize(baseFontSize);
    }

    /**
     * Returns the current (possibly zoomed) font size.
     *
     * @return the size in points
     */
    public int getFontSize() {
        return area.getFont().getSize();
    }

    /**
     * Sets the editor font family while keeping the current size. The font should be
     * monospaced.
     *
     * @param family the font family name
     */
    public void setFontFamily(String family) {
        area.setFont(new Font(family, Font.PLAIN, getFontSize()));
        gutter.revalidate();
    }

    /**
     * Changes the font size by a number of steps.
     *
     * @param steps positive to zoom in, negative to zoom out
     */
    public void zoom(int steps) {
        applyFontSize(clampFont(getFontSize() + steps));
    }

    /** Restores the base font size. */
    public void resetZoom() {
        applyFontSize(baseFontSize);
    }

    private static int clampFont(int size) {
        return Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, size));
    }

    private void applyFontSize(int size) {
        area.setFont(area.getFont().deriveFont((float) size));
        gutter.revalidate();
        gutter.repaint();
    }

    /**
     * Sets the tab width and indentation size.
     *
     * @param size columns per tab / indentation level
     */
    public void setTabSize(int size) {
        area.setTabSize(size);
        updateCaretStatus();
    }

    /**
     * Chooses whether Tab inserts a tab character or spaces.
     *
     * @param useTabs {@code true} for real tabs
     */
    public void setUseTabs(boolean useTabs) {
        area.setUseTabs(useTabs);
    }

    /**
     * Makes the editor read-only or editable.
     *
     * @param readOnly {@code true} to prevent editing
     */
    public void setReadOnly(boolean readOnly) {
        area.setEditable(!readOnly);
        statusBar.setReadOnly(readOnly);
    }

    /**
     * Returns whether the editor is read-only.
     *
     * @return {@code true} if read-only
     */
    public boolean isReadOnly() {
        return !area.isEditable();
    }

    /**
     * Shows or hides whitespace markers.
     *
     * @param show {@code true} to show
     */
    public void setShowWhitespace(boolean show) {
        area.setShowWhitespace(show);
    }

    /**
     * Sets the vertical guide column (0 hides it).
     *
     * @param column e.g. 80 or 120
     */
    public void setGuideColumn(int column) {
        area.setGuideColumn(column);
    }

    /**
     * Enables or disables auto-closing of brackets and quotes.
     *
     * @param enabled {@code true} to enable
     */
    public void setAutoCloseBrackets(boolean enabled) {
        area.setAutoCloseBrackets(enabled);
    }

    /**
     * Sets the caret style used in insert mode.
     *
     * @param style the style (default {@link CaretStyle#VERTICAL_LINE})
     */
    public void setCaretStyle(CaretStyle style) {
        area.setCaretStyle(style);
    }

    /**
     * Returns the caret style used in insert mode.
     *
     * @return the style
     */
    public CaretStyle getCaretStyle() {
        return area.getCaretStyle();
    }

    /**
     * Sets the caret style used in overwrite mode (toggled with the Insert key).
     *
     * @param style the style (default {@link CaretStyle#BLOCK})
     */
    public void setOverwriteCaretStyle(CaretStyle style) {
        area.setOverwriteCaretStyle(style);
    }

    /**
     * Returns the caret style used in overwrite mode.
     *
     * @return the style
     */
    public CaretStyle getOverwriteCaretStyle() {
        return area.getOverwriteCaretStyle();
    }

    // ------------------------------------------------------------------ multiple carets

    /**
     * Returns the number of carets (1 unless multi-caret editing is active).
     *
     * @return the caret count
     */
    public int getCaretCount() {
        return area.getMultiCaret().getCaretCount();
    }

    /**
     * Returns the offsets of all carets in document order.
     *
     * @return caret offsets
     */
    public List<Integer> getCaretOffsets() {
        List<Integer> out = new ArrayList<>();
        for (int[] c : area.getMultiCaret().getCarets()) {
            out.add(c[0]);
        }
        return out;
    }

    /**
     * Adds a caret at a document offset (Alt+Shift+Click does the same with the mouse).
     *
     * @param offset document offset
     */
    public void addCaret(int offset) {
        area.getMultiCaret().addCaret(offset, offset);
    }

    /** Returns to a single caret (Esc does the same). */
    public void clearSecondaryCarets() {
        area.getMultiCaret().clear();
    }

    /**
     * Adds a caret at the next occurrence of the selection; selects the word at the caret
     * first if nothing is selected (Alt+J).
     *
     * @return {@code true} if a word was selected or a caret added
     */
    public boolean addNextOccurrence() {
        return area.getMultiCaret().addNextOccurrence();
    }

    /**
     * Puts a caret on every occurrence of the selection or of the word at the caret
     * (Ctrl+Alt+Shift+J).
     *
     * @return the resulting number of carets
     */
    public int selectAllOccurrences() {
        return area.getMultiCaret().selectAllOccurrences();
    }

    // ------------------------------------------------------------------ gutter icons

    /**
     * Shows an icon in the gutter next to a line (replacing any icon already there). The icon
     * is scaled to the line height and follows the line when text is edited.
     *
     * @param line    one-based line number
     * @param icon    the icon
     * @param tooltip tooltip shown when hovering the icon, or {@code null}
     */
    public void setLineIcon(int line, Icon icon, String tooltip) {
        gutter.getIconModel().setIcon(toLineIndex(line), icon, tooltip);
    }

    /**
     * Removes the gutter icon of a line.
     *
     * @param line one-based line number
     * @return {@code true} if the line had an icon
     */
    public boolean removeLineIcon(int line) {
        return gutter.getIconModel().removeIcon(line - 1);
    }

    /**
     * Returns the gutter icon of a line.
     *
     * @param line one-based line number
     * @return the icon and tooltip, or {@code null}
     */
    public LineIconModel.LineIcon getLineIcon(int line) {
        return gutter.getIconModel().getIcon(line - 1);
    }

    /**
     * Returns the lines that currently have gutter icons (e.g. to read breakpoints back).
     *
     * @return one-based line numbers in ascending order
     */
    public List<Integer> getLineIconLines() {
        List<Integer> out = new ArrayList<>();
        for (int l : gutter.getIconModel().getLines()) {
            out.add(l + 1);
        }
        return out;
    }

    /** Removes all gutter icons. */
    public void clearLineIcons() {
        gutter.getIconModel().clear();
    }

    /**
     * Keeps the gutter's icon column visible even without icons, so users can click an empty
     * line to add one (as with breakpoints). By default the column only appears while icons
     * exist.
     *
     * @param always {@code true} to always show the icon column
     */
    public void setIconColumnAlwaysVisible(boolean always) {
        gutter.setIconColumnAlwaysVisible(always);
    }

    /**
     * Adds a listener for clicks on the gutter's icon column and line numbers.
     *
     * @param l the listener
     */
    public void addGutterClickListener(GutterClickListener l) {
        Objects.requireNonNull(l);
        LineNumberGutter.GutterClickListener adapter = (line, iconArea, e) -> l.gutterClicked(line + 1, iconArea, e);
        gutterClickAdapters.put(l, adapter);
        gutter.addGutterClickListener(adapter);
    }

    /**
     * Removes a gutter click listener.
     *
     * @param l the listener
     */
    public void removeGutterClickListener(GutterClickListener l) {
        LineNumberGutter.GutterClickListener adapter = gutterClickAdapters.remove(l);
        if (adapter != null) {
            gutter.removeGutterClickListener(adapter);
        }
    }

    // ------------------------------------------------------------------ error strip

    /**
     * A problem shown in the error strip and as a squiggly underline in the text.
     *
     * @param line     one-based line number
     * @param severity the severity
     * @param message  the message shown on hover
     * @param column   one-based start column (character position in the line), or 0 to
     *                 underline the whole line from its first non-blank character
     * @param length   number of characters to underline; 0 underlines one character cell
     */
    public record Problem(int line, MarkerSeverity severity, String message, int column, int length) {

        /**
         * Validates the components.
         */
        public Problem {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(message, "message");
            column = Math.max(0, column);
            length = column == 0 ? 0 : Math.max(0, length);
        }

        /**
         * Creates a problem that underlines the whole line.
         *
         * @param line     one-based line number
         * @param severity the severity
         * @param message  the message shown on hover
         */
        public Problem(int line, MarkerSeverity severity, String message) {
            this(line, severity, message, 0, 0);
        }

        ErrorStripModel.Marker toMarker() {
            return new ErrorStripModel.Marker(severity, message, null, column - 1, length);
        }
    }

    /**
     * Adds a problem marker to a line. A line can have several problems; the strip shows the
     * colour of the most severe one.
     *
     * @param line     one-based line number
     * @param severity the severity
     * @param message  the message shown on hover
     */
    public void addProblem(int line, MarkerSeverity severity, String message) {
        addProblem(new Problem(line, severity, message));
    }

    /**
     * Adds a problem, optionally limited to a column range of its line.
     *
     * @param problem the problem
     */
    public void addProblem(Problem problem) {
        problems.add(toLineIndex(problem.line()), problem.toMarker());
    }

    /**
     * Replaces all problems at once, e.g. with the results of a checker run. Problems on lines
     * outside the document are ignored.
     *
     * @param list the new problems
     */
    public void setProblems(List<Problem> list) {
        Map<Integer, List<ErrorStripModel.Marker>> byLine = new java.util.TreeMap<>();
        int lines = area.getLineCount();
        for (Problem p : list) {
            if (p.line() >= 1 && p.line() <= lines) {
                byLine.computeIfAbsent(p.line() - 1, k -> new ArrayList<>())
                        .add(p.toMarker());
            }
        }
        problems.setAll(byLine);
    }

    /**
     * Returns all problems in line order (lines reflect edits made since they were added).
     *
     * @return the problems with one-based line numbers
     */
    public List<Problem> getProblems() {
        List<Problem> out = new ArrayList<>();
        for (Map.Entry<Integer, List<ErrorStripModel.Marker>> e : problems.asMap().entrySet()) {
            for (ErrorStripModel.Marker m : e.getValue()) {
                out.add(new Problem(e.getKey() + 1, m.severity(), m.message(),
                        m.wholeLine() ? 0 : m.column() + 1, m.length()));
            }
        }
        return out;
    }

    /**
     * Removes the problems of one line.
     *
     * @param line one-based line number
     * @return {@code true} if the line had problems
     */
    public boolean removeProblems(int line) {
        return problems.removeLine(line - 1);
    }

    /** Removes all problems. */
    public void clearProblems() {
        problems.clear();
    }

    /**
     * Returns the marker model behind the error strip (zero-based lines, custom colours).
     *
     * @return the model
     */
    public ErrorStripModel getErrorStripModel() {
        return problems;
    }

    /**
     * Sets how the gutter draws fold markers: boxes with plus/minus, chevrons or triangles.
     *
     * @param style the style (default {@link FoldMarkerStyle#BOX})
     */
    public void setFoldMarkerStyle(FoldMarkerStyle style) {
        gutter.setFoldMarkerStyle(style);
    }

    /**
     * Returns how the gutter draws fold markers.
     *
     * @return the style
     */
    public FoldMarkerStyle getFoldMarkerStyle() {
        return gutter.getFoldMarkerStyle();
    }

    /**
     * Shows or hides the minimap, the miniature of the whole file to the right of the editor
     * (shown by default).
     *
     * @param visible {@code true} to show it
     */
    public void setMinimapVisible(boolean visible) {
        minimap.setVisible(visible);
        revalidate();
        repaint();
    }

    /**
     * Returns whether the minimap is shown.
     *
     * @return {@code true} if visible
     */
    public boolean isMinimapVisible() {
        return minimap.isVisible();
    }

    /**
     * Shows or hides the error strip (shown by default).
     *
     * @param visible {@code true} to show it
     */
    public void setErrorStripVisible(boolean visible) {
        errorStrip.setVisible(visible);
        revalidate();
    }

    /**
     * Moves the caret to the next or previous line with a problem, wrapping around
     * (F2 / Shift+F2).
     *
     * @param forward direction
     * @return {@code true} if there was a problem to go to
     */
    public boolean gotoNextProblem(boolean forward) {
        int caretLine = area.lineOf(area.getCaretPosition());
        int line = problems.nextLine(caretLine, forward, MarkerSeverity.INFO);
        if (line < 0) {
            area.getToolkit().beep();
            return false;
        }
        navigateToLineIndex(line);
        return true;
    }

    private void navigateToLineIndex(int line) {
        gotoLine(line + 1);
    }

    private int toLineIndex(int line) {
        if (line < 1 || line > area.getLineCount()) {
            throw new IllegalArgumentException("line out of range 1.." + area.getLineCount() + ": " + line);
        }
        return line - 1;
    }

    // ------------------------------------------------------------------ files

    /**
     * Loads a file in the background (detecting charset, BOM and line separator) and selects
     * the language from its extension.
     *
     * @param file the file to open
     * @return a future completed on the EDT when loading finished (exceptionally on error)
     */
    public CompletableFuture<Void> open(Path file) {
        Objects.requireNonNull(file);
        CompletableFuture<Void> result = new CompletableFuture<>();
        area.setEnabled(false);
        new SwingWorker<Object[], Void>() {
            @Override
            protected Object[] doInBackground() throws Exception {
                DocumentModel.LoadedFile loaded = DocumentModel.read(file);
                PlainDocument doc = new PlainDocument();
                doc.insertString(0, loaded.text(), null);
                return new Object[] {loaded, doc};
            }

            @Override
            protected void done() {
                area.setEnabled(true);
                try {
                    Object[] r = get();
                    DocumentModel.LoadedFile loaded = (DocumentModel.LoadedFile) r[0];
                    Path oldPath = model.getPath();
                    area.setDocument((PlainDocument) r[1]);
                    area.setCaretPosition(0);
                    model.apply(file, loaded);
                    language = null;
                    setLanguage(registry.forFile(file).name());
                    savePoint = area.getUndoManager().currentEdit();
                    metaDirty = false;
                    updateDirty();
                    updateFileStatus();
                    updateCaretStatus();
                    CodeEditor.this.firePropertyChange("documentPath", oldPath, file);
                    result.complete(null);
                } catch (ExecutionException ex) {
                    result.completeExceptionally(ex.getCause());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    result.completeExceptionally(ex);
                }
            }
        }.execute();
        return result;
    }

    /**
     * Saves to the current file in the background.
     *
     * @return a future completed on the EDT when saving finished; fails with
     *         {@link IllegalStateException} if the editor has no file yet (use {@link #saveAs})
     */
    public CompletableFuture<Void> save() {
        if (model.getPath() == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("No file path; use saveAs"));
        }
        return saveTo(model.getPath());
    }

    /**
     * Saves to a new file in the background and makes it the editor's file.
     *
     * @param file the target
     * @return a future completed on the EDT when saving finished
     */
    public CompletableFuture<Void> saveAs(Path file) {
        return saveTo(Objects.requireNonNull(file)).thenRun(() -> {
            if (language.equals(registry.plainText())) {
                setLanguage(registry.forFile(file).name());
            }
        });
    }

    private CompletableFuture<Void> saveTo(Path file) {
        EditorUndoManager um = area.getUndoManager();
        um.endGroup();
        UndoableEdit point = um.currentEdit();
        String text = area.getText();
        Charset cs = model.getCharset();
        DocumentModel.LineSeparator sep = model.getLineSeparator();
        boolean bom = model.hasBom();
        CompletableFuture<Void> result = new CompletableFuture<>();
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                DocumentModel.write(file, text, cs, sep, bom);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    Path oldPath = model.getPath();
                    model.setPath(file);
                    if (area.getUndoManager() == um) {
                        savePoint = point;
                    }
                    metaDirty = false;
                    updateDirty();
                    updateFileStatus();
                    if (!file.equals(oldPath)) {
                        CodeEditor.this.firePropertyChange("documentPath", oldPath, file);
                    }
                    result.complete(null);
                } catch (ExecutionException ex) {
                    result.completeExceptionally(ex.getCause());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    result.completeExceptionally(ex);
                }
            }
        }.execute();
        return result;
    }

    /**
     * Returns whether there are unsaved changes.
     *
     * @return {@code true} if dirty
     */
    public boolean isDirty() {
        return model.isDirty();
    }

    /**
     * Returns the file metadata (path, charset, line separator).
     *
     * @return the document model
     */
    public DocumentModel getDocumentModel() {
        return model;
    }

    /**
     * Returns a short name for tabs and titles.
     *
     * @return the file name, or {@code "Untitled"}
     */
    public String getDisplayName() {
        Path p = model.getPath();
        return p == null || p.getFileName() == null ? "Untitled" : p.getFileName().toString();
    }

    /**
     * Changes the line separator used when saving (marks the editor dirty).
     *
     * @param separator the separator
     */
    public void setLineSeparator(DocumentModel.LineSeparator separator) {
        if (separator != model.getLineSeparator()) {
            model.setLineSeparator(separator);
            metaDirty = true;
            updateDirty();
            updateFileStatus();
        }
    }

    /**
     * Changes the charset used when saving (marks the editor dirty).
     *
     * @param charset the charset
     */
    public void setCharset(Charset charset) {
        if (!charset.equals(model.getCharset())) {
            model.setCharset(charset);
            metaDirty = true;
            updateDirty();
            updateFileStatus();
        }
    }

    /**
     * Sets the handler for files dropped onto the editor. Without a handler, the first
     * dropped file is opened in this editor.
     *
     * @param handler receives the dropped files, or {@code null} for the default
     */
    public void setFileDropHandler(Consumer<List<Path>> handler) {
        this.fileDropHandler = handler;
    }

    // ------------------------------------------------------------------ listeners

    /**
     * Adds a dirty-state listener.
     *
     * @param l the listener
     */
    public void addDirtyListener(DirtyListener l) {
        dirtyListeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a dirty-state listener.
     *
     * @param l the listener
     */
    public void removeDirtyListener(DirtyListener l) {
        dirtyListeners.remove(l);
    }

    /**
     * Adds a caret-position listener.
     *
     * @param l the listener
     */
    public void addCaretPositionListener(CaretPositionListener l) {
        caretListeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a caret-position listener.
     *
     * @param l the listener
     */
    public void removeCaretPositionListener(CaretPositionListener l) {
        caretListeners.remove(l);
    }

    private void fireDirty(boolean dirty) {
        for (DirtyListener l : List.copyOf(dirtyListeners)) {
            l.dirtyChanged(this, dirty);
        }
    }

    private void updateDirty() {
        EditorUndoManager um = area.getUndoManager();
        boolean dirty = metaDirty || (um != null && um.currentEdit() != savePoint);
        model.setDirty(dirty);
    }

    // ------------------------------------------------------------------ editing commands

    /** Undoes the last edit step. */
    public void undo() {
        area.undo();
    }

    /** Redoes the last undone step. */
    public void redo() {
        area.redo();
    }

    /**
     * Finds and selects the next or previous match, wrapping around.
     *
     * @param query   the text or regex to find
     * @param options search options
     * @param forward {@code true} to search forward from the selection end
     * @return {@code true} if a match was selected
     * @throws java.util.regex.PatternSyntaxException if the regex is invalid
     */
    public boolean find(String query, SearchOptions options, boolean forward) {
        if (query == null || query.isEmpty()) {
            return false;
        }
        Pattern p = options.compile(query);
        int from = forward ? area.getSelectionEnd() : area.getSelectionStart();
        int[] m = SearchOptions.findNext(p, area.getText(), from, forward);
        if (m == null) {
            return false;
        }
        area.select(m[0], m[1]);
        scrollToOffset(m[0], false);
        return true;
    }

    /**
     * Moves the caret to the start of a line and scrolls it into the centre of the view.
     *
     * @param line one-based line number (clamped to the document)
     */
    public void gotoLine(int line) {
        int idx = Math.max(0, Math.min(line - 1, area.getLineCount() - 1));
        area.getFoldModel().expandToReveal(idx);
        int offset = area.lineStart(idx);
        area.setCaretPosition(offset);
        scrollToOffset(offset, true);
        area.requestFocusInWindow();
    }

    private void scrollToOffset(int offset, boolean center) {
        try {
            Rectangle2D r = area.modelToView2D(offset);
            if (r == null) {
                return;
            }
            Rectangle rect = r.getBounds();
            if (center) {
                int h = scrollPane.getViewport().getExtentSize().height;
                rect.y = Math.max(0, rect.y - h / 2);
                rect.height = h;
            }
            area.scrollRectToVisible(rect);
        } catch (BadLocationException e) {
            // offset was validated
        }
    }

    /** Asks the user for a line number and jumps to it. */
    public void promptGotoLine() {
        int max = area.getLineCount();
        int current = area.lineOf(area.getCaretPosition()) + 1;
        Object answer = JOptionPane.showInputDialog(this, "Line number (1-" + max + "):", "Go to Line",
                JOptionPane.QUESTION_MESSAGE, null, null, String.valueOf(current));
        if (answer != null) {
            try {
                gotoLine(Integer.parseInt(answer.toString().trim()));
            } catch (NumberFormatException ex) {
                area.getToolkit().beep();
            }
        }
    }

    /**
     * Shows the inline find bar.
     *
     * @param replace {@code true} to include the replace row
     */
    public void showFindBar(boolean replace) {
        findBar.showBar(replace);
    }

    /** Hides the find bar if it is visible. */
    public void hideFindBar() {
        findBar.hideBar();
    }

    /**
     * Repeats the last find-bar search (opens the bar if there is no query yet).
     *
     * @param forward direction
     */
    public void findNext(boolean forward) {
        if (!findBar.findNext(forward)) {
            if (!findBar.isVisible()) {
                findBar.showBar(false);
            }
        }
    }

    /**
     * Returns one of the editor's actions by name (see constants in {@link EditorActions}).
     *
     * @param name the action name
     * @return the action, or {@code null}
     */
    public Action getEditorAction(String name) {
        return area.getActionMap().get(name);
    }

    /**
     * Returns the underlying text area for advanced customisation.
     *
     * @return the text area
     */
    public CodeTextArea getTextArea() {
        return area;
    }

    @Override
    public boolean requestFocusInWindow() {
        return area.requestFocusInWindow();
    }

    /** Releases all listeners, timers and background work. */
    public void dispose() {
        spellCheckManager.dispose();
        macroManager.dispose();
        Tessel.removeThemeListener(tesselThemeListener);
        area.removeFocusListener(focusRepaint);
        completionManager.dispose();
        actions.uninstall();
        area.removeEditListener(editListener);
        area.removeCaretListener(caretListener);
        model.removeDirtyListener(modelDirtyListener);
        gutter.dispose();
        errorStrip.dispose();
        minimap.dispose();
        verticalBar.dispose();
        problems.dispose();
        findBar.dispose();
        area.dispose();
        model.dispose();
        dirtyListeners.clear();
        caretListeners.clear();
        gutterClickAdapters.clear();
    }

    // ------------------------------------------------------------------ status

    private void updateCaretStatus() {
        int dot = area.getCaretPosition();
        int mark = area.getCaret().getMark();
        int line = area.lineOf(dot);
        int ls = area.lineStart(line);
        int col = EditingLogic.visualWidth(area.textBetween(ls, dot), area.getTabSize()) + 1;
        statusBar.setPosition(line + 1, col);
        int s = Math.min(dot, mark);
        int e = Math.max(dot, mark);
        statusBar.setSelection(e - s, s == e ? 0 : area.lineOf(e) - area.lineOf(s) + 1);
        statusBar.setCaretCount(area.getMultiCaret().getCaretCount());
        statusBar.setOverwrite(area.isOverwriteMode());
        for (CaretPositionListener l : List.copyOf(caretListeners)) {
            l.caretMoved(line + 1, col, dot);
        }
    }

    private void updateFileStatus() {
        statusBar.setLanguage(language.name());
        statusBar.setEncoding(model.getCharset().displayName() + (model.hasBom() ? " BOM" : ""));
        statusBar.setLineEnding(model.getLineSeparator().label());
    }

    private JPopupMenu languageMenu() {
        JPopupMenu menu = new JPopupMenu();
        ButtonGroup group = new ButtonGroup();
        for (Language l : registry.languages()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(l.name(), l.equals(language));
            item.addActionListener(e -> setLanguage(l.name()));
            group.add(item);
            menu.add(item);
        }
        return menu;
    }

    private JPopupMenu lineEndingMenu() {
        JPopupMenu menu = new JPopupMenu();
        ButtonGroup group = new ButtonGroup();
        for (DocumentModel.LineSeparator s : DocumentModel.LineSeparator.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(s.label(), s == model.getLineSeparator());
            item.addActionListener(e -> setLineSeparator(s));
            group.add(item);
            menu.add(item);
        }
        return menu;
    }

    // ------------------------------------------------------------------ drag and drop

    /** Accepts dropped files and delegates everything else to the text transfer handler. */
    private final class FileDropTransferHandler extends TransferHandler {
        private static final long serialVersionUID = 1L;
        private final TransferHandler delegate;

        FileDropTransferHandler(TransferHandler delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean canImport(TransferSupport support) {
            if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                if (support.isDrop() && (support.getSourceDropActions() & COPY) != 0) {
                    support.setDropAction(COPY);
                }
                return true;
            }
            return delegate != null && delegate.canImport(support);
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                try {
                    List<?> files = (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    List<Path> paths = new ArrayList<>();
                    for (Object o : files) {
                        if (o instanceof File f && f.isFile()) {
                            paths.add(f.toPath());
                        }
                    }
                    if (paths.isEmpty()) {
                        return false;
                    }
                    if (fileDropHandler != null) {
                        fileDropHandler.accept(paths);
                    } else {
                        open(paths.get(0));
                    }
                    return true;
                } catch (Exception ex) {
                    return false;
                }
            }
            return delegate != null && delegate.importData(support);
        }

        @Override
        public int getSourceActions(JComponent c) {
            return delegate != null ? delegate.getSourceActions(c) : NONE;
        }

        @Override
        public void exportAsDrag(JComponent comp, InputEvent e, int action) {
            if (delegate != null) {
                delegate.exportAsDrag(comp, e, action);
            }
        }

        @Override
        public void exportToClipboard(JComponent comp, Clipboard clip, int action) {
            if (delegate != null) {
                delegate.exportToClipboard(comp, clip, action);
            }
        }
    }
}
