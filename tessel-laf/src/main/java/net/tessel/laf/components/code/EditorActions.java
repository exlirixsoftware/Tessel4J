package net.tessel.laf.components.code;

import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.ActionMap;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.JTextComponent;
import javax.swing.text.Keymap;

/**
 * Installs all keyboard behaviour of a {@link CodeEditor} into its text area's
 * {@link InputMap} / {@link ActionMap} and implements the editing commands.
 *
 * <p>Action names are public constants so host applications can reuse the actions in menus
 * via {@link CodeEditor#getEditorAction(String)}.</p>
 */
public final class EditorActions {

    /** Smart Enter with auto-indent. */
    public static final String INSERT_BREAK = "code-insert-break";
    /** Tab: indent selection or insert indentation. */
    public static final String INDENT = "code-indent";
    /** Shift+Tab: unindent. */
    public static final String UNINDENT = "code-unindent";
    /** Smart Backspace. */
    public static final String BACKSPACE = "code-backspace";
    /** Ctrl+/ toggle line comment. */
    public static final String TOGGLE_COMMENT = "code-toggle-comment";
    /** Ctrl+D duplicate line or selection. */
    public static final String DUPLICATE = "code-duplicate";
    /** Alt+Up move lines up. */
    public static final String MOVE_LINES_UP = "code-move-lines-up";
    /** Alt+Down move lines down. */
    public static final String MOVE_LINES_DOWN = "code-move-lines-down";
    /** Ctrl+Shift+K delete lines. */
    public static final String DELETE_LINES = "code-delete-lines";
    /** Ctrl+Plus zoom in. */
    public static final String ZOOM_IN = "code-zoom-in";
    /** Ctrl+Minus zoom out. */
    public static final String ZOOM_OUT = "code-zoom-out";
    /** Ctrl+0 reset zoom. */
    public static final String ZOOM_RESET = "code-zoom-reset";
    /** Ctrl+F find. */
    public static final String FIND = "code-find";
    /** Ctrl+H replace. */
    public static final String REPLACE = "code-replace";
    /** F3 find next. */
    public static final String FIND_NEXT = "code-find-next";
    /** Shift+F3 find previous. */
    public static final String FIND_PREVIOUS = "code-find-previous";
    /** Ctrl+G go to line. */
    public static final String GOTO_LINE = "code-goto-line";
    /** Ctrl+Z undo. */
    public static final String UNDO = "code-undo";
    /** Ctrl+Y redo. */
    public static final String REDO = "code-redo";
    /** Insert toggles overwrite mode. */
    public static final String TOGGLE_OVERWRITE = "code-toggle-overwrite";
    /** Home: smart home. */
    public static final String SMART_HOME = "code-smart-home";
    /** Shift+Home: smart home with selection. */
    public static final String SMART_HOME_SELECT = "code-smart-home-select";
    /** Toggle the fold at / around the caret. */
    public static final String TOGGLE_FOLD = "code-toggle-fold";
    /** Collapse all folds. */
    public static final String FOLD_ALL = "code-fold-all";
    /** Expand all folds. */
    public static final String UNFOLD_ALL = "code-unfold-all";
    /** F2: go to the next problem in the error strip. */
    public static final String NEXT_PROBLEM = "code-next-problem";
    /** Shift+F2: go to the previous problem in the error strip. */
    public static final String PREVIOUS_PROBLEM = "code-previous-problem";
    /** Ctrl+Alt+Up: add a caret on the line above. */
    public static final String ADD_CARET_ABOVE = "code-add-caret-above";
    /** Ctrl+Alt+Down: add a caret on the line below. */
    public static final String ADD_CARET_BELOW = "code-add-caret-below";
    /** Alt+J: select the word, then add a caret at the next occurrence. */
    public static final String ADD_NEXT_OCCURRENCE = "code-add-next-occurrence";
    /** Ctrl+Alt+Shift+J: put a caret on every occurrence. */
    public static final String SELECT_ALL_OCCURRENCES = "code-select-all-occurrences";
    /** Escape: close the find bar. */
    public static final String ESCAPE = "code-escape";
    /** Starts or stops recording a macro (Ctrl+Shift+R). */
    public static final String MACRO_TOGGLE_RECORD = "code-macro-toggle-record";
    /** Plays the last recorded macro (Ctrl+Shift+E). */
    public static final String MACRO_PLAY = "code-macro-play";
    /** Moves to the next misspelled word (F7). */
    public static final String SPELL_NEXT = "code-spell-next";
    /** Moves to the previous misspelled word (Shift+F7). */
    public static final String SPELL_PREVIOUS = "code-spell-previous";
    /** Shows the correction suggestions for the misspelled word at the caret (Alt+Enter). */
    public static final String SPELL_SUGGEST = "code-spell-suggest";

