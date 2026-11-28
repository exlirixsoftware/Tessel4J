package net.tessel.laf.components.code;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import javax.swing.event.CaretEvent;
import javax.swing.event.CaretListener;
import javax.swing.event.ChangeListener;
import javax.swing.event.UndoableEditListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Element;
import javax.swing.text.PlainDocument;
import javax.swing.undo.CannotRedoException;
import javax.swing.undo.CannotUndoException;

/**
 * The editing surface of a {@link CodeEditor}: a {@link JTextArea} over a plain document
 * with a custom view, incremental syntax highlighting, folding, bracket matching, search
 * highlights, current-line highlight, column guide, visible whitespace, overwrite mode and
 * grouped undo.
 *
 * <p>Keyboard behaviour is installed separately by {@link EditorActions}. All methods must be
 * called on the Event Dispatch Thread. Call {@link #dispose()} when the component is no longer
 * needed.</p>
 */
public class CodeTextArea extends JTextArea {

    private static final long serialVersionUID = 1L;
    private static final int MAX_BRACKET_SCAN_LINES = 5_000;
    private static final String OPEN = "([{";
    private static final String CLOSE = ")]}";

    private transient Theme theme = Theme.light();
    private transient ErrorStripModel problemModel;
    private final transient List<ErrorStripModel> squiggleModels = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final transient MultiCaret multiCaret = new MultiCaret(this);
    private final transient ChangeListener problemListener = e -> repaint();
    private final transient SyntaxHighlighter syntax;
    private final transient FoldModel folds = new FoldModel();
    private transient EditorUndoManager undoManager;
    private transient Document undoDocument;
    private final transient List<Runnable> editListeners = new ArrayList<>();
    private final transient Timer foldTimer;
    private boolean overwriteMode;
    private CaretStyle caretStyle = CaretStyle.VERTICAL_LINE;
    private CaretStyle overwriteCaretStyle = CaretStyle.BLOCK;
    private boolean showWhitespace;
    private boolean useTabs;
    private boolean autoCloseBrackets = true;
    private int guideColumn;
    private int tabSizeValue = 4;
    private boolean suppressUndo;
    private int[] matchStarts = new int[0];
    private int[] matchEnds = new int[0];
    private int bracketA = -1;
    private int bracketB = -1;
    private int caretRow = -1;
    private long lastHiddenMod = -1;

    private final transient UndoableEditListener undoListener = e -> {
        if (!suppressUndo && undoManager != null) {
            undoManager.undoableEditHappened(e);
            fireEdit();
        }
    };
    private final transient CaretListener caretListener = this::onCaretUpdate;
    private final transient SyntaxHighlighter.Listener tokenListener = this::onTokensChanged;
    private final transient ChangeListener foldListener = e -> onFoldsChanged();
    private final transient PropertyChangeListener documentPropertyListener =
            e -> attachDocument((Document) e.getNewValue());

    /**
     * Creates a text area.
     *
     * @param lexer the initial lexer
     */
    public CodeTextArea(Lexer lexer) {
        super(new PlainDocument());
        syntax = new SyntaxHighlighter(Objects.requireNonNull(lexer));
        foldTimer = new Timer(300, e -> recomputeFolds());
        foldTimer.setRepeats(false);
        putClientProperty("caretWidth", 2);
        setLineWrap(false);
        setMargin(new Insets(2, 6, 2, 6));
        setDragEnabled(true);
        syntax.addListener(tokenListener);
        folds.addChangeListener(foldListener);
        addCaretListener(caretListener);
        addMouseListener(foldHover);
        addMouseMotionListener(foldHover);
        addKeyListener(foldHover);
        addFocusListener(foldHover);
        addComponentListener(foldHover);
        addPropertyChangeListener("document", documentPropertyListener);
        attachDocument(getDocument());
        setTheme(theme);
    }

    // ------------------------------------------------------------------ fold placeholders

    private boolean previewMode;
    private int hoveredFoldLine = -1;
    private transient FoldPreview foldPreview;

    /** Tracks the mouse over fold placeholders and hides the preview on any other activity. */
    private final class FoldHoverHandler extends java.awt.event.MouseAdapter
            implements java.awt.event.KeyListener, java.awt.event.FocusListener, java.awt.event.ComponentListener {
        @Override
        public void mouseMoved(java.awt.event.MouseEvent e) {
            setHoveredFoldLine(previewMode ? -1 : foldPlaceholderAt(e.getPoint()));
        }

        @Override
        public void mouseDragged(java.awt.event.MouseEvent e) {
            setHoveredFoldLine(-1);
        }

        @Override
        public void mouseExited(java.awt.event.MouseEvent e) {
            setHoveredFoldLine(-1);
        }

        @Override
        public void mousePressed(java.awt.event.MouseEvent e) {
            hideFoldPreview();
        }

        @Override
        public void keyPressed(java.awt.event.KeyEvent e) {
            hideFoldPreview();
        }

        @Override
        public void keyTyped(java.awt.event.KeyEvent e) {
            // nothing
        }

        @Override
        public void keyReleased(java.awt.event.KeyEvent e) {
            // nothing
        }

        @Override
        public void focusGained(java.awt.event.FocusEvent e) {
            // nothing
        }

        @Override
        public void focusLost(java.awt.event.FocusEvent e) {
            hideFoldPreview();
        }

        @Override
        public void componentMoved(java.awt.event.ComponentEvent e) {
            setHoveredFoldLine(-1); // scrolling moves the text area inside its viewport
        }

        @Override
        public void componentResized(java.awt.event.ComponentEvent e) {
            // collapsing or editing changes the height, but placeholders do not move
        }

        @Override
        public void componentShown(java.awt.event.ComponentEvent e) {
            // nothing
        }

        @Override
        public void componentHidden(java.awt.event.ComponentEvent e) {
            setHoveredFoldLine(-1);
        }
    }

