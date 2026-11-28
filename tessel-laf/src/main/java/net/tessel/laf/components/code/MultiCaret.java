package net.tessel.laf.components.code;

import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.Document;
import javax.swing.text.Position;
import javax.swing.text.Utilities;

/**
 * Multiple carets (multi-line editing) for a {@link CodeTextArea}.
 *
 * <p>The text area's normal Swing caret is the <em>primary</em> caret; this class keeps any
 * number of <em>secondary</em> carets, each with its own selection, anchored with document
 * {@link Position}s so they follow edits. While secondary carets exist:</p>
 * <ul>
 *   <li>typing, Backspace, Delete, Enter (with auto-indent), Tab, cut, copy and paste act at
 *       every caret; consecutive typing at all carets is one undo step;</li>
 *   <li>arrow keys, Home/End and word moves (with or without Shift) move every caret;</li>
 *   <li>pasting text with exactly one line per caret puts one line at each caret;</li>
 *   <li>Esc, a plain mouse click or any other command returns to a single caret.</li>
 * </ul>
 * <p>Carets that meet are merged. Must be used on the Event Dispatch Thread.</p>
 */
public final class MultiCaret {

    /** Upper bound for carets created by "select all occurrences". */
    public static final int MAX_CARETS = 10_000;

    /** A caret: {@code dot} is where the caret is, {@code mark} the other end of its selection. */
    record Sel(int dot, int mark, boolean primary) {
        int start() {
            return Math.min(dot, mark);
        }

        int end() {
            return Math.max(dot, mark);
        }

        boolean empty() {
            return dot == mark;
        }
    }

    /** A replacement of {@code [start, end)} by {@code text}; the caret ends {@code caret} chars into it. */
    private record Change(int start, int end, String text, int caret) {
    }

    private final CodeTextArea area;
    private final List<Position[]> secondary = new ArrayList<>();
    private final List<ChangeListener> listeners = new ArrayList<>();
    private boolean painting;

    MultiCaret(CodeTextArea area) {
        this.area = area;
    }

    // ------------------------------------------------------------------ state

    /**
     * Returns the number of carets including the primary one.
     *
     * @return at least 1
     */
    public int getCaretCount() {
        return secondary.size() + 1;
    }

    /**
     * Returns whether there are secondary carets.
     *
     * @return {@code true} in multi-caret mode
     */
    public boolean hasSecondary() {
        return !secondary.isEmpty();
    }

    /**
     * Returns all carets in document order as {@code {dot, mark}} pairs, primary included.
     *
     * @return the carets
     */
    public List<int[]> getCarets() {
        List<int[]> out = new ArrayList<>();
        for (Sel s : all()) {
            out.add(new int[] {s.dot(), s.mark()});
        }
        return out;
    }

    /** Removes all secondary carets. */
    public void clear() {
        if (!secondary.isEmpty()) {
            repaintSecondary();
            secondary.clear();
            fire();
        }
    }

    /**
     * Adds a secondary caret (merged with an existing caret at the same place).
     *
     * @param dot  caret offset
     * @param mark selection anchor (equal to {@code dot} for no selection)
     */
    public void addCaret(int dot, int mark) {
        List<Sel> list = new ArrayList<>(all());
        list.add(new Sel(clamp(dot), clamp(mark), false));
        apply(list);
    }