    private static final String PAIR_OPEN = "([{\"'";
    private static final String PAIR_CLOSE = ")]}\"'";

    private final CodeEditor editor;
    private final CodeTextArea area;
    private final List<KeyStroke> boundKeys = new ArrayList<>();
    private final List<String> boundActions = new ArrayList<>();
    private Keymap previousKeymap;
    private Action defaultBackspace;
    private Action typedAction;
    private java.util.function.Consumer<String> typedObserver;

    /**
     * Creates the action set for an editor. Call {@link #install()} to activate it.
     *
     * @param editor the editor facade
     */
    public EditorActions(CodeEditor editor) {
        this.editor = editor;
        this.area = editor.getTextArea();
    }

    /** Registers all key bindings and actions. */
    public void install() {
        int menu = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        int shift = InputEvent.SHIFT_DOWN_MASK;
        int alt = InputEvent.ALT_DOWN_MASK;
        defaultBackspace = area.getActionMap().get(DefaultEditorKit.deletePrevCharAction);

        bind(INSERT_BREAK, e -> insertBreak(), ks(KeyEvent.VK_ENTER, 0));
        bind(INDENT, e -> indent(), ks(KeyEvent.VK_TAB, 0));
        bind(UNINDENT, e -> unindent(), ks(KeyEvent.VK_TAB, shift));
        bind(BACKSPACE, this::backspace, ks(KeyEvent.VK_BACK_SPACE, 0), ks(KeyEvent.VK_BACK_SPACE, shift));
        bind(TOGGLE_COMMENT, e -> toggleComment(),
                ks(KeyEvent.VK_SLASH, menu), ks(KeyEvent.VK_DIVIDE, menu), ks(KeyEvent.VK_7, menu | shift));
        bind(DUPLICATE, e -> duplicate(), ks(KeyEvent.VK_D, menu));
        bind(MOVE_LINES_UP, e -> moveLines(-1), ks(KeyEvent.VK_UP, alt));
        bind(MOVE_LINES_DOWN, e -> moveLines(+1), ks(KeyEvent.VK_DOWN, alt));
        bind(DELETE_LINES, e -> deleteLines(), ks(KeyEvent.VK_K, menu | shift));
        bind(ZOOM_IN, e -> editor.zoom(+1),
                ks(KeyEvent.VK_PLUS, menu), ks(KeyEvent.VK_EQUALS, menu), ks(KeyEvent.VK_ADD, menu),
                ks(KeyEvent.VK_EQUALS, menu | shift));
        bind(ZOOM_OUT, e -> editor.zoom(-1), ks(KeyEvent.VK_MINUS, menu), ks(KeyEvent.VK_SUBTRACT, menu));
        bind(ZOOM_RESET, e -> editor.resetZoom(), ks(KeyEvent.VK_0, menu), ks(KeyEvent.VK_NUMPAD0, menu));
        bind(FIND, e -> editor.showFindBar(false), ks(KeyEvent.VK_F, menu));
        bind(REPLACE, e -> editor.showFindBar(true), ks(KeyEvent.VK_H, menu));
        bind(FIND_NEXT, e -> editor.findNext(true), ks(KeyEvent.VK_F3, 0));
        bind(FIND_PREVIOUS, e -> editor.findNext(false), ks(KeyEvent.VK_F3, shift));
        bind(GOTO_LINE, e -> editor.promptGotoLine(), ks(KeyEvent.VK_G, menu));
        bind(UNDO, e -> editor.undo(), ks(KeyEvent.VK_Z, menu));
        bind(REDO, e -> editor.redo(), ks(KeyEvent.VK_Y, menu), ks(KeyEvent.VK_Z, menu | shift));
        bind(TOGGLE_OVERWRITE, e -> area.setOverwriteMode(!area.isOverwriteMode()), ks(KeyEvent.VK_INSERT, 0));
        bind(SMART_HOME, e -> smartHome(false), ks(KeyEvent.VK_HOME, 0));
        bind(SMART_HOME_SELECT, e -> smartHome(true), ks(KeyEvent.VK_HOME, shift));
        bind(TOGGLE_FOLD, e -> toggleFoldAtCaret(),
                ks(KeyEvent.VK_OPEN_BRACKET, menu | shift), ks(KeyEvent.VK_CLOSE_BRACKET, menu | shift));
        bind(FOLD_ALL, e -> area.getFoldModel().collapseAll());
        bind(UNFOLD_ALL, e -> area.getFoldModel().expandAll());
        bind(NEXT_PROBLEM, e -> editor.gotoNextProblem(true), ks(KeyEvent.VK_F2, 0));
        bind(PREVIOUS_PROBLEM, e -> editor.gotoNextProblem(false), ks(KeyEvent.VK_F2, shift));
        int ctrlAlt = menu | alt;
        bind(ADD_CARET_ABOVE, e -> area.getMultiCaret().addCaretVertically(true), ks(KeyEvent.VK_UP, ctrlAlt));
        bind(ADD_CARET_BELOW, e -> area.getMultiCaret().addCaretVertically(false), ks(KeyEvent.VK_DOWN, ctrlAlt));
        bind(ADD_NEXT_OCCURRENCE, e -> area.getMultiCaret().addNextOccurrence(), ks(KeyEvent.VK_J, alt));
        bind(SELECT_ALL_OCCURRENCES, e -> area.getMultiCaret().selectAllOccurrences(),
                ks(KeyEvent.VK_J, ctrlAlt | shift));
        bind(ESCAPE, e -> editor.hideFindBar(), ks(KeyEvent.VK_ESCAPE, 0));
        bind(MACRO_TOGGLE_RECORD, e -> editor.getMacroManager().toggleRecording(), ks(KeyEvent.VK_R, menu | shift));
        bind(MACRO_PLAY, e -> editor.getMacroManager().playLast(), ks(KeyEvent.VK_E, menu | shift));
        bind(SPELL_NEXT, e -> editor.getSpellCheckManager().gotoNextMisspelling(true), ks(KeyEvent.VK_F7, 0));
        bind(SPELL_PREVIOUS, e -> editor.getSpellCheckManager().gotoNextMisspelling(false), ks(KeyEvent.VK_F7, shift));
        bind(SPELL_SUGGEST, e -> editor.getSpellCheckManager().showSuggestionsAtCaret(), ks(KeyEvent.VK_ENTER, alt));

        previousKeymap = area.getKeymap();
        Keymap km = JTextComponent.addKeymap(null, previousKeymap);
        typedAction = new TypedAction();
        km.setDefaultAction(typedAction);
        area.setKeymap(km);
    }

