package net.tessel.laf.components.code.spelling;

import java.awt.Color;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.Timer;
import net.tessel.laf.Tessel;
import net.tessel.laf.TesselStrings;
import net.tessel.laf.components.code.CodeEditor;
import net.tessel.laf.components.code.CodeTextArea;
import net.tessel.laf.components.code.ErrorStripModel;
import net.tessel.laf.components.code.LanguageRegistry;
import net.tessel.laf.components.code.MarkerSeverity;
import net.tessel.laf.components.code.Token;
import net.tessel.laf.components.code.TokenType;

/**
 * Spell checking for one {@link CodeEditor} ({@code editor.getSpellCheckManager()}). It is off until
 * {@link #setEnabled(boolean) setEnabled(true)}. Misspelled words get a wavy underline, with the word in the
 * tooltip; right-click one (or press Alt+Enter on it) for suggestions, "Ignore All" and "Add to Dictionary", and
 * F7 / Shift+F7 jump to the next / previous one.
 *
 * <pre>{@code
 * SpellCheckManager spelling = editor.getSpellCheckManager();
 * spelling.setEnabled(true);                                           // built-in English starter list
 * spelling.setSpellChecker(DictionarySpellChecker.discover(Locale.GERMAN).orElseThrow());
 * spelling.setOptions(spelling.getOptions().withCheckIdentifiers(true));
 * spelling.setUserDictionaryFile(Path.of("words.txt"));                // "Add to Dictionary" is saved there
 * spelling.addSpellCheckListener(m -> status.setText(m.getMisspellings().size() + " misspelled"));
 * }</pre>
 *
 * <p><b>What is checked</b> follows the lexer's tokens: comments (the free text of Javadoc, not its tags),
 * string and character literals, optionally identifiers, and everything in a plain-text document. See
 * {@link SpellCheckOptions}. The document is scanned in the background of the EDT, in slices, 400 ms after the
 * last edit; the underlines of the previous scan follow the text until then.</p>
 *
 * <p>Plug in another engine by implementing {@link SpellChecker}. Must be used on the Event Dispatch Thread.</p>
 */
public final class SpellCheckManager {

    private static final int DEBOUNCE_MS = 400;
    private static final long SLICE_NANOS = 8_000_000L;

    private final CodeEditor editor;
    private final CodeTextArea area;
    private final ErrorStripModel model = new ErrorStripModel();
    private final List<SpellCheckListener> listeners = new CopyOnWriteArrayList<>();
    private final Set<String> ignored = new HashSet<>();
    private final Timer debounce = new Timer(DEBOUNCE_MS, e -> startScan());
    private final Timer slicer = new Timer(1, e -> scanSlice());

    private SpellChecker checker;
    private SpellCheckOptions options = SpellCheckOptions.defaults();
    private Path userDictionary;
    private Color squiggleColor;
    private boolean enabled;
    private List<Misspelling> result = List.of();

    // state of a scan in progress
    private int scanLine;
    private int scanLines;
    private Map<Integer, List<ErrorStripModel.Marker>> scanMarkers;
    private List<Misspelling> scanResult;

