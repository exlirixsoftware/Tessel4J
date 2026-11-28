package net.tessel.laf.components.code;

import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Element;
import javax.swing.text.Segment;

/**
 * Incremental syntax highlighter: keeps a per-line token cache for a {@link Document}.
 *
 * <p>Highlighting never modifies the document (no attribute changes), so it cannot create
 * undo edits and cannot cause flicker; the view paints tokens straight from this cache and
 * listeners are told which lines need repainting.</p>
 *
 * <p>Incremental strategy: every line remembers the lexer state at its start and end. After
 * an edit, lines are re-lexed from the first changed line until a line's start state equals
 * the state it had before (the state has stabilised) — usually just one line. If that does
 * not happen within a small synchronous budget, the remainder is invalidated and re-lexed by
 * a background {@link SwingWorker} working on a text snapshot. Lines that are painted before
 * the background pass reaches them are lexed on demand (the visible region first).</p>
 *
 * <p>All public methods must be called on the Event Dispatch Thread.</p>
 */
public final class SyntaxHighlighter {

    /** Callback for lines whose tokens changed. */
    @FunctionalInterface
    public interface Listener {
        /**
         * Called on the EDT when tokens of a line range changed.
         *
         * @param firstLine first affected line (inclusive)
         * @param lastLine  last affected line (inclusive)
         */
        void linesChanged(int firstLine, int lastLine);
    }

    private static final int SYNC_EDIT_BUDGET = 1_000;
    private static final int SYNC_PAINT_LIMIT = 3_000;
    private static final int CHUNK_LINES = 2_000;
    private static final Token[] NO_TOKENS = new Token[0];

    private static final class LineData {
        int startState;
        int endState;
        Token[] tokens;
        char[] braces;
    }

    private record Chunk(int firstLine, List<LineData> data) {
    }