    private final transient FoldHoverHandler foldHover = new FoldHoverHandler();

    /**
     * Returns the rectangle of a fold placeholder drawn at {@code x} in a row starting at
     * {@code top}; shared by painting and hit-testing.
     *
     * @param x          left edge
     * @param top        top of the text row
     * @param lineHeight row height
     * @param fm         metrics of the editor font
     * @param text       the placeholder text
     * @return the placeholder bounds
     */
    static Rectangle placeholderRect(int x, int top, int lineHeight, FontMetrics fm, String text) {
        return new Rectangle(x, top + 2, fm.stringWidth(text) + 8, Math.max(4, lineHeight - 4));
    }

    /**
     * Returns the placeholder text of a collapsed fold: {@code "…}"} when the closing brace is
     * hidden too, {@code "…"} when the closing line stays visible.
     *
     * @param line the fold's first line
     * @return the text
     */
    String foldPlaceholderText(int line) {
        return folds.hidesClosingLine(line) ? "\u2026}" : "\u2026";
    }

    /**
     * Returns the bounds of the placeholder button of a collapsed fold.
     *
     * @param line the fold's first line
     * @return the bounds in text-area coordinates, or {@code null} if that line has no
     *         visible collapsed fold
     */
    public Rectangle foldPlaceholderBounds(int line) {
        if (line < 0 || line >= getLineCount() || !folds.isCollapsed(line) || folds.isHidden(line)) {
            return null;
        }
        try {
            Rectangle2D r = modelToView2D(lineEnd(line));
            if (r == null) {
                return null;
            }
            return placeholderRect((int) r.getX() + getCharWidth(), (int) r.getY(), getLineHeight(),
                    getFontMetrics(getFont()), foldPlaceholderText(line));
        } catch (BadLocationException e) {
            return null;
        }
    }

    /**
     * Returns the fold whose placeholder is under a point.
     *
     * @param p a point in text-area coordinates
     * @return the fold's first line, or -1
     */
    public int foldPlaceholderAt(Point p) {
        int offset = viewToModel2D(p);
        if (offset < 0) {
            return -1;
        }
        int line = lineOf(offset);
        Rectangle b = foldPlaceholderBounds(line);
        return b != null && b.contains(p) ? line : -1;
    }

    /**
     * Returns the fold whose placeholder the mouse is over.
     *
     * @return the fold's first line, or -1
     */
    public int getHoveredFoldLine() {
        return hoveredFoldLine;
    }

    private void setHoveredFoldLine(int line) {
        if (line == hoveredFoldLine) {
            return;
        }
        Rectangle old = foldPlaceholderBounds(hoveredFoldLine);
        hoveredFoldLine = line;
        if (old != null) {
            repaint(old);
        }
        Rectangle now = foldPlaceholderBounds(line);
        if (now != null) {
            repaint(now);
        }
        setCursor(java.awt.Cursor.getPredefinedCursor(line >= 0 ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.TEXT_CURSOR));
        if (line >= 0 || foldPreview != null) {
            foldPreview().hoverChanged(line);
        }
    }

    private FoldPreview foldPreview() {
        if (foldPreview == null) {
            foldPreview = new FoldPreview(this);
        }
        return foldPreview;
    }

    /** Hides the fold preview popup, if one is shown. */
    public void hideFoldPreview() {
        if (foldPreview != null) {
            foldPreview.hide();
        }
    }

    /**
     * Shows the preview of a collapsed fold immediately (normally it appears when hovering the
     * placeholder).
     *
     * @param line the fold's first line
     */
    public void showFoldPreview(int line) {
        foldPreview().show(line);
    }

    /** Returns whether a fold preview popup is on screen. */
    boolean isFoldPreviewShowing() {
        return foldPreview != null && foldPreview.isShowing();
    }

    /** Returns the editor inside the fold preview, or {@code null} before the first preview. */
    CodeTextArea foldPreviewArea() {
        return foldPreview == null ? null : foldPreview.previewArea();
    }

    /**
     * Expands the fold whose placeholder was clicked.
     *
     * @param line the fold's first line
     */
    void unfoldFromPlaceholder(int line) {
        hideFoldPreview();
        folds.expand(line);
        requestFocusInWindow();
    }

    /**
     * Returns whether this text area is a read-only preview (no caret, no current-line or
     * bracket highlight, no fold hover).
     *
     * @return {@code true} in preview mode
     */
    public boolean isPreviewMode() {
        return previewMode;
    }