    private final Runnable editListener = this::scheduleScan;
    private final PropertyChangeListener restartListener = e -> scheduleScan();
    private final PropertyChangeListener documentListener = e -> {
        model.install(SpellCheckManager.this.area.getDocument());
        scheduleScan();
    };
    private final MouseAdapter popupMouse = new MouseAdapter() {
        @Override
        public void mousePressed(MouseEvent e) {
            maybePopup(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            maybePopup(e);
        }
    };

    /**
     * Creates the manager of an editor. {@link CodeEditor} does this itself.
     *
     * @param editor the editor
     */
    public SpellCheckManager(CodeEditor editor) {
        this.editor = editor;
        this.area = editor.getTextArea();
        debounce.setRepeats(false);
    }

    // ------------------------------------------------------------------ settings

    /**
     * Returns whether spell checking is on.
     *
     * @return {@code true} if on
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Switches spell checking on or off.
     *
     * @param on {@code true} to underline misspelled words
     */
    public void setEnabled(boolean on) {
        if (on == enabled) {
            return;
        }
        enabled = on;
        if (on) {
            model.install(area.getDocument());
            area.addSquiggleModel(model);
            area.addEditListener(editListener);
            area.addPropertyChangeListener("document", documentListener);
            area.addMouseListener(popupMouse);
            editor.addPropertyChangeListener("language", restartListener);
            editor.addPropertyChangeListener("theme", restartListener);
            startScan();
        } else {
            detach();
            model.clear();
            result = List.of();
            fire();
        }
    }

    private void detach() {
        debounce.stop();
        slicer.stop();
        area.removeSquiggleModel(model);
        area.removeEditListener(editListener);
        area.removePropertyChangeListener("document", documentListener);
        area.removeMouseListener(popupMouse);
        editor.removePropertyChangeListener("language", restartListener);
        editor.removePropertyChangeListener("theme", restartListener);
    }

    /**
     * Returns the spell checker; the built-in English one until another is set.
     *
     * @return the checker
     */
    public SpellChecker getSpellChecker() {
        if (checker == null) {
            setSpellChecker(DictionarySpellChecker.english());
        }
        return checker;
    }

    /**
     * Sets the spell checker, for example {@code DictionarySpellChecker.discover(locale)} or an adapter for
     * another engine.
     *
     * @param newChecker the checker
     */
    public void setSpellChecker(SpellChecker newChecker) {
        checker = java.util.Objects.requireNonNull(newChecker);
        loadUserDictionary();
        scheduleScan();
    }

    /**
     * Returns the options.
     *
     * @return the options
     */
    public SpellCheckOptions getOptions() {
        return options;
    }

    /**
     * Sets what is checked.
     *
     * @param newOptions the options
     */
    public void setOptions(SpellCheckOptions newOptions) {
        options = java.util.Objects.requireNonNull(newOptions);
        scheduleScan();
    }

    /**
     * Sets the colour of the underline.
     *
     * @param color the colour, or {@code null} for the Tessel info colour (it follows the theme)
     */
    public void setSquiggleColor(Color color) {
        squiggleColor = color;
        scheduleScan();
    }

    /**
     * Keeps the user dictionary in a file: it is read now (if it exists) and rewritten whenever "Add to
     * Dictionary" adds a word. Needs a {@link DictionarySpellChecker}; applied again when the checker changes.
     *
     * @param file the UTF-8 file, one word per line, or {@code null} to stop
     */
    public void setUserDictionaryFile(Path file) {
        userDictionary = file;
        loadUserDictionary();
        scheduleScan();
    }

    private void loadUserDictionary() {
        if (userDictionary != null && checker instanceof DictionarySpellChecker d) {
            try {
                d.loadUserWords(userDictionary);
            } catch (IOException e) {
                System.getLogger(SpellCheckManager.class.getName()).log(System.Logger.Level.WARNING,
                        "could not read " + userDictionary, e);
            }
        }
    }

    /**
     * Adds a listener told when a scan finishes.
     *
     * @param l the listener
     */
    public void addSpellCheckListener(SpellCheckListener l) {
        listeners.add(l);
    }

    /**
     * Removes a listener.
     *
     * @param l the listener
     */
    public void removeSpellCheckListener(SpellCheckListener l) {
        listeners.remove(l);
    }

    private void fire() {
        for (SpellCheckListener l : listeners) {
            l.misspellingsChanged(this);
        }
    }

    // ------------------------------------------------------------------ results

    /**
     * Returns the misspellings of the last finished scan, in document order. The offsets belong to the text as
     * it was then; use {@link #checkNow()} for a result that is certain to match the text.
     *
     * @return a snapshot
     */
    public List<Misspelling> getMisspellings() {
        return result;
    }

    /**
     * Scans the whole document now and returns the result (the underlines are updated too). A large document
     * takes a moment; the automatic scan is split into slices instead.
     *
     * @return the misspellings in document order
     */
    public List<Misspelling> checkNow() {
        debounce.stop();
        slicer.stop();
        Map<Integer, List<ErrorStripModel.Marker>> markers = new LinkedHashMap<>();
        List<Misspelling> found = new ArrayList<>();
        int lines = area.getLineCount();
        for (int line = 0; line < lines; line++) {
            collect(line, markers, found);
        }
        publish(markers, found);
        return result;
    }

    /**
     * Returns the misspelled words of one line, checked now.
     *
     * @param line zero-based line
     * @return the misspellings in order; empty if checking is off or the line is fine
     */
    public List<Misspelling> misspellingsInLine(int line) {
        if (!enabled || line < 0 || line >= area.getLineCount()) {
            return List.of();
        }
        List<Misspelling> out = new ArrayList<>();
        String text = area.lineText(line);
        if (text.isBlank()) {
            return out;
        }
        int lineStart = area.lineStart(line);
        if (isPlainText()) {
            if (options.checkPlainText()) {
                check(text, 0, false, line, lineStart, out);
            }
            return out;
        }
        for (Token t : area.getSyntaxHighlighter().getTokens(line)) {
            TokenType type = t.type();
            boolean take;
            boolean string = false;
            if (type == TokenType.COMMENT) {
                take = options.checkComments();
            } else if (type == TokenType.STRING || type == TokenType.CHAR) {
                take = options.checkStrings();
                string = true;
            } else if (type == TokenType.IDENTIFIER || type == TokenType.TYPE) {
                take = options.checkIdentifiers();
            } else {
                take = false;
            }
            if (take && t.start() < text.length()) {
                CharSequence part = text.subSequence(t.start(), Math.min(text.length(), t.end()));
                check(part, t.start(), string, line, lineStart, out);
            }
        }
        return out;
    }

    private boolean isPlainText() {
        return LanguageRegistry.PLAIN_TEXT.equals(editor.getLanguage().name());
    }

    private void check(CharSequence segment, int segmentColumn, boolean string, int line, int lineStart,
                       List<Misspelling> out) {
        for (WordTokenizer.Word w : WordTokenizer.words(segment, options, string)) {
            if (isMisspelled(w.text())) {
                int column = segmentColumn + w.start();
                out.add(new Misspelling(line, column, lineStart + column, w.text()));
            }
        }
    }

    /**
     * Returns whether a word would be underlined: not ignored and not accepted by the spell checker.
     *
     * @param word the word
     * @return {@code true} if it is misspelled
     */
    public boolean isMisspelled(String word) {
        return !ignored.contains(word.toLowerCase(Locale.ROOT)) && !getSpellChecker().isCorrect(word);
    }

    /**
     * Returns the misspelled word at a document offset; the offset may be just after the word.
     *
     * @param offset the document offset
     * @return the misspelling, if there is one
     */
    public Optional<Misspelling> misspellingAt(int offset) {
        for (Misspelling m : misspellingsInLine(area.lineOf(offset))) {
            if (offset >= m.offset() && offset <= m.endOffset()) {
                return Optional.of(m);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ corrections

    /**
     * Suggests corrections for a misspelled word.
     *
     * @param word the word
     * @return up to {@link SpellCheckOptions#maxSuggestions()} suggestions, best first
     */
    public List<String> suggestions(String word) {
        return getSpellChecker().suggest(word, options.maxSuggestions());
    }

    /**
     * Replaces a misspelled word in the text (one undo step).
     *
     * @param m           the misspelling, as returned by this manager
     * @param replacement the new text
     * @return {@code false} if the text at that place is no longer the word
     */
    public boolean replace(Misspelling m, String replacement) {
        if (m.endOffset() > area.getDocument().getLength()
                || !area.textBetween(m.offset(), m.endOffset()).equals(m.word())) {
            return false;
        }
        area.runAsSingleEdit(() -> area.replaceRange(replacement, m.offset(), m.endOffset()));
        return true;
    }

    /**
     * Stops underlining a word (any capitalization) until the manager is disposed or
     * {@link #clearIgnoredWords()} is called.
     *
     * @param word the word
     */
    public void ignoreWord(String word) {
        ignored.add(word.toLowerCase(Locale.ROOT));
        scheduleScan();
    }

    /** Forgets the words ignored with {@link #ignoreWord(String)}. */
    public void clearIgnoredWords() {
        ignored.clear();
        scheduleScan();
    }

    /**
     * Adds a word to the user dictionary (or only ignores it when the spell checker cannot learn) and saves the
     * user dictionary file, if one is set.
     *
     * @param word the word
     */
    public void addToDictionary(String word) {
        SpellChecker c = getSpellChecker();
        if (c.canLearn()) {
            c.addWord(word);
            if (userDictionary != null && c instanceof DictionarySpellChecker d) {
                try {
                    d.saveUserWords(userDictionary);
                } catch (IOException e) {
                    System.getLogger(SpellCheckManager.class.getName()).log(System.Logger.Level.WARNING,
                            "could not write " + userDictionary, e);
                }
            }
        } else {
            ignored.add(word.toLowerCase(Locale.ROOT));
        }
        scheduleScan();
    }

    // ------------------------------------------------------------------ navigation and popup

    /**
     * Selects the next (or previous) misspelled word, wrapping around at the ends of the document.
     *
     * @param forward {@code true} for the next one
     * @return {@code false} if checking is off or nothing is misspelled
     */
    public boolean gotoNextMisspelling(boolean forward) {
        if (!enabled) {
            return false;
        }
        int caret = forward ? area.getSelectionEnd() : area.getSelectionStart();
        int lines = area.getLineCount();
        int startLine = area.lineOf(caret);
        for (int k = 0; k <= lines; k++) {
            int line = forward ? (startLine + k) % lines : ((startLine - k) % lines + lines) % lines;
            List<Misspelling> found = misspellingsInLine(line);
            Misspelling pick = null;
            if (forward) {
                for (Misspelling m : found) {
                    if (k > 0 && k < lines || m.offset() >= caret) {
                        pick = m;
                        break;
                    }
                }
                if (pick == null && k == lines && !found.isEmpty()) {
                    pick = found.get(0);
                }
            } else {
                for (int i = found.size() - 1; i >= 0; i--) {
                    Misspelling m = found.get(i);
                    if (k > 0 && k < lines || m.endOffset() <= caret) {
                        pick = m;
                        break;
                    }
                }
                if (pick == null && k == lines && !found.isEmpty()) {
                    pick = found.get(found.size() - 1);
                }
            }
            if (pick != null) {
                area.select(pick.offset(), pick.endOffset());
                return true;
            }
        }
        return false;
    }

    /** Shows the suggestions popup for the misspelled word at the caret (Alt+Enter), if there is one. */
    public void showSuggestionsAtCaret() {
        if (enabled) {
            misspellingAt(area.getCaretPosition()).ifPresent(m -> showPopup(m, null));
        }
    }

    private void maybePopup(MouseEvent e) {
        if (!enabled || !e.isPopupTrigger()) {
            return;
        }
        int offset = area.viewToModel2D(e.getPoint());
        if (offset < 0) {
            return;
        }
        misspellingAt(offset).ifPresent(m -> {
            area.select(m.offset(), m.endOffset());
            showPopup(m, e.getPoint());
        });
    }

    /**
     * Builds the popup for a misspelling: suggestions, then "Ignore All" and "Add to Dictionary".
     *
     * @param m the misspelling
     * @return the menu
     */
    public JPopupMenu createPopup(Misspelling m) {
        JPopupMenu menu = new JPopupMenu();
        List<String> suggestions = suggestions(m.word());
        for (String s : suggestions) {
            JMenuItem item = new JMenuItem(s);
            item.addActionListener(e -> replace(m, s));
            menu.add(item);
        }
        if (suggestions.isEmpty()) {
            JMenuItem none = new JMenuItem(TesselStrings.get("spellNoSuggestions"));
            none.setEnabled(false);
            menu.add(none);
        }
        menu.addSeparator();
        JMenuItem ignore = new JMenuItem(TesselStrings.get("spellIgnoreAll"));
        ignore.addActionListener(e -> ignoreWord(m.word()));
        menu.add(ignore);
        if (getSpellChecker().canLearn()) {
            JMenuItem add = new JMenuItem(TesselStrings.get("spellAddToDictionary"));
            add.addActionListener(e -> addToDictionary(m.word()));
            menu.add(add);
        }
        return menu;
    }

    private void showPopup(Misspelling m, java.awt.Point at) {
        JPopupMenu menu = createPopup(m);
        java.awt.Point p = at;
        if (p == null) {
            try {
                Rectangle2D r = area.modelToView2D(m.offset());
                p = new java.awt.Point((int) r.getX(), (int) (r.getY() + r.getHeight()));
            } catch (javax.swing.text.BadLocationException ex) {
                p = new java.awt.Point(0, 0);
            }
        }
        menu.show(area, p.x, p.y);
    }

    // ------------------------------------------------------------------ scanning

    private void scheduleScan() {
        if (enabled) {
            slicer.stop();
            debounce.restart();
        }
    }

    private void startScan() {
        if (!enabled) {
            return;
        }
        scanLine = 0;
        scanLines = area.getLineCount();
        scanMarkers = new LinkedHashMap<>();
        scanResult = new ArrayList<>();
        slicer.start();
    }

    private void scanSlice() {
        if (!enabled || scanMarkers == null) {
            slicer.stop();
            return;
        }
        long deadline = System.nanoTime() + SLICE_NANOS;
        while (scanLine < scanLines && System.nanoTime() < deadline) {
            collect(scanLine++, scanMarkers, scanResult);
        }
        if (scanLine >= scanLines) {
            slicer.stop();
            Map<Integer, List<ErrorStripModel.Marker>> markers = scanMarkers;
            List<Misspelling> found = scanResult;
            scanMarkers = null;
            scanResult = null;
            publish(markers, found);
        }
    }

    private void collect(int line, Map<Integer, List<ErrorStripModel.Marker>> markers, List<Misspelling> found) {
        List<Misspelling> ms = misspellingsInLine(line);
        if (ms.isEmpty()) {
            return;
        }
        Color color = squiggleColor != null ? squiggleColor : Tessel.palette().info;
        List<ErrorStripModel.Marker> lineMarkers = new ArrayList<>(ms.size());
        for (Misspelling m : ms) {
            lineMarkers.add(new ErrorStripModel.Marker(MarkerSeverity.WARNING,
                    TesselStrings.format("spellMisspelled", m.word()), color, m.column(), m.length()));
        }
        markers.put(line, lineMarkers);
        found.addAll(ms);
    }

    private void publish(Map<Integer, List<ErrorStripModel.Marker>> markers, List<Misspelling> found) {
        model.setAll(markers);
        result = List.copyOf(found);
        fire();
    }

    /** Switches checking off and releases listeners. Called by {@link CodeEditor#dispose()}. */
    public void dispose() {
        if (enabled) {
            enabled = false;
            detach();
        }
        model.dispose();
        listeners.clear();
    }
}