    /**
     * Sets the observer told about every typed character (before it is inserted); used to record macros.
     *
     * @param observer the observer, or {@code null}
     */
    public void setTypedObserver(java.util.function.Consumer<String> observer) {
        typedObserver = observer;
    }

    /**
     * Inserts text the way typing it would: auto-close, skip-over, dedent and multiple carets all apply.
     *
     * @param text the text
     */
    public void typeText(String text) {
        for (int i = 0; i < text.length(); i++) {
            typedAction.actionPerformed(new ActionEvent(area, ActionEvent.ACTION_PERFORMED, String.valueOf(text.charAt(i))));
        }
    }

    /** Removes all bindings installed by {@link #install()}. */
    public void uninstall() {
        InputMap im = area.getInputMap(JComponent.WHEN_FOCUSED);
        ActionMap am = area.getActionMap();
        for (KeyStroke k : boundKeys) {
            im.remove(k);
        }
        for (String name : boundActions) {
            am.remove(name);
        }
        boundKeys.clear();
        boundActions.clear();
        if (previousKeymap != null) {
            area.setKeymap(previousKeymap);
            previousKeymap = null;
        }
    }

    private static KeyStroke ks(int code, int modifiers) {
        return KeyStroke.getKeyStroke(code, modifiers);
    }