    private Lexer lexer;
    private Document document;
    private final List<LineData> lines = new ArrayList<>();
    private int validUpTo;
    private int initialState = Lexer.INITIAL_STATE;
    private long version;
    private LexWorker worker;
    private final Timer restartTimer;
    private final List<Listener> listeners = new ArrayList<>();
    private final Segment segment = new Segment();
    private final DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            onDocumentChange(e);
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            onDocumentChange(e);
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // attribute changes do not affect tokens
        }
    };

    /**
     * Creates a highlighter with the given lexer. Call {@link #install(Document)} to attach it.
     *
     * @param lexer the lexer
     */
    public SyntaxHighlighter(Lexer lexer) {
        this.lexer = Objects.requireNonNull(lexer);
        restartTimer = new Timer(250, e -> startWorkerIfNeeded());
        restartTimer.setRepeats(false);
    }

    /**
     * Attaches the highlighter to a document (detaching from any previous one) and schedules
     * a full background highlight.
     *
     * @param doc the document
     */
    public void install(Document doc) {
        uninstall();
        document = Objects.requireNonNull(doc);
        document.addDocumentListener(documentListener);
        rebuild();
    }

    /** Detaches from the current document and stops background work. */
    public void uninstall() {
        cancelWorker();
        restartTimer.stop();
        if (document != null) {
            document.removeDocumentListener(documentListener);
            document = null;
        }
        lines.clear();
        validUpTo = 0;
    }

    /** Stops all work and removes listeners. The highlighter cannot be reused afterwards. */
    public void dispose() {
        uninstall();
        listeners.clear();
    }

    /**
     * Replaces the lexer and re-highlights the whole document.
     *
     * @param newLexer the lexer
     */
    public void setLexer(Lexer newLexer) {
        this.lexer = Objects.requireNonNull(newLexer);
        if (document != null) {
            rebuild();
        }
    }

    /**
     * Sets the lexer state used for the first line (normally {@link Lexer#INITIAL_STATE}). Used
     * when a document holds an excerpt of another one, e.g. a fold preview that starts inside a
     * block comment. Re-highlights the document.
     *
     * @param state the start state of line 0
     */
    public void setInitialState(int state) {
        if (state != initialState) {
            initialState = state;
            if (document != null) {
                rebuild();
            }
        }
    }

    /**
     * Returns the lexer state at the start of a line, lexing up to it if needed.
     *
     * @param line zero-based line
     * @return the start state, or the initial state if the line is out of range
     */
    public int getStartState(int line) {
        if (document == null || line <= 0 || line >= lines.size()) {
            return initialState;
        }
        getTokens(line);
        return line < validUpTo ? lines.get(line).startState : initialState;
    }

    /**
     * Returns the active lexer.
     *
     * @return the lexer
     */
    public Lexer getLexer() {
        return lexer;
    }

    /**
     * Adds a listener.
     *
     * @param l the listener
     */
    public void addListener(Listener l) {
        listeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a listener.
     *
     * @param l the listener
     */
    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /**
     * Returns the number of leading lines whose tokens are known to be correct.
     *
     * @return the count of valid lines
     */
    public int getValidLineCount() {
        return validUpTo;
    }

    /**
     * Returns whether the whole document has been highlighted.
     *
     * @return {@code true} if every line is valid
     */
    public boolean isComplete() {
        return validUpTo >= lines.size();
    }

    /**
     * Returns the tokens of a line, lexing it on demand. Offsets are relative to the line
     * start. The returned array must not be modified.
     *
     * @param line zero-based line index
     * @return the tokens (empty for an empty or out-of-range line)
     */
    public Token[] getTokens(int line) {
        if (document == null || line < 0 || line >= lines.size()) {
            return NO_TOKENS;
        }
        if (line < validUpTo) {
            return lines.get(line).tokens;
        }
        if (line - validUpTo <= SYNC_PAINT_LIMIT) {
            int state = validUpTo == 0 ? initialState : lines.get(validUpTo - 1).endState;
            for (int i = validUpTo; i <= line; i++) {
                LineData d = lexLine(i, state);
                lines.set(i, d);
                state = d.endState;
            }
            validUpTo = line + 1;
            return lines.get(line).tokens;
        }
        // Far beyond the valid region: lex provisionally so the visible region shows colours
        // immediately; the background pass will correct it.
        LineData d = lines.get(line);
        if (d.tokens == null) {
            LineData prev = line > 0 ? lines.get(line - 1) : null;
            int state = prev != null && prev.tokens != null ? prev.endState : initialState;
            d = lexLine(line, state);
            lines.set(line, d);
        }
        scheduleBackground();
        return d.tokens;
    }

    /**
     * Returns the sequence of curly braces (&#123; and &#125;) on a line that are real
     * code (not inside strings or comments), or {@code null} if the line is not yet valid.
     *
     * @param line zero-based line index
     * @return the braces in order, possibly empty, or {@code null}
     */
    public char[] getBraces(int line) {
        if (line < 0 || line >= validUpTo) {
            return null;
        }
        return lines.get(line).braces;
    }

    /**
     * Returns the token type at a document offset.
     *
     * @param offset document offset
     * @return the type, or {@code null} if the offset is a line end / out of range
     */
    public TokenType tokenTypeAt(int offset) {
        if (document == null || offset < 0 || offset >= document.getLength()) {
            return null;
        }
        Element root = document.getDefaultRootElement();
        int line = root.getElementIndex(offset);
        int col = offset - root.getElement(line).getStartOffset();
        Token[] tokens = getTokens(line);
        int lo = 0;
        int hi = tokens.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Token t = tokens[mid];
            if (col < t.start()) {
                hi = mid - 1;
            } else if (col >= t.end()) {
                lo = mid + 1;
            } else {
                return t.type();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ internals

    private void rebuild() {
        cancelWorker();
        version++;
        lines.clear();
        int n = document.getDefaultRootElement().getElementCount();
        for (int i = 0; i < n; i++) {
            lines.add(new LineData());
        }
        validUpTo = 0;
        fire(0, Math.max(0, n - 1));
        scheduleBackground();
    }

    private void onDocumentChange(DocumentEvent e) {
        version++;
        cancelWorker();
        Element root = document.getDefaultRootElement();
        DocumentEvent.ElementChange ec = e.getChange(root);
        int first;
        int lastChanged;
        if (ec == null) {
            first = root.getElementIndex(e.getOffset());
            lastChanged = first;
            if (first < lines.size()) {
                lines.get(first).tokens = first < validUpTo ? lines.get(first).tokens : null;
            }
        } else {
            int idx = ec.getIndex();
            int removed = ec.getChildrenRemoved().length;
            int added = ec.getChildrenAdded().length;
            int end = Math.min(lines.size(), idx + removed);
            lines.subList(Math.min(idx, lines.size()), end).clear();
            List<LineData> fresh = new ArrayList<>(added);
            for (int k = 0; k < added; k++) {
                fresh.add(new LineData());
            }
            lines.addAll(Math.min(idx, lines.size()), fresh);
            if (validUpTo > idx) {
                validUpTo = validUpTo >= idx + removed ? validUpTo - removed + added : idx;
            }
            first = idx;
            lastChanged = idx + Math.max(added, 1) - 1;
        }
        if (lines.size() != root.getElementCount()) {
            // Defensive resynchronisation; should not happen with standard documents.
            rebuild();
            return;
        }
        if (first >= validUpTo) {
            if (first < lines.size()) {
                lines.get(first).tokens = null;
            }
            fire(first, lastChanged);
            scheduleBackground();
            return;
        }
        int state = first == 0 ? initialState : lines.get(first - 1).endState;
        int i = first;
        int budget = SYNC_EDIT_BUDGET;
        boolean stable = false;
        while (i < lines.size()) {
            if (i > lastChanged && i < validUpTo && lines.get(i).tokens != null
                    && lines.get(i).startState == state) {
                stable = true;
                break;
            }
            if (budget-- <= 0) {
                break;
            }
            LineData d = lexLine(i, state);
            lines.set(i, d);
            state = d.endState;
            i++;
        }
        if (!stable) {
            validUpTo = Math.min(validUpTo, i);
            if (i >= lines.size()) {
                validUpTo = lines.size();
            } else {
                validUpTo = i;
                for (int k = i; k < lines.size(); k++) {
                    LineData d = lines.get(k);
                    if (d.tokens == null) {
                        break;
                    }
                    d.tokens = null;
                }
                scheduleBackground();
            }
        }
        fire(first, stable ? i - 1 : lines.size() - 1);
    }

    private LineData lexLine(int line, int startState) {
        Element el = document.getDefaultRootElement().getElement(line);
        int start = el.getStartOffset();
        int end = Math.min(el.getEndOffset() - 1, document.getLength());
        try {
            document.getText(start, Math.max(0, end - start), segment);
        } catch (BadLocationException ex) {
            segment.array = new char[0];
            segment.offset = 0;
            segment.count = 0;
        }
        return lex(lexer, segment, startState);
    }

    private static LineData lex(Lexer lexer, CharSequence text, int startState) {
        LexResult r = lexer.tokenizeLine(text, startState);
        LineData d = new LineData();
        d.startState = startState;
        d.endState = r.endState();
        d.tokens = r.tokens().isEmpty() ? NO_TOKENS : r.tokens().toArray(NO_TOKENS);
        StringBuilder braces = null;
        for (Token t : d.tokens) {
            if (t.type() == TokenType.BRACKET) {
                char c = text.charAt(t.start());
                if (c == '{' || c == '}') {
                    if (braces == null) {
                        braces = new StringBuilder(4);
                    }
                    braces.append(c);
                }
            }
        }
        d.braces = braces == null ? new char[0] : braces.toString().toCharArray();
        return d;
    }

    private void fire(int first, int last) {
        for (Listener l : List.copyOf(listeners)) {
            l.linesChanged(first, last);
        }
    }

    private void scheduleBackground() {
        if (worker == null && validUpTo < lines.size()) {
            restartTimer.restart();
        }
    }

    private void startWorkerIfNeeded() {
        if (document == null || worker != null || validUpTo >= lines.size()) {
            return;
        }
        Element root = document.getDefaultRootElement();
        int startLine = validUpTo;
        int startOffset = root.getElement(startLine).getStartOffset();
        String text;
        try {
            text = document.getText(startOffset, document.getLength() - startOffset);
        } catch (BadLocationException ex) {
            return;
        }
        int startState = startLine == 0 ? initialState : lines.get(startLine - 1).endState;
        worker = new LexWorker(lexer, text, startLine, startState, version, lines.size());
        worker.execute();
    }

    private void cancelWorker() {
        if (worker != null) {
            worker.cancel(false);
            worker = null;
        }
    }

    /** Background pass over a text snapshot. */
    private final class LexWorker extends SwingWorker<Void, Chunk> {
        private final Lexer workLexer;
        private final String text;
        private final int startLine;
        private final int startState;
        private final long workVersion;
        private final int lineCount;

        LexWorker(Lexer lexer, String text, int startLine, int startState, long version, int lineCount) {
            this.workLexer = lexer;
            this.text = text;
            this.startLine = startLine;
            this.startState = startState;
            this.workVersion = version;
            this.lineCount = lineCount;
        }

        @Override
        protected Void doInBackground() {
            int state = startState;
            int pos = 0;
            int line = startLine;
            List<LineData> batch = new ArrayList<>(CHUNK_LINES);
            int batchStart = line;
            while (line < lineCount && !isCancelled()) {
                int nl = text.indexOf('\n', pos);
                int end = nl < 0 ? text.length() : nl;
                LineData d = lex(workLexer, CharBuffer.wrap(text, pos, end), state);
                state = d.endState;
                batch.add(d);
                line++;
                pos = end + 1;
                if (batch.size() == CHUNK_LINES) {
                    publish(new Chunk(batchStart, batch));
                    batch = new ArrayList<>(CHUNK_LINES);
                    batchStart = line;
                }
                if (nl < 0) {
                    break;
                }
            }
            if (!batch.isEmpty() && !isCancelled()) {
                publish(new Chunk(batchStart, batch));
            }
            return null;
        }

        @Override
        protected void process(List<Chunk> chunks) {
            if (worker != this || workVersion != version || isCancelled()) {
                return;
            }
            for (Chunk c : chunks) {
                int first = c.firstLine();
                if (first > validUpTo) {
                    continue;
                }
                int n = c.data().size();
                for (int k = 0; k < n && first + k < lines.size(); k++) {
                    if (first + k >= validUpTo) {
                        lines.set(first + k, c.data().get(k));
                    }
                }
                int newValid = Math.min(lines.size(), first + n);
                if (newValid > validUpTo) {
                    validUpTo = newValid;
                }
                fire(first, first + n - 1);
            }
        }

        @Override
        protected void done() {
            if (worker == this) {
                worker = null;
                scheduleBackground();
            }
        }
    }
}