    /**
     * Adds a listener notified whenever carets are added, removed or moved by this class.
     *
     * @param l the listener
     */
    public void addChangeListener(ChangeListener l) {
        listeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a change listener.
     *
     * @param l the listener
     */
    public void removeChangeListener(ChangeListener l) {
        listeners.remove(l);
    }

    void dispose() {
        secondary.clear();
        listeners.clear();
    }

    private void fire() {
        ChangeEvent ev = new ChangeEvent(this);
        for (ChangeListener l : List.copyOf(listeners)) {
            l.stateChanged(ev);
        }
    }

    private int clamp(int offset) {
        return Math.max(0, Math.min(offset, area.getDocument().getLength()));
    }

    /** All carets sorted by position, overlapping ones merged. */
    List<Sel> all() {
        List<Sel> list = new ArrayList<>(secondary.size() + 1);
        list.add(new Sel(area.getCaret().getDot(), area.getCaret().getMark(), true));
        for (Position[] p : secondary) {
            list.add(new Sel(clamp(p[0].getOffset()), clamp(p[1].getOffset()), false));
        }
        return normalize(list);
    }

    /** Sorts carets and merges those that touch or overlap; the merged caret keeps primary status. */
    static List<Sel> normalize(List<Sel> list) {
        List<Sel> sorted = new ArrayList<>(list);
        sorted.sort((a, b) -> a.start() != b.start() ? Integer.compare(a.start(), b.start())
                : Integer.compare(a.end(), b.end()));
        List<Sel> out = new ArrayList<>(sorted.size());
        for (Sel s : sorted) {
            if (!out.isEmpty()) {
                Sel last = out.get(out.size() - 1);
                boolean overlap = s.start() < last.end() || s.start() == last.start()
                        || (s.empty() && s.dot() == last.end()) || (last.empty() && last.dot() == s.start());
                if (overlap) {
                    int start = Math.min(last.start(), s.start());
                    int end = Math.max(last.end(), s.end());
                    boolean forward = last.dot() >= last.mark();
                    boolean primary = last.primary() || s.primary();
                    out.set(out.size() - 1, forward ? new Sel(end, start, primary) : new Sel(start, end, primary));
                    continue;
                }
            }
            out.add(s);
        }
        return out;
    }

    /** Makes {@code list} the current set of carets. */
    private void apply(List<Sel> list) {
        List<Sel> sels = normalize(list);
        Sel primary = sels.stream().filter(Sel::primary).findFirst().orElse(sels.get(sels.size() - 1));
        repaintSecondary();
        secondary.clear();
        Document doc = area.getDocument();
        for (Sel s : sels) {
            if (s == primary) {
                continue;
            }
            try {
                secondary.add(new Position[] {doc.createPosition(s.dot()), doc.createPosition(s.mark())});
            } catch (BadLocationException e) {
                // offset outside the document after clamping cannot happen
            }
        }
        area.getCaret().setDot(primary.mark());
        area.getCaret().moveDot(primary.dot());
        repaintSecondary();
        area.repaint();
        fire();
    }

    private static long signature(String op, List<Sel> sels) {
        long h = op.hashCode();
        for (Sel s : sels) {
            h = h * 31 + s.dot();
            h = h * 31 + s.mark();
        }
        return h;
    }

    // ------------------------------------------------------------------ editing at all carets

    /**
     * Replaces each caret's selection with the change computed for it, in one pass, and moves
     * every caret to the end of its inserted text.
     */
    private void edit(String op, boolean mergeable, Function<Sel, Change> changeFor) {
        if (!area.isEditable() || !area.isEnabled()) {
            area.getToolkit().beep();
            return;
        }
        List<Sel> sels = all();
        List<Change> changes = new ArrayList<>(sels.size());
        int prevEnd = 0;
        for (Sel s : sels) {
            Change c = changeFor.apply(s);
            int start = Math.max(c.start(), prevEnd);
            int end = Math.max(start, c.end());
            changes.add(new Change(start, end, c.text(), c.caret()));
            prevEnd = end;
        }
        EditorUndoManager um = area.getUndoManager();
        um.beginMultiEdit(mergeable, signature(op, sels));
        List<Sel> after = new ArrayList<>(sels.size());
        Document doc = area.getDocument();
        int shift = 0;
        try {
            for (int i = 0; i < changes.size(); i++) {
                Change c = changes.get(i);
                int s = c.start() + shift;
                if (c.end() > c.start()) {
                    doc.remove(s, c.end() - c.start());
                }
                if (!c.text().isEmpty()) {
                    doc.insertString(s, c.text(), null);
                }
                shift += c.text().length() - (c.end() - c.start());
                int dot = s + c.caret();
                after.add(new Sel(dot, dot, sels.get(i).primary()));
            }
        } catch (BadLocationException e) {
            area.getToolkit().beep();
        } finally {
            List<Sel> merged = normalize(after);
            um.endMultiEdit(mergeable, signature(op, merged));
            if (!merged.isEmpty()) {
                apply(merged);
            }
            area.notifyEdited();
        }
    }

    /**
     * Inserts text at every caret, replacing selections.
     *
     * @param text the text
     */
    public void type(String text) {
        edit("type", true, s -> new Change(s.start(), s.end(), text, text.length()));
    }

    /** Backspace at every caret: deletes the selection or the character before the caret. */
    public void backspace() {
        int len = area.getDocument().getLength();
        edit("backspace", true, s -> {
            if (!s.empty()) {
                return new Change(s.start(), s.end(), "", 0);
            }
            int from = s.dot() - 1;
            if (from > 0 && Character.isLowSurrogate(area.charAt(from))) {
                from--;
            }
            return from < 0 || s.dot() > len ? new Change(s.dot(), s.dot(), "", 0) : new Change(from, s.dot(), "", 0);
        });
    }

    /** Delete at every caret: deletes the selection or the character after the caret. */
    public void deleteForward() {
        int len = area.getDocument().getLength();
        edit("delete", true, s -> {
            if (!s.empty()) {
                return new Change(s.start(), s.end(), "", 0);
            }
            int to = Math.min(len, s.dot() + (Character.isHighSurrogate(area.charAt(s.dot())) ? 2 : 1));
            return new Change(s.dot(), to, "", 0);
        });
    }

    /**
     * Enter at every caret, keeping each line's indentation (one more level after '{') and
     * continuing block comments with {@code " * "}.
     */
    public void newline() {
        String unit = area.getIndentUnit();
        edit("newline", false, s -> {
            EditingLogic.CommentBreak comment = area.commentBreakAt(s.start());
            if (comment != null) {
                return new Change(s.start(), s.end(), comment.insert(), comment.caret());
            }
            int ls = area.lineStart(area.lineOf(s.start()));
            String indent = EditingLogic.newlineIndent(area.textBetween(ls, s.start()), unit);
            return new Change(s.start(), s.end(), "\n" + indent, 1 + indent.length());
        });
    }

    /** Tab at every caret: inserts a tab or spaces up to the next tab stop. */
    public void tab() {
        int tabSize = area.getTabSize();
        edit("tab", false, s -> {
            String ins;
            if (area.isUseTabs()) {
                ins = "\t";
            } else {
                int ls = area.lineStart(area.lineOf(s.start()));
                int col = EditingLogic.visualWidth(area.textBetween(ls, s.start()), tabSize);
                ins = " ".repeat(tabSize - col % tabSize);
            }
            return new Change(s.start(), s.end(), ins, ins.length());
        });
    }

    /**
     * Pastes text at every caret. If the text has exactly as many lines as there are carets,
     * each caret receives one line; otherwise every caret receives the whole text.
     *
     * @param text the text to paste
     */
    public void paste(String text) {
        String t = text.replace("\r\n", "\n").replace('\r', '\n');
        List<Sel> sels = all();
        String body = t.endsWith("\n") ? t.substring(0, t.length() - 1) : t;
        String[] lines = body.split("\n", -1);
        boolean distribute = lines.length == sels.size() && sels.size() > 1;
        int[] index = {0};
        edit("paste", false, s -> {
            String ins = distribute ? lines[index[0]++] : t;
            return new Change(s.start(), s.end(), ins, ins.length());
        });
    }

    /**
     * Returns the text of all non-empty selections joined by line breaks, in document order.
     *
     * @return the joined text, or {@code ""} if no caret has a selection
     */
    public String selectedText() {
        List<String> parts = new ArrayList<>();
        for (Sel s : all()) {
            if (!s.empty()) {
                parts.add(area.textBetween(s.start(), s.end()));
            }
        }
        return String.join("\n", parts);
    }

    private void copyToClipboard(boolean cut) {
        String text = selectedText();
        if (text.isEmpty()) {
            return;
        }
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        } catch (IllegalStateException e) {
            area.getToolkit().beep();
            return;
        }
        if (cut) {
            edit("cut", false, s -> new Change(s.start(), s.end(), "", 0));
        }
    }