    /**
     * Turns this text area into a non-interactive preview, as used by the fold preview popup.
     *
     * @param preview {@code true} for preview mode
     */
    public void setPreviewMode(boolean preview) {
        previewMode = preview;
        setEditable(!preview);
        setFocusable(!preview);
        getCaret().setVisible(!preview);
        if (preview) {
            getCaret().setBlinkRate(0);
            bracketA = -1;
            bracketB = -1;
        }
        repaint();
    }

    // ------------------------------------------------------------------ multiple carets

    /**
     * Returns the multi-caret support of this text area.
     *
     * @return the multi-caret model (never {@code null} after construction)
     */
    public MultiCaret getMultiCaret() {
        return multiCaret;
    }

    /**
     * Routes key bindings to their multi-caret versions while secondary carets exist; any
     * other command first returns to a single caret.
     */
    @Override
    protected boolean processKeyBinding(javax.swing.KeyStroke ks, java.awt.event.KeyEvent e, int condition,
                                        boolean pressed) {
        if (multiCaret != null && multiCaret.hasSecondary() && condition == WHEN_FOCUSED && pressed
                && e.getID() == java.awt.event.KeyEvent.KEY_PRESSED) {
            Object name = getInputMap(WHEN_FOCUSED).get(ks);
            if (name != null) {
                if (isEnabled() && multiCaret.perform(name)) {
                    e.consume();
                    return true;
                }
                if (!MultiCaret.keepsCarets(name)) {
                    multiCaret.clear();
                }
            }
        }
        return super.processKeyBinding(ks, e, condition, pressed);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (multiCaret != null) {
            multiCaret.paintCarets(g);
        }
    }

    /** Also repaints secondary carets whenever the primary caret repaints itself (blinking). */
    @Override
    public void repaint(long tm, int x, int y, int width, int height) {
        super.repaint(tm, x, y, width, height);
        if (multiCaret != null && multiCaret.hasSecondary() && getCaret() instanceof CodeCaret c
                && c.isDamageRect(x, y, width, height)) {
            multiCaret.repaintSecondary();
        }
    }

    @Override
    public void updateUI() {
        setUI(new CodeTextAreaUI(this));
    }

    // ------------------------------------------------------------------ document wiring

    private void attachDocument(Document doc) {
        if (syntax == null || doc == null) {
            return;
        }
        if (undoDocument != null) {
            undoDocument.removeUndoableEditListener(undoListener);
        }
        undoDocument = doc;
        undoManager = new EditorUndoManager(doc);
        doc.addUndoableEditListener(undoListener);
        super.setTabSize(tabSizeValue);
        syntax.install(doc);
        folds.install(doc);
        matchStarts = new int[0];
        matchEnds = new int[0];
        if (multiCaret != null) {
            multiCaret.clear();
        }
        bracketA = -1;
        bracketB = -1;
        lastHiddenMod = -1;
        refreshView();
    }

    /** Detaches all listeners and stops background work. */
    public void dispose() {
        foldTimer.stop();
        removeCaretListener(caretListener);
        removePropertyChangeListener("document", documentPropertyListener);
        if (undoDocument != null) {
            undoDocument.removeUndoableEditListener(undoListener);
            undoDocument = null;
        }
        syntax.removeListener(tokenListener);
        syntax.dispose();
        folds.removeChangeListener(foldListener);
        folds.dispose();
        editListeners.clear();
        setProblemModel(null);
        for (ErrorStripModel m : squiggleModels) {
            m.removeChangeListener(problemListener);
        }
        squiggleModels.clear();
        multiCaret.dispose();
        removeMouseListener(foldHover);
        removeMouseMotionListener(foldHover);
        removeKeyListener(foldHover);
        removeFocusListener(foldHover);
        removeComponentListener(foldHover);
        if (foldPreview != null) {
            foldPreview.dispose();
            foldPreview = null;
        }
    }

    // ------------------------------------------------------------------ problems (squiggles)

    /**
     * Sets the problems drawn as squiggly underlines (usually the editor's error-strip model).
     *
     * @param model the model, or {@code null} for none
     */
    public void setProblemModel(ErrorStripModel model) {
        if (problemModel != null) {
            problemModel.removeChangeListener(problemListener);
            ToolTipManager.sharedInstance().unregisterComponent(this);
        }
        problemModel = model;
        if (model != null) {
            model.addChangeListener(problemListener);
            ToolTipManager.sharedInstance().registerComponent(this);
        }
        repaint();
    }

    /**
     * Returns the problems drawn as squiggly underlines.
     *
     * @return the model, or {@code null}
     */
    public ErrorStripModel getProblemModel() {
        return problemModel;
    }

    /**
     * Adds another model whose markers are drawn as squiggles and listed in the tooltip, next to the problem
     * model. Unlike the problem model it does not feed the error strip, so a checker such as the spell checker
     * can underline text without mixing its findings into the problems.
     *
     * @param model the model; added once
     */
    public void addSquiggleModel(ErrorStripModel model) {
        if (model != null && !squiggleModels.contains(model)) {
            squiggleModels.add(model);
            model.addChangeListener(problemListener);
            ToolTipManager.sharedInstance().registerComponent(this);
            repaint();
        }
    }