    private void bind(String name, Consumer<ActionEvent> body, KeyStroke... keys) {
        Action a = new AbstractAction(name) {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                body.accept(e);
            }
        };
        area.getActionMap().put(name, a);
        boundActions.add(name);
        InputMap im = area.getInputMap(JComponent.WHEN_FOCUSED);
        for (KeyStroke k : keys) {
            im.put(k, name);
            boundKeys.add(k);
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean editable() {
        if (!area.isEditable() || !area.isEnabled()) {
            Toolkit.getDefaultToolkit().beep();
            return false;
        }
        return true;
    }

    /** Lines covered by the selection; a selection ending at column 0 excludes that line. */
    private int[] selectedLineRange() {
        int s = area.getSelectionStart();
        int e = area.getSelectionEnd();
        int l0 = area.lineOf(s);
        int l1 = area.lineOf(e);
        if (e > s && l1 > l0 && e == area.lineStart(l1)) {
            l1--;
        }
        return new int[] {l0, l1};
    }

    private List<String> lines(int l0, int l1) {
        List<String> out = new ArrayList<>();
        for (int l = l0; l <= l1; l++) {
            out.add(area.lineText(l));
        }
        return out;
    }

    /** Replaces lines l0..l1 with new content; returns the per-line length deltas. */
    private int[] replaceLines(int l0, int l1, List<String> newLines) {
        List<String> old = lines(l0, l1);
        int[] deltas = new int[old.size()];
        for (int i = 0; i < deltas.length; i++) {
            deltas[i] = newLines.get(i).length() - old.get(i).length();
        }
        String oldText = String.join("\n", old);
        String newText = String.join("\n", newLines);
        if (!oldText.equals(newText)) {
            int start = area.lineStart(l0);
            area.replaceRange(newText, start, start + oldText.length());
        }
        return deltas;
    }

    // ------------------------------------------------------------------ typing

    /** Default key-typed action: auto-close, skip-over, dedent on '}', overwrite mode. */
    private final class TypedAction extends AbstractAction {
        private static final long serialVersionUID = 1L;

        @Override
        public void actionPerformed(ActionEvent e) {
            String s = e.getActionCommand();
            if (s == null || s.isEmpty() || !area.isEditable() || !area.isEnabled()) {
                return;
            }
            int mods = e.getModifiers();
            boolean ctrl = (mods & ActionEvent.CTRL_MASK) != 0;
            boolean altKey = (mods & ActionEvent.ALT_MASK) != 0;
            boolean meta = (mods & ActionEvent.META_MASK) != 0;
            boolean mac = System.getProperty("os.name", "").toLowerCase().contains("mac");
            if (meta || (!mac && ctrl != altKey)) {
                return; // shortcut, not text (Ctrl+Alt is AltGr on Windows and is printable)
            }
            char c = s.charAt(0);
            if (c < 0x20 || c == 0x7F) {
                return;
            }
            if (typedObserver != null) {
                typedObserver.accept(s);
            }
            if (area.getMultiCaret().hasSecondary()) {
                area.getMultiCaret().type(s);
                return;
            }
            if (s.length() > 1) {
                area.replaceSelection(s);
                return;
            }
            typed(c);
        }
    }

    private void typed(char c) {
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        boolean hasSel = selStart != selEnd;
        int dot = area.getCaretPosition();
        boolean auto = area.isAutoCloseBrackets();
        int pairIdx = PAIR_OPEN.indexOf(c);

        if (auto && hasSel && pairIdx >= 0) {
            String inner = area.getSelectedText();
            char close = PAIR_CLOSE.charAt(pairIdx);
            area.runAsSingleEdit(() -> area.replaceSelection(c + inner + close));
            area.select(selStart + 1, selStart + 1 + inner.length());
            return;
        }
        if (auto && !hasSel && PAIR_CLOSE.indexOf(c) >= 0 && area.charAt(dot) == c) {
            boolean quote = c == '"' || c == '\'';
            if (!quote || isInsideLiteralAt(dot)) {
                area.setCaretPosition(dot + 1);
                return;
            }
        }
        if (c == '}' && !hasSel) {
            int line = area.lineOf(dot);
            int ls = area.lineStart(line);
            String before = area.textBetween(ls, dot);
            if (before.isBlank()) {
                int open = area.findUnmatchedOpen(dot, '{', '}');
                String indent = open >= 0
                        ? EditingLogic.leadingWhitespace(area.lineText(area.lineOf(open)))
                        : EditingLogic.dedent(before, area.getTabSize());
                if (!indent.equals(before)) {
                    area.runAsSingleEdit(() -> area.replaceRange(indent + "}", ls, dot));
                    area.setCaretPosition(ls + indent.length() + 1);
                    return;
                }
            }
        }
        if (auto && !hasSel && pairIdx >= 0) {
            char next = area.charAt(dot);
            boolean nextOk = next == '\0' || Character.isWhitespace(next) || ")]};,".indexOf(next) >= 0;
            boolean pair = nextOk;
            if (c == '"' || c == '\'') {
                char prev = area.charAt(dot - 1);
                TokenType before = dot > 0 ? area.getSyntaxHighlighter().tokenTypeAt(dot - 1) : null;
                if (Character.isLetterOrDigit(prev) || prev == '\\' || (before != null && before.isComment())
                        || isInsideLiteralAt(dot)) {
                    pair = false;
                }
            }
            if (pair) {
                area.replaceSelection(c + String.valueOf(PAIR_CLOSE.charAt(pairIdx)));
                area.setCaretPosition(dot + 1);
                return;
            }
        }
        if (area.isOverwriteMode() && !hasSel && dot < area.lineEnd(area.lineOf(dot))) {
            area.runAsSingleEdit(() -> area.replaceRange(String.valueOf(c), dot, dot + 1));
            area.setCaretPosition(dot + 1);
            return;
        }
        area.replaceSelection(String.valueOf(c));
    }

    /** True if both the character before and at {@code offset} belong to a string/char literal. */
    private boolean isInsideLiteralAt(int offset) {
        SyntaxHighlighter sh = area.getSyntaxHighlighter();
        TokenType before = offset > 0 ? sh.tokenTypeAt(offset - 1) : null;
        TokenType at = sh.tokenTypeAt(offset);
        boolean lit = before == TokenType.STRING || before == TokenType.CHAR;
        return lit && before == at;
    }

    // ------------------------------------------------------------------ commands

    private void insertBreak() {
        if (!editable()) {
            return;
        }
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        int line = area.lineOf(selStart);
        int ls = area.lineStart(line);
        String before = area.textBetween(ls, selStart);
        String unit = area.getIndentUnit();
        String indent = EditingLogic.newlineIndent(before, unit);
        int after = selEnd;
        int le = area.lineEnd(area.lineOf(selEnd));
        while (after < le && (area.charAt(after) == ' ' || area.charAt(after) == '\t')) {
            after++;
        }
        EditingLogic.CommentBreak comment = area.commentBreakAt(selStart);
        if (comment != null) {
            // inside /* */ or /** */: continue the comment with an aligned " * "
            int end = after;
            area.runAsSingleEdit(() -> area.replaceRange(comment.insert(), selStart, end));
            area.setCaretPosition(selStart + comment.caret());
            return;
        }
        String trimmed = before.stripTrailing();
        char prev = trimmed.isEmpty() ? '\0' : trimmed.charAt(trimmed.length() - 1);
        char next = area.charAt(after);
        boolean betweenPair = (prev == '{' && next == '}') || (prev == '(' && next == ')')
                || (prev == '[' && next == ']');
        String text = betweenPair
                ? "\n" + indent + "\n" + EditingLogic.leadingWhitespace(before)
                : "\n" + indent;
        int end = after;
        area.runAsSingleEdit(() -> area.replaceRange(text, selStart, end));
        area.setCaretPosition(selStart + 1 + indent.length());
    }

    private void indent() {
        if (!editable()) {
            return;
        }
        int[] r = selectedLineRange();
        boolean hasSel = area.getSelectionStart() != area.getSelectionEnd();
        if (hasSel && r[0] != r[1]
                || hasSel && area.getSelectionStart() == area.lineStart(r[0])
                   && area.getSelectionEnd() >= area.lineEnd(r[1]) && area.getSelectionEnd() > area.getSelectionStart()) {
            shiftLines(r, true);
            return;
        }
        if (area.isUseTabs()) {
            area.replaceSelection("\t");
        } else {
            int start = area.getSelectionStart();
            int ls = area.lineStart(area.lineOf(start));
            int col = EditingLogic.visualWidth(area.textBetween(ls, start), area.getTabSize());
            int n = area.getTabSize() - col % area.getTabSize();
            area.replaceSelection(" ".repeat(n));
        }
    }

    private void unindent() {
        if (!editable()) {
            return;
        }
        shiftLines(selectedLineRange(), false);
    }

    private void shiftLines(int[] r, boolean in) {
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        boolean hasSel = selStart != selEnd;
        List<String> old = lines(r[0], r[1]);
        List<String> changed = in
                ? EditingLogic.indentLines(old, area.getIndentUnit())
                : EditingLogic.unindentLines(old, area.getTabSize());
        int firstLineStart = area.lineStart(r[0]);
        int[][] holder = new int[1][];
        area.runAsSingleEdit(() -> holder[0] = replaceLines(r[0], r[1], changed));
        int[] d = holder[0];
        int total = Arrays.stream(d).sum();
        if (hasSel) {
            int ns = selStart == firstLineStart ? selStart : Math.max(firstLineStart, selStart + d[0]);
            area.select(ns, Math.max(ns, selEnd + total));
        } else {
            area.setCaretPosition(Math.max(firstLineStart, selStart + d[0]));
        }
    }

    private void toggleComment() {
        if (!editable()) {
            return;
        }
        String prefix = area.getSyntaxHighlighter().getLexer().lineCommentPrefix();
        if (prefix == null) {
            Toolkit.getDefaultToolkit().beep();
            return;
        }
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        boolean hasSel = selStart != selEnd;
        int[] r = selectedLineRange();
        List<String> changed = EditingLogic.toggleLineComment(lines(r[0], r[1]), prefix);
        int[][] holder = new int[1][];
        area.runAsSingleEdit(() -> holder[0] = replaceLines(r[0], r[1], changed));
        if (hasSel) {
            area.select(area.lineStart(r[0]), area.lineEnd(r[1]));
        } else {
            area.setCaretPosition(Math.max(area.lineStart(r[0]), selStart + holder[0][0]));
        }
    }

    private void duplicate() {
        if (!editable()) {
            return;
        }
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        if (selStart != selEnd) {
            String text = area.getSelectedText();
            area.runAsSingleEdit(() -> area.insert(text, selEnd));
            area.select(selEnd, selEnd + text.length());
        } else {
            int line = area.lineOf(selStart);
            String text = area.lineText(line);
            int le = area.lineEnd(line);
            area.runAsSingleEdit(() -> area.insert("\n" + text, le));
            area.setCaretPosition(selStart + text.length() + 1);
        }
    }

    private void moveLines(int dir) {
        if (!editable()) {
            return;
        }
        int[] r = selectedLineRange();
        int last = area.getLineCount() - 1;
        if ((dir < 0 && r[0] == 0) || (dir > 0 && r[1] >= last)) {
            return;
        }
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        boolean hasSel = selStart != selEnd;
        String block = String.join("\n", lines(r[0], r[1]));
        int shift;
        if (dir < 0) {
            String prev = area.lineText(r[0] - 1);
            int start = area.lineStart(r[0] - 1);
            int end = area.lineEnd(r[1]);
            area.runAsSingleEdit(() -> area.replaceRange(block + "\n" + prev, start, end));
            shift = -(prev.length() + 1);
        } else {
            String next = area.lineText(r[1] + 1);
            int start = area.lineStart(r[0]);
            int end = area.lineEnd(r[1] + 1);
            area.runAsSingleEdit(() -> area.replaceRange(next + "\n" + block, start, end));
            shift = next.length() + 1;
        }
        if (hasSel) {
            area.select(selStart + shift, selEnd + shift);
        } else {
            area.setCaretPosition(selStart + shift);
        }
    }

    private void deleteLines() {
        if (!editable()) {
            return;
        }
        int[] r = selectedLineRange();
        int last = area.getLineCount() - 1;
        int col = area.getCaretPosition() - area.lineStart(area.lineOf(area.getCaretPosition()));
        int start = area.lineStart(r[0]);
        int end;
        if (r[1] < last) {
            end = area.lineStart(r[1] + 1);
        } else {
            end = area.lineEnd(r[1]);
            if (r[0] > 0) {
                start = area.lineEnd(r[0] - 1);
            }
        }
        int s = start;
        int e = end;
        area.runAsSingleEdit(() -> area.replaceRange("", s, e));
        int line = Math.min(r[0], area.getLineCount() - 1);
        int ls = area.lineStart(line);
        area.setCaretPosition(Math.min(ls + col, area.lineEnd(line)));
    }

    private void backspace(ActionEvent e) {
        if (!editable()) {
            return;
        }
        int selStart = area.getSelectionStart();
        int selEnd = area.getSelectionEnd();
        int dot = area.getCaretPosition();
        if (selStart == selEnd && dot > 0) {
            char prev = area.charAt(dot - 1);
            char next = area.charAt(dot);
            int pi = PAIR_OPEN.indexOf(prev);
            if (area.isAutoCloseBrackets() && pi >= 0 && PAIR_CLOSE.charAt(pi) == next) {
                area.runAsSingleEdit(() -> area.replaceRange("", dot - 1, dot + 1));
                return;
            }
            if (!area.isUseTabs()) {
                int ls = area.lineStart(area.lineOf(dot));
                String before = area.textBetween(ls, dot);
                if (!before.isEmpty() && before.chars().allMatch(ch -> ch == ' ') && before.length() > 1) {
                    int tab = area.getTabSize();
                    int n = before.length() % tab == 0 ? tab : before.length() % tab;
                    int from = dot - Math.min(n, before.length());
                    area.runAsSingleEdit(() -> area.replaceRange("", from, dot));
                    return;
                }
            }
        }
        if (defaultBackspace != null) {
            defaultBackspace.actionPerformed(e);
        }
    }

    private void smartHome(boolean select) {
        int dot = area.getCaretPosition();
        int line = area.lineOf(dot);
        int ls = area.lineStart(line);
        int first = ls + EditingLogic.leadingWhitespace(area.lineText(line)).length();
        int target = dot == first ? ls : first;
        if (select) {
            area.moveCaretPosition(target);
        } else {
            area.setCaretPosition(target);
        }
    }

    private void toggleFoldAtCaret() {
        FoldModel fm = area.getFoldModel();
        int line = area.lineOf(area.getCaretPosition());
        if (fm.regionAt(line) != null) {
            fm.toggle(line);
            return;
        }
        FoldModel.FoldRegion best = null;
        for (FoldModel.FoldRegion r : fm.getRegions()) {
            if (r.startLine() > line) {
                break;
            }
            if (r.endLine() >= line && (best == null || r.startLine() > best.startLine())) {
                best = r;
            }
        }
        if (best != null) {
            fm.collapse(best.startLine());
        }
    }
}