    private void pasteFromClipboard() {
        try {
            Object data = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            if (data instanceof String s) {
                paste(s);
            }
        } catch (Exception e) {
            area.getToolkit().beep();
        }
    }

    // ------------------------------------------------------------------ navigation

    private enum Move { LEFT, RIGHT, UP, DOWN, HOME, END, WORD_LEFT, WORD_RIGHT }

    private void move(Move m, boolean select) {
        List<Sel> out = new ArrayList<>();
        for (Sel s : all()) {
            int dot;
            if (!select && !s.empty() && (m == Move.LEFT || m == Move.RIGHT)) {
                dot = m == Move.LEFT ? s.start() : s.end();
            } else {
                dot = target(m, s.dot());
            }
            out.add(new Sel(dot, select ? s.mark() : dot, s.primary()));
        }
        apply(out);
    }

    private int target(Move m, int dot) {
        int len = area.getDocument().getLength();
        int line = area.lineOf(dot);
        try {
            return switch (m) {
                case LEFT -> Math.max(0, dot - 1);
                case RIGHT -> Math.min(len, dot + 1);
                case HOME -> {
                    int ls = area.lineStart(line);
                    int first = ls + EditingLogic.leadingWhitespace(area.lineText(line)).length();
                    yield dot == first ? ls : first;
                }
                case END -> area.lineEnd(line);
                case WORD_LEFT -> dot == 0 ? 0 : Utilities.getPreviousWord(area, dot);
                case WORD_RIGHT -> dot >= len ? len : Utilities.getNextWord(area, dot);
                case UP, DOWN -> verticalTarget(dot, m == Move.UP ? -1 : 1);
            };
        } catch (BadLocationException e) {
            return dot;
        }
    }