    /**
     * Removes a model added with {@link #addSquiggleModel(ErrorStripModel)}.
     *
     * @param model the model
     */
    public void removeSquiggleModel(ErrorStripModel model) {
        if (squiggleModels.remove(model)) {
            model.removeChangeListener(problemListener);
            repaint();
        }
    }

    /**
     * Returns every model drawn as squiggles: the problem model (if any) followed by the added ones.
     *
     * @return a snapshot
     */
    List<ErrorStripModel> allSquiggleModels() {
        List<ErrorStripModel> all = new ArrayList<>(squiggleModels.size() + 1);
        if (problemModel != null) {
            all.add(problemModel);
        }
        all.addAll(squiggleModels);
        return all;
    }

    /**
     * Returns the zero-based column range {@code {start, end}} a marker underlines on a line of
     * the given length; {@code end == start} means one character cell.
     *
     * @param m      the marker
     * @param line   the line text
     * @return the clamped range
     */
    static int[] squiggleRange(ErrorStripModel.Marker m, CharSequence line) {
        int n = line.length();
        if (m.wholeLine()) {
            int s = EditingLogic.leadingWhitespace(line).length();
            int e = n;
            while (e > s && Character.isWhitespace(line.charAt(e - 1))) {
                e--;
            }
            return new int[] {Math.min(s, n), e};
        }
        int s = Math.min(m.column(), n);
        int e = Math.min(m.column() + m.length(), n);
        return new int[] {s, Math.max(s, e)};
    }