    /** The offset one visible row above (-1) or below (+1) at the same x, or -1 if none. */
    private int verticalNeighbour(int dot, int dir) throws BadLocationException {
        Rectangle2D r = area.modelToView2D(dot);
        FoldModel folds = area.getFoldModel();
        int row = folds.lineToRow(area.lineOf(dot)) + dir;
        if (r == null || row < 0 || row >= folds.visibleRowCount(area.getLineCount())) {
            return -1;
        }
        int lh = area.getLineHeight();
        double y = area.getInsets().top + row * (double) lh + lh / 2.0;
        return area.viewToModel2D(new Point2D.Double(r.getX(), y));
    }

    private int verticalTarget(int dot, int dir) throws BadLocationException {
        int t = verticalNeighbour(dot, dir);
        if (t >= 0) {
            return t;
        }
        return dir < 0 ? 0 : area.getDocument().getLength();
    }

    /**
     * Adds a caret one line above the topmost caret, or below the bottommost one, at the same
     * horizontal position.
     *
     * @param above {@code true} for above
     * @return {@code true} if a caret was added
     */
    public boolean addCaretVertically(boolean above) {
        List<Sel> sels = all();
        Sel edge = above ? sels.get(0) : sels.get(sels.size() - 1);
        try {
            int t = verticalNeighbour(edge.dot(), above ? -1 : 1);
            if (t < 0) {
                area.getToolkit().beep();
                return false;
            }
            List<Sel> list = new ArrayList<>(sels);
            list.add(new Sel(t, t, false));
            apply(list);
            scrollTo(t);
            return true;
        } catch (BadLocationException e) {
            return false;
        }
    }

    private void scrollTo(int offset) {
        try {
            Rectangle2D r = area.modelToView2D(offset);
            if (r != null) {
                area.scrollRectToVisible(r.getBounds());
            }
        } catch (BadLocationException e) {
            // offset was clamped
        }
    }