    @Override
    public String getToolTipText(java.awt.event.MouseEvent e) {
        List<ErrorStripModel> models = allSquiggleModels();
        boolean any = false;
        for (ErrorStripModel m : models) {
            any |= !m.isEmpty();
        }
        if (any) {
            int offset = viewToModel2D(e.getPoint());
            if (offset >= 0) {
                int line = lineOf(offset);
                String text = lineText(line);
                int col = offset - lineStart(line);
                StringBuilder sb = new StringBuilder("<html>");
                int shown = 0;
                for (ErrorStripModel model : models) {
                    List<ErrorStripModel.Marker> ms = model.getMarkers(line);
                    for (int i = ms.size() - 1; i >= 0; i--) {
                        int[] r = squiggleRange(ms.get(i), text);
                        int end = r[1] == r[0] ? r[0] + 1 : r[1];
                        if (col >= r[0] && col <= end) {
                            if (shown++ > 0) {
                                sb.append("<br>");
                            }
                            sb.append(escapeHtml(ms.get(i).message()));
                        }
                    }
                }
                if (shown > 0) {
                    return sb.append("</html>").toString();
                }
            }
        }
        return super.getToolTipText(e);
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ------------------------------------------------------------------ accessors

    /**
     * Returns the syntax highlighter.
     *
     * @return the highlighter
     */
    public SyntaxHighlighter getSyntaxHighlighter() {
        return syntax;
    }

    /**
     * Returns the fold model.
     *
     * @return the fold model
     */
    public FoldModel getFoldModel() {
        return folds;
    }

    /**
     * Returns the undo manager of the current document.
     *
     * @return the undo manager
     */
    public EditorUndoManager getUndoManager() {
        return undoManager;
    }

    /**
     * Returns the active theme.
     *
     * @return the theme
     */
    public Theme getTheme() {
        return theme;
    }

    /**
     * Applies a theme.
     *
     * @param t the theme
     */
    public void setTheme(Theme t) {
        theme = Objects.requireNonNull(t);
        setBackground(t.background());
        setForeground(t.foreground());
        setCaretColor(t.caret());
        setSelectionColor(t.selection());
        setSelectedTextColor(t.foreground());
        repaint();
    }

    /**
     * Sets the lexer and re-highlights.
     *
     * @param lexer the lexer
     */
    public void setLexer(Lexer lexer) {
        syntax.setLexer(lexer);
        repaint();
    }

    /**
     * Returns whether overwrite mode is active.
     *
     * @return {@code true} in overwrite mode
     */
    public boolean isOverwriteMode() {
        return overwriteMode;
    }

    /**
     * Sets overwrite mode.
     *
     * @param overwrite {@code true} to overwrite characters while typing
     */
    public void setOverwriteMode(boolean overwrite) {
        boolean old = overwriteMode;
        overwriteMode = overwrite;
        firePropertyChange("overwriteMode", old, overwrite);
        repaint();
    }

    /**
     * Returns the caret style used in insert mode.
     *
     * @return the insert-mode caret style
     */
    public CaretStyle getCaretStyle() {
        return caretStyle;
    }

    /**
     * Sets the caret style used in insert mode (default {@link CaretStyle#VERTICAL_LINE}).
     * Fires a {@code "caretStyle"} property change.
     *
     * @param style the style
     */
    public void setCaretStyle(CaretStyle style) {
        CaretStyle old = caretStyle;
        caretStyle = Objects.requireNonNull(style);
        firePropertyChange("caretStyle", old, style);
        refreshCaret();
    }

    /**
     * Returns the caret style used in overwrite mode.
     *
     * @return the overwrite-mode caret style
     */
    public CaretStyle getOverwriteCaretStyle() {
        return overwriteCaretStyle;
    }

    /**
     * Sets the caret style used in overwrite mode (default {@link CaretStyle#BLOCK}).
     * Fires an {@code "overwriteCaretStyle"} property change.
     *
     * @param style the style
     */
    public void setOverwriteCaretStyle(CaretStyle style) {
        CaretStyle old = overwriteCaretStyle;
        overwriteCaretStyle = Objects.requireNonNull(style);
        firePropertyChange("overwriteCaretStyle", old, style);
        refreshCaret();
    }

    private void refreshCaret() {
        if (getCaret() instanceof CodeCaret c) {
            c.refresh();
        } else {
            repaint();
        }
    }

    /**
     * Returns whether whitespace markers are shown.
     *
     * @return {@code true} if visible
     */
    public boolean isShowWhitespace() {
        return showWhitespace;
    }

    /**
     * Shows or hides whitespace markers.
     *
     * @param show {@code true} to show
     */
    public void setShowWhitespace(boolean show) {
        showWhitespace = show;
        repaint();
    }

    /**
     * Returns the column of the vertical guide (0 = none).
     *
     * @return the guide column
     */
    public int getGuideColumn() {
        return guideColumn;
    }

    /**
     * Sets the column of the vertical guide (0 disables it).
     *
     * @param column the column, e.g. 80 or 120
     */
    public void setGuideColumn(int column) {
        guideColumn = Math.max(0, column);
        repaint();
    }

    /**
     * Returns whether the Tab key inserts a tab character.
     *
     * @return {@code true} for real tabs, {@code false} for spaces
     */
    public boolean isUseTabs() {
        return useTabs;
    }

    /**
     * Chooses between real tabs and spaces for indentation.
     *
     * @param tabs {@code true} for tab characters
     */
    public void setUseTabs(boolean tabs) {
        useTabs = tabs;
    }

    /**
     * Returns whether brackets and quotes are auto-closed.
     *
     * @return {@code true} if enabled
     */
    public boolean isAutoCloseBrackets() {
        return autoCloseBrackets;
    }

    /**
     * Enables or disables auto-closing of brackets and quotes.
     *
     * @param enabled {@code true} to enable
     */
    public void setAutoCloseBrackets(boolean enabled) {
        autoCloseBrackets = enabled;
    }

    /**
     * Returns one indentation level according to the tab settings.
     *
     * @return a tab or spaces
     */
    public String getIndentUnit() {
        return EditingLogic.indentUnit(useTabs, tabSizeValue);
    }

    @Override
    public void setTabSize(int size) {
        tabSizeValue = Math.max(1, size);
        super.setTabSize(tabSizeValue);
        refreshView();
    }

    @Override
    public void setFont(Font f) {
        super.setFont(f);
        refreshView();
    }

    /**
     * Returns the height of one text row in pixels.
     *
     * @return the line height
     */
    public int getLineHeight() {
        return getFontMetrics(getFont()).getHeight();
    }

    /**
     * Returns the advance width of a character in the (monospaced) font.
     *
     * @return the character width in pixels
     */
    public int getCharWidth() {
        return getFontMetrics(getFont()).charWidth('m');
    }

    private void refreshView() {
        if (getUI() instanceof CodeTextAreaUI ui && syntax != null) {
            ui.refresh();
            caretRow = -1;
            revalidate();
            repaint();
        }
    }

    // ------------------------------------------------------------------ edit listeners & undo

    /**
     * Adds a listener run after every recorded edit, undo and redo (used for dirty tracking).
     *
     * @param r the listener
     */
    public void addEditListener(Runnable r) {
        editListeners.add(Objects.requireNonNull(r));
    }

    /**
     * Removes an edit listener.
     *
     * @param r the listener
     */
    public void removeEditListener(Runnable r) {
        editListeners.remove(r);
    }

    /** Notifies edit listeners after an edit made outside the normal key path (multi-caret). */
    void notifyEdited() {
        fireEdit();
    }

    private void fireEdit() {
        for (Runnable r : List.copyOf(editListeners)) {
            r.run();
        }
    }

    /**
     * Runs a sequence of modifications as a single undo step.
     *
     * @param r the modifications
     */
    public void runAsSingleEdit(Runnable r) {
        EditorUndoManager um = undoManager;
        um.beginCompound();
        try {
            r.run();
        } finally {
            um.endCompound();
            fireEdit();
        }
    }

    /**
     * Replaces the whole content without recording undo history (used when loading).
     *
     * @param text the new text
     */
    public void setTextWithoutUndo(String text) {
        suppressUndo = true;
        try {
            setText(text);
        } finally {
            suppressUndo = false;
        }
        undoManager.discardAllEdits();
        setCaretPosition(0);
        fireEdit();
    }

    /** Undoes the last step, if possible. */
    public void undo() {
        try {
            if (undoManager.canUndo()) {
                undoManager.undo();
            }
        } catch (CannotUndoException ex) {
            getToolkit().beep();
        }
        fireEdit();
    }

    /** Redoes the last undone step, if possible. */
    public void redo() {
        try {
            if (undoManager.canRedo()) {
                undoManager.redo();
            }
        } catch (CannotRedoException ex) {
            getToolkit().beep();
        }
        fireEdit();
    }

    // ------------------------------------------------------------------ line helpers

    /**
     * Returns the line index containing an offset.
     *
     * @param offset document offset
     * @return the zero-based line
     */
    public int lineOf(int offset) {
        Element root = getDocument().getDefaultRootElement();
        return root.getElementIndex(Math.max(0, Math.min(offset, getDocument().getLength())));
    }

    /**
     * Returns the start offset of a line.
     *
     * @param line zero-based line
     * @return the start offset
     */
    public int lineStart(int line) {
        return getDocument().getDefaultRootElement().getElement(line).getStartOffset();
    }

    /**
     * Returns the offset of the end of a line, excluding the line break.
     *
     * @param line zero-based line
     * @return the end offset
     */
    public int lineEnd(int line) {
        Element el = getDocument().getDefaultRootElement().getElement(line);
        return Math.min(el.getEndOffset() - 1, getDocument().getLength());
    }

    /**
     * Returns the text of a line without its line break.
     *
     * @param line zero-based line
     * @return the line text
     */
    public String lineText(int line) {
        return textBetween(lineStart(line), lineEnd(line));
    }

    /**
     * Returns the text between two offsets (clamped to the document).
     *
     * @param start start offset
     * @param end   end offset
     * @return the text
     */
    public String textBetween(int start, int end) {
        Document d = getDocument();
        int s = Math.max(0, Math.min(start, d.getLength()));
        int e = Math.max(s, Math.min(end, d.getLength()));
        try {
            return d.getText(s, e - s);
        } catch (BadLocationException ex) {
            return "";
        }
    }

    /**
     * Returns the character at an offset.
     *
     * @param offset document offset
     * @return the character, or {@code '\0'} if out of range
     */
    public char charAt(int offset) {
        if (offset < 0 || offset >= getDocument().getLength()) {
            return '\0';
        }
        return textBetween(offset, offset + 1).charAt(0);
    }

    // ------------------------------------------------------------------ comments

    /**
     * Returns whether an offset is inside a block or documentation comment that continues past
     * it (so Enter there should continue the comment). Line comments and text blocks do not
     * count.
     *
     * @param offset document offset
     * @return {@code true} inside an unterminated block comment at that point
     */
    public boolean isInsideBlockComment(int offset) {
        int line = lineOf(offset);
        String before = textBetween(lineStart(line), offset);
        if (before.isEmpty()) {
            return false;
        }
        LexResult r = syntax.getLexer().tokenizeLine(before, syntax.getStartState(line));
        if (r.endState() == Lexer.INITIAL_STATE || r.tokens().isEmpty()) {
            return false;
        }
        return r.tokens().get(r.tokens().size() - 1).type().isComment();
    }

    /**
     * Returns what Enter at an offset inserts when that offset is inside a block comment.
     *
     * @param offset document offset
     * @return the comment continuation, or {@code null} for a normal line break
     */
    EditingLogic.CommentBreak commentBreakAt(int offset) {
        if (!isInsideBlockComment(offset)) {
            return null;
        }
        int line = lineOf(offset);
        String before = textBetween(lineStart(line), offset);
        String after = textBetween(offset, lineEnd(line));
        boolean nextIsStar = line + 1 < getLineCount() && lineText(line + 1).strip().startsWith("*");
        return EditingLogic.blockCommentBreak(before, after, nextIsStar);
    }

    // ------------------------------------------------------------------ brackets

    /**
     * Finds the bracket matching the one at {@code offset}, ignoring brackets in strings and
     * comments.
     *
     * @param offset offset of a bracket character
     * @return the offset of the matching bracket, or -1
     */
    public int findMatchingBracket(int offset) {
        char c = charAt(offset);
        int oi = OPEN.indexOf(c);
        int ci = CLOSE.indexOf(c);
        if ((oi < 0 && ci < 0) || syntax.tokenTypeAt(offset) != TokenType.BRACKET) {
            return -1;
        }
        if (oi >= 0) {
            return scanBracket(offset, +1, CLOSE.charAt(oi), c);
        }
        return scanBracket(offset, -1, OPEN.charAt(ci), c);
    }

    /**
     * Finds the nearest unmatched opening bracket before an offset.
     *
     * @param offset scan starts just before this offset
     * @param open   the opening bracket, e.g. an opening curly brace
     * @param close  the matching closing bracket
     * @return the offset of the bracket, or -1
     */
    public int findUnmatchedOpen(int offset, char open, char close) {
        return scanBracket(offset, -1, open, close);
    }

    /**
     * Scans bracket tokens strictly after (dir +1) or before (dir -1) {@code from}, returning
     * the first {@code target} not balanced by a {@code partner}.
     */
    private int scanBracket(int from, int dir, char target, char partner) {
        int line = lineOf(from);
        int depth = 0;
        int lines = getDocument().getDefaultRootElement().getElementCount();
        for (int scanned = 0; scanned < MAX_BRACKET_SCAN_LINES && line >= 0 && line < lines; scanned++) {
            Token[] tokens = syntax.getTokens(line);
            String text = lineText(line);
            int start = lineStart(line);
            int k = dir > 0 ? 0 : tokens.length - 1;
            for (; k >= 0 && k < tokens.length; k += dir) {
                Token t = tokens[k];
                if (t.type() != TokenType.BRACKET || t.start() >= text.length()) {
                    continue;
                }
                int abs = start + t.start();
                if ((dir > 0 && abs <= from) || (dir < 0 && abs >= from)) {
                    continue;
                }
                char ch = text.charAt(t.start());
                if (ch == partner) {
                    depth++;
                } else if (ch == target) {
                    if (depth == 0) {
                        return abs;
                    }
                    depth--;
                }
            }
            line += dir;
        }
        return -1;
    }

    private void updateBracketMatch() {
        if (previewMode) {
            return;
        }
        int dot = getCaretPosition();
        int a = -1;
        int b = -1;
        if (getSelectionStart() == getSelectionEnd()) {
            int before = dot - 1;
            if (before >= 0 && CLOSE.indexOf(charAt(before)) >= 0) {
                int m = findMatchingBracket(before);
                if (m >= 0) {
                    a = before;
                    b = m;
                }
            }
            if (a < 0 && (OPEN.indexOf(charAt(dot)) >= 0 || CLOSE.indexOf(charAt(dot)) >= 0)) {
                int m = findMatchingBracket(dot);
                if (m >= 0) {
                    a = dot;
                    b = m;
                }
            }
            if (a < 0 && before >= 0 && OPEN.indexOf(charAt(before)) >= 0) {
                int m = findMatchingBracket(before);
                if (m >= 0) {
                    a = before;
                    b = m;
                }
            }
        }
        if (a != bracketA || b != bracketB) {
            repaintChar(bracketA);
            repaintChar(bracketB);
            bracketA = a;
            bracketB = b;
            repaintChar(bracketA);
            repaintChar(bracketB);
        }
    }

    /**
     * Returns the offsets of the currently highlighted bracket pair.
     *
     * @return {@code {caretSide, match}} or {@code {-1, -1}}
     */
    public int[] getBracketMatch() {
        return new int[] {bracketA, bracketB};
    }

    private void repaintChar(int offset) {
        if (offset < 0 || offset > getDocument().getLength()) {
            return;
        }
        try {
            Rectangle2D r = modelToView2D(offset);
            if (r != null) {
                repaint((int) r.getX() - 2, (int) r.getY(), getCharWidth() + 4, (int) r.getHeight());
            }
        } catch (BadLocationException e) {
            repaint();
        }
    }

    // ------------------------------------------------------------------ search highlights

    /**
     * Sets the find matches to highlight.
     *
     * @param matches {@code {start, end}} pairs in ascending order
     */
    public void setSearchMatches(List<int[]> matches) {
        int n = matches.size();
        matchStarts = new int[n];
        matchEnds = new int[n];
        for (int i = 0; i < n; i++) {
            matchStarts[i] = matches.get(i)[0];
            matchEnds[i] = matches.get(i)[1];
        }
        repaint();
        firePropertyChange("searchMatches", null, n);
    }

    /** Removes all find-match highlights. */
    public void clearSearchMatches() {
        if (matchStarts.length > 0) {
            matchStarts = new int[0];
            matchEnds = new int[0];
            repaint();
            firePropertyChange("searchMatches", null, 0);
        }
    }

    /**
     * Returns the start offsets of the highlighted find matches (ascending). The array is
     * shared and must not be modified.
     *
     * @return match start offsets
     */
    int[] searchMatchStarts() {
        return matchStarts;
    }

    // ------------------------------------------------------------------ painting

    /**
     * Paints the background layer: background colour, current line, search matches, bracket
     * matches and the column guide. Called by the UI delegate before highlights and text;
     * only the clip area is painted.
     *
     * @param g the graphics context
     */
    void paintEditorBackground(Graphics g) {
        Rectangle clip = g.getClipBounds();
        if (clip == null) {
            clip = new Rectangle(0, 0, getWidth(), getHeight());
        }
        g.setColor(theme.background());
        g.fillRect(clip.x, clip.y, clip.width, clip.height);
        FontMetrics fm = getFontMetrics(getFont());
        int lh = fm.getHeight();
        Insets ins = getInsets();
        try {
            Rectangle2D r = modelToView2D(getCaretPosition());
            if (!previewMode && r != null && r.getY() + lh >= clip.y && r.getY() <= clip.y + clip.height) {
                g.setColor(theme.currentLine());
                g.fillRect(clip.x, (int) r.getY(), clip.width, lh);
            }
            paintSearchMatches(g, clip, lh, ins);
            if (multiCaret != null) {
                multiCaret.paintSelections(g);
            }
            g.setColor(theme.bracketMatch());
            for (int p : new int[] {bracketA, bracketB}) {
                if (p >= 0 && p < getDocument().getLength()) {
                    Rectangle2D br = modelToView2D(p);
                    Rectangle2D er = modelToView2D(p + 1);
                    int x = (int) br.getX();
                    int w = Math.max(2, (int) (er.getX() - br.getX()));
                    if (er.getY() != br.getY()) {
                        w = fm.charWidth('m');
                    }
                    g.setColor(theme.bracketMatch());
                    g.fillRect(x, (int) br.getY(), w, lh);
                    g.setColor(theme.bracketMatchBorder());
                    g.drawRect(x, (int) br.getY(), w - 1, lh - 1);
                }
            }
        } catch (BadLocationException e) {
            // stale offsets during an edit; the next repaint will be consistent
        }
        if (guideColumn > 0) {
            int x = ins.left + guideColumn * fm.charWidth('m');
            if (x >= clip.x && x <= clip.x + clip.width) {
                g.setColor(theme.guide());
                g.drawLine(x, clip.y, x, clip.y + clip.height);
            }
        }
    }

    private void paintSearchMatches(Graphics g, Rectangle clip, int lh, Insets ins) throws BadLocationException {
        if (matchStarts.length == 0) {
            return;
        }
        int len = getDocument().getLength();
        int from = viewToModel2D(new Point(0, clip.y));
        int to = viewToModel2D(new Point(getWidth(), clip.y + clip.height));
        to = lineEnd(lineOf(to));
        int idx = Arrays.binarySearch(matchEnds, from);
        if (idx < 0) {
            idx = -idx - 1;
        }
        g.setColor(theme.searchMatch());
        for (int i = Math.max(0, idx - 1); i < matchStarts.length && matchStarts[i] <= to; i++) {
            int s = matchStarts[i];
            int e = Math.min(matchEnds[i], len);
            if (e <= s || e < from || folds.isHidden(lineOf(s))) {
                continue;
            }
            Rectangle2D r0 = modelToView2D(s);
            Rectangle2D r1 = modelToView2D(e);
            if (r0.getY() == r1.getY()) {
                g.fillRect((int) r0.getX(), (int) r0.getY(), (int) Math.max(2, r1.getX() - r0.getX()), lh);
            } else {
                g.fillRect((int) r0.getX(), (int) r0.getY(), getWidth() - (int) r0.getX(), lh);
                int midTop = (int) r0.getY() + lh;
                if (r1.getY() > midTop) {
                    g.fillRect(ins.left, midTop, getWidth(), (int) r1.getY() - midTop);
                }
                g.fillRect(ins.left, (int) r1.getY(), (int) r1.getX() - ins.left, lh);
            }
        }
    }

    private void repaintRow(int row) {
        if (row >= 0) {
            int lh = getLineHeight();
            repaint(0, getInsets().top + row * lh, getWidth(), lh);
        }
    }

    // ------------------------------------------------------------------ listeners

    private void onCaretUpdate(CaretEvent e) {
        int line = lineOf(e.getDot());
        if (folds.isHidden(line)) {
            folds.expandToReveal(line);
        }
        int row = folds.lineToRow(line);
        if (row != caretRow) {
            repaintRow(caretRow);
            repaintRow(row);
            caretRow = row;
        }
        updateBracketMatch();
    }

    private void onTokensChanged(int first, int last) {
        Rectangle vis = getVisibleRect();
        int lh = Math.max(1, getLineHeight());
        int top = getInsets().top;
        int firstVisRow = Math.max(0, (vis.y - top) / lh);
        int lastVisRow = (vis.y + vis.height - top) / lh;
        int firstRow = folds.lineToRow(Math.max(0, first));
        int lastRow = folds.lineToRow(Math.max(first, Math.min(last, getLineCount() - 1)));
        int a = Math.max(firstRow, firstVisRow);
        int b = Math.min(lastRow, lastVisRow);
        if (a <= b) {
            repaint(0, top + a * lh, getWidth(), (b - a + 1) * lh);
        }
        foldTimer.restart();
    }

    private void recomputeFolds() {
        int lines = getDocument().getDefaultRootElement().getElementCount();
        folds.setRegions(FoldModel.computeRegions(lines, syntax::getBraces));
        if (!syntax.isComplete()) {
            foldTimer.restart();
        }
    }

    private void onFoldsChanged() {
        // Fold regions are recomputed in the background after edits and highlighting; only a
        // change of the hidden lines (or of the hovered fold itself) ends the hover/preview.
        if (hoveredFoldLine >= 0
                && (folds.getHiddenModCount() != lastHiddenMod || !folds.isCollapsed(hoveredFoldLine))) {
            setHoveredFoldLine(-1);
        }
        int line = lineOf(getCaretPosition());
        if (folds.isHidden(line)) {
            int visibleLine = folds.rowToLine(folds.lineToRow(line));
            setCaretPosition(lineEnd(visibleLine));
        }
        if (folds.getHiddenModCount() != lastHiddenMod) {
            lastHiddenMod = folds.getHiddenModCount();
            refreshView();
        } else {
            repaint();
        }
    }
}