    // ------------------------------------------------------------------ occurrences

    /** Selects the word at the primary caret if nothing is selected; returns the selected text. */
    private String primarySelectionOrWord() {
        int s = area.getSelectionStart();
        int e = area.getSelectionEnd();
        if (s != e) {
            return area.textBetween(s, e);
        }
        try {
            int ws = Utilities.getWordStart(area, area.getCaretPosition());
            int we = Utilities.getWordEnd(area, area.getCaretPosition());
            String word = area.textBetween(ws, we);
            if (word.isBlank()) {
                return null;
            }
            area.select(ws, we);
            fire();
            return null; // first press only selects the word
        } catch (BadLocationException ex) {
            return null;
        }
    }

    /**
     * Adds a caret at the next occurrence of the primary selection (case-sensitive, wrapping
     * around). With no selection, the word at the caret is selected first. The new caret
     * becomes the primary one.
     *
     * @return {@code true} if something was selected or added
     */
    public boolean addNextOccurrence() {
        if (area.getSelectionStart() == area.getSelectionEnd()) {
            primarySelectionOrWord();
            return area.getSelectionStart() != area.getSelectionEnd();
        }
        String needle = area.textBetween(area.getSelectionStart(), area.getSelectionEnd());
        List<Sel> sels = all();
        String text = area.getText();
        int from = sels.get(sels.size() - 1).end();
        int idx = nextFree(text, needle, from, sels);
        if (idx < 0) {
            area.getToolkit().beep();
            return false;
        }
        List<Sel> list = new ArrayList<>();
        for (Sel s : sels) {
            list.add(new Sel(s.dot(), s.mark(), false));
        }
        list.add(new Sel(idx + needle.length(), idx, true));
        apply(list);
        scrollTo(idx);
        return true;
    }

    private static int nextFree(String text, String needle, int from, List<Sel> taken) {
        int idx = text.indexOf(needle, from);
        if (idx < 0) {
            idx = text.indexOf(needle);
        }
        int guard = 0;
        while (idx >= 0 && guard++ < taken.size() + 1) {
            int i = idx;
            boolean used = taken.stream().anyMatch(s -> s.start() == i && s.end() == i + needle.length());
            if (!used) {
                return idx;
            }
            int next = text.indexOf(needle, idx + 1);
            idx = next >= 0 ? next : text.indexOf(needle);
            if (idx == i) {
                return -1;
            }
        }
        return -1;
    }

    /**
     * Puts a caret on every occurrence of the primary selection (or of the word at the caret),
     * up to {@link #MAX_CARETS}.
     *
     * @return the number of carets
     */
    public int selectAllOccurrences() {
        if (area.getSelectionStart() == area.getSelectionEnd()) {
            primarySelectionOrWord();
        }
        int ps = area.getSelectionStart();
        int pe = area.getSelectionEnd();
        if (ps == pe) {
            area.getToolkit().beep();
            return getCaretCount();
        }
        String needle = area.textBetween(ps, pe);
        String text = area.getText();
        List<Sel> list = new ArrayList<>();
        for (int i = text.indexOf(needle); i >= 0 && list.size() < MAX_CARETS; i = text.indexOf(needle, i + needle.length())) {
            list.add(new Sel(i + needle.length(), i, i == ps));
        }
        apply(list);
        return getCaretCount();
    }

    // ------------------------------------------------------------------ mouse

    /**
     * Adds a caret at a view point, or removes the caret that is already there.
     *
     * @param p a point in text-area coordinates
     */
    public void toggleCaretAt(Point p) {
        int offset = area.viewToModel2D(p);
        if (offset < 0) {
            return;
        }
        List<Sel> sels = all();
        List<Sel> rest = new ArrayList<>(sels);
        boolean removed = rest.removeIf(s -> s.empty() && s.dot() == offset);
        if (removed) {
            if (rest.isEmpty()) {
                return; // keep at least one caret
            }
            if (rest.stream().noneMatch(Sel::primary)) {
                Sel last = rest.remove(rest.size() - 1);
                rest.add(new Sel(last.dot(), last.mark(), true));
            }
            apply(rest);
        } else {
            rest.add(new Sel(offset, offset, false));
            apply(rest);
        }
    }

    /**
     * Rectangular (column) selection between two view points: one caret per visible row, each
     * selecting from the anchor's x to the current x (clamped to the line end).
     *
     * @param anchor  where the drag started
     * @param current the current mouse position
     */
    public void boxSelect(Point anchor, Point current) {
        int lh = area.getLineHeight();
        Insets ins = area.getInsets();
        FoldModel folds = area.getFoldModel();
        int rows = folds.visibleRowCount(area.getLineCount());
        int r0 = Math.max(0, Math.min(rows - 1, (anchor.y - ins.top) / lh));
        int r1 = Math.max(0, Math.min(rows - 1, (current.y - ins.top) / lh));
        List<Sel> list = new ArrayList<>();
        int step = r1 >= r0 ? 1 : -1;
        for (int row = r0; ; row += step) {
            double y = ins.top + row * (double) lh + lh / 2.0;
            int mark = area.viewToModel2D(new Point2D.Double(anchor.x, y));
            int dot = area.viewToModel2D(new Point2D.Double(current.x, y));
            list.add(new Sel(dot, mark, row == r1));
            if (row == r1) {
                break;
            }
        }
        apply(list);
    }

    // ------------------------------------------------------------------ key dispatch

    /**
     * Runs the multi-caret version of an editor action, if there is one.
     *
     * @param name the action name from the input map
     * @return {@code true} if the action was handled here
     */
    boolean perform(Object name) {
        if (!(name instanceof String n)) {
            return false;
        }
        switch (n) {
            case EditorActions.BACKSPACE, DefaultEditorKit.deletePrevCharAction -> backspace();
            case DefaultEditorKit.deleteNextCharAction -> deleteForward();
            case EditorActions.INSERT_BREAK, DefaultEditorKit.insertBreakAction -> newline();
            case EditorActions.INDENT, DefaultEditorKit.insertTabAction -> tab();
            case DefaultEditorKit.copyAction, "copy" -> copyToClipboard(false);
            case DefaultEditorKit.cutAction, "cut" -> copyToClipboard(true);
            case DefaultEditorKit.pasteAction, "paste" -> pasteFromClipboard();
            case DefaultEditorKit.backwardAction -> move(Move.LEFT, false);
            case DefaultEditorKit.forwardAction -> move(Move.RIGHT, false);
            case DefaultEditorKit.upAction -> move(Move.UP, false);
            case DefaultEditorKit.downAction -> move(Move.DOWN, false);
            case DefaultEditorKit.selectionBackwardAction -> move(Move.LEFT, true);
            case DefaultEditorKit.selectionForwardAction -> move(Move.RIGHT, true);
            case DefaultEditorKit.selectionUpAction -> move(Move.UP, true);
            case DefaultEditorKit.selectionDownAction -> move(Move.DOWN, true);
            case EditorActions.SMART_HOME, DefaultEditorKit.beginLineAction -> move(Move.HOME, false);
            case EditorActions.SMART_HOME_SELECT, DefaultEditorKit.selectionBeginLineAction -> move(Move.HOME, true);
            case DefaultEditorKit.endLineAction -> move(Move.END, false);
            case DefaultEditorKit.selectionEndLineAction -> move(Move.END, true);
            case DefaultEditorKit.previousWordAction -> move(Move.WORD_LEFT, false);
            case DefaultEditorKit.nextWordAction -> move(Move.WORD_RIGHT, false);
            case DefaultEditorKit.selectionPreviousWordAction -> move(Move.WORD_LEFT, true);
            case DefaultEditorKit.selectionNextWordAction -> move(Move.WORD_RIGHT, true);
            case EditorActions.ESCAPE -> clear();
            default -> {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns whether an action keeps secondary carets alive although it is not multi-caret
     * aware (undo, zoom, find, adding carets, ...).
     *
     * @param name the action name
     * @return {@code true} to keep the carets
     */
    static boolean keepsCarets(Object name) {
        if (!(name instanceof String n)) {
            return true; // typed characters (handled by the typed action)
        }
        return switch (n) {
            case EditorActions.UNDO, EditorActions.REDO, EditorActions.ZOOM_IN, EditorActions.ZOOM_OUT,
                 EditorActions.ZOOM_RESET, EditorActions.FIND, EditorActions.REPLACE,
                 EditorActions.TOGGLE_OVERWRITE, EditorActions.ADD_CARET_ABOVE, EditorActions.ADD_CARET_BELOW,
                 EditorActions.ADD_NEXT_OCCURRENCE, EditorActions.SELECT_ALL_OCCURRENCES -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ painting

    /** Paints the selection backgrounds of secondary carets (called before text is drawn). */
    void paintSelections(Graphics g) {
        if (secondary.isEmpty()) {
            return;
        }
        Rectangle clip = g.getClipBounds();
        int lh = area.getLineHeight();
        Insets ins = area.getInsets();
        int width = area.getWidth();
        g.setColor(area.getSelectionColor());
        for (Position[] p : secondary) {
            int s = Math.min(p[0].getOffset(), p[1].getOffset());
            int e = Math.max(p[0].getOffset(), p[1].getOffset());
            if (s == e) {
                continue;
            }
            try {
                Rectangle2D r0 = area.modelToView2D(clamp(s));
                Rectangle2D r1 = area.modelToView2D(clamp(e));
                if (r0 == null || r1 == null || (clip != null && (r1.getMaxY() < clip.y || r0.getY() > clip.getMaxY()))) {
                    continue;
                }
                if (r0.getY() == r1.getY()) {
                    g.fillRect((int) r0.getX(), (int) r0.getY(), (int) (r1.getX() - r0.getX()), lh);
                } else {
                    g.fillRect((int) r0.getX(), (int) r0.getY(), width - (int) r0.getX(), lh);
                    int midTop = (int) r0.getY() + lh;
                    if (r1.getY() > midTop) {
                        g.fillRect(ins.left, midTop, width, (int) r1.getY() - midTop);
                    }
                    g.fillRect(ins.left, (int) r1.getY(), (int) r1.getX() - ins.left, lh);
                }
            } catch (BadLocationException ex) {
                // stale position during an edit
            }
        }
    }

    /** Paints secondary carets in the primary caret's blink phase (called after text). */
    void paintCarets(Graphics g) {
        if (secondary.isEmpty() || !(area.getCaret() instanceof CodeCaret caret) || !caret.isVisible()) {
            return;
        }
        Rectangle clip = g.getClipBounds();
        for (Position[] p : secondary) {
            int dot = clamp(p[0].getOffset());
            Rectangle b = caret.caretBounds(dot);
            if (b != null && (clip == null || b.intersects(clip))) {
                caret.paintAt(g, dot);
            }
        }
    }

    /** Repaints the areas of all secondary carets (keeps them blinking with the primary). */
    void repaintSecondary() {
        if (painting || secondary.isEmpty() || !(area.getCaret() instanceof CodeCaret caret)) {
            return;
        }
        painting = true;
        try {
            for (Position[] p : secondary) {
                Rectangle b = caret.caretBounds(clamp(p[0].getOffset()));
                if (b != null) {
                    area.repaint(b);
                }
            }
        } finally {
            painting = false;
        }
    }

    /**
     * Returns the dots of the secondary carets (for tests and status displays).
     *
     * @return the offsets in no particular order
     */
    int[] secondaryDots() {
        return secondary.stream().mapToInt(p -> p[0].getOffset()).toArray();
    }

    @Override
    public String toString() {
        return "MultiCaret" + Arrays.toString(getCarets().stream().map(Arrays::toString).toArray());
    }
}
