package net.tessel.laf.components.code.macro;

import java.awt.event.ActionEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.ActionMap;
import net.tessel.laf.components.code.CodeEditor;
import net.tessel.laf.components.code.CodeTextArea;
import net.tessel.laf.components.code.EditorActions;
import net.tessel.laf.components.code.autocompletion.CompletionManager;

/**
 * Records, plays and stores macros for one {@link CodeEditor} ({@code editor.getMacroManager()}).
 *
 * <pre>{@code
 * MacroManager macros = editor.getMacroManager();
 * macros.startRecording();                 // Ctrl+Shift+R in the editor
 * // ... the user edits ...
 * Macro macro = macros.stopRecording();
 * macros.play(macro, 10);                  // run it ten times (one undo step)
 * macros.playUntilNoProgress(macro);       // until the end of the file, or a search that finds nothing
 * macros.saveMacro("Wrap line", macro);
 * macros.exportMacros(Path.of("macros.txt"));
 * }</pre>
 *
 * <p><b>What is recorded:</b> typed characters, and every editor action the user runs (cursor movement,
 * selection, deleting, copy / paste, duplicate line, move lines, comment toggling, find next, multiple carets,
 * ...), in order. Mouse clicks are not recorded, and neither are commands that open a dialog or the find bar
 * (find, replace, go to line), or undo and redo. Paste replays whatever the clipboard holds at that time.</p>
 *
 * <p><b>Playing</b> types text through the same path as the keyboard, so auto-closing brackets and auto-indent
 * behave as they did while recording. A whole playback, however many repetitions, is a single undo step.
 * Autocomplete is switched off while recording and playing, so a popup cannot swallow a key.</p>
 *
 * <p>Must be used on the Event Dispatch Thread.</p>
 */
public final class MacroManager {

    /** The most repetitions {@link #play(Macro, int)} and {@link #playUntilNoProgress(Macro)} run. */
    public static final int MAX_RUNS = 100_000;

    /** Actions that are never recorded: they open UI, or would make a replay depend on the history. */
    private static final Set<String> NOT_RECORDED = Set.of(
            EditorActions.FIND, EditorActions.REPLACE, EditorActions.GOTO_LINE, EditorActions.UNDO,
            EditorActions.REDO, EditorActions.MACRO_TOGGLE_RECORD, EditorActions.MACRO_PLAY,
            EditorActions.SPELL_SUGGEST, "requestFocus", "default-typed", "toggle-componentOrientation");

    private static final System.Logger LOG = System.getLogger(MacroManager.class.getName());

    private final CodeEditor editor;
    private final CodeTextArea area;
    private final List<MacroListener> listeners = new CopyOnWriteArrayList<>();
    private final Map<String, Macro> library = new LinkedHashMap<>();
    private final Runnable editCounter = () -> this.edits++;
    private long edits;

    private boolean recording;
    private boolean playing;
    private final List<MacroStep> recorded = new ArrayList<>();
    private final Map<String, Action> originals = new HashMap<>();
    private final Set<String> localKeys = new HashSet<>();
    private int actionDepth;
    private boolean completionWasEnabled;
    private Macro last;

    /**
     * Creates the manager of an editor. {@link CodeEditor} does this itself.
     *
     * @param editor the editor
     */
    public MacroManager(CodeEditor editor) {
        this.editor = editor;
        this.area = editor.getTextArea();
        area.addEditListener(editCounter);
    }

    // ------------------------------------------------------------------ recording

    /**
     * Returns whether a macro is being recorded.
     *
     * @return {@code true} while recording
     */
    public boolean isRecording() {
        return recording;
    }

    /**
     * Returns whether a macro is playing.
     *
     * @return {@code true} during playback
     */
    public boolean isPlaying() {
        return playing;
    }

    /**
     * Starts recording.
     *
     * @return {@code false} if the editor is already recording or playing
     */
    public boolean startRecording() {
        if (recording || playing) {
            return false;
        }
        recording = true;
        recorded.clear();
        CompletionManager completion = editor.getCompletionManager();
        completionWasEnabled = completion.isEnabled();
        completion.setEnabled(false);
        wrapActions();
        editor.setTypedTextObserver(text -> {
            if (actionDepth == 0) {
                recorded.add(MacroStep.type(text));
            }
        });
        editor.setRecordingIndicator(true);
        for (MacroListener l : listeners) {
            l.recordingStarted(this);
        }
        return true;
    }

    /**
     * Stops recording. A non-empty result becomes the {@linkplain #getLastMacro() last macro}.
     *
     * @return the recorded macro (named "Recorded macro"), or {@code null} if nothing was being recorded
     */
    public Macro stopRecording() {
        if (!recording) {
            return null;
        }
        Macro macro = new Macro("Recorded macro", recorded);
        endRecording();
        if (!macro.isEmpty()) {
            last = macro;
        }
        for (MacroListener l : listeners) {
            l.recordingStopped(this, macro);
        }
        return macro;
    }

    /** Stops recording and throws the steps away. */
    public void cancelRecording() {
        if (!recording) {
            return;
        }
        endRecording();
        for (MacroListener l : listeners) {
            l.recordingStopped(this, null);
        }
    }

    /**
     * Starts recording, or stops it if it is running.
     *
     * @return {@code true} if recording is on afterwards
     */
    public boolean toggleRecording() {
        if (recording) {
            stopRecording();
            return false;
        }
        return startRecording();
    }

    private void endRecording() {
        recording = false;
        editor.setTypedTextObserver(null);
        unwrapActions();
        editor.getCompletionManager().setEnabled(completionWasEnabled);
        editor.setRecordingIndicator(false);
        recorded.clear();
    }

    private void wrapActions() {
        ActionMap map = area.getActionMap();
        originals.clear();
        localKeys.clear();
        Object[] local = map.keys();
        if (local != null) {
            for (Object k : local) {
                localKeys.add(String.valueOf(k));
            }
        }
        Object[] all = map.allKeys();
        if (all == null) {
            return;
        }
        for (Object key : all) {
            if (!(key instanceof String name) || NOT_RECORDED.contains(name)) {
                continue;
            }
            Action original = map.get(name);
            if (original == null) {
                continue;
            }
            originals.put(name, original);
            map.put(name, new Recorder(name, original));
        }
    }

    private void unwrapActions() {
        ActionMap map = area.getActionMap();
        for (Map.Entry<String, Action> e : originals.entrySet()) {
            if (map.get(e.getKey()) instanceof Recorder) {
                if (localKeys.contains(e.getKey())) {
                    map.put(e.getKey(), e.getValue());
                } else {
                    map.remove(e.getKey());
                }
            }
        }
        originals.clear();
        localKeys.clear();
    }

    /** Wraps an action of the editor's action map: notes it down, then runs it. */
    private final class Recorder extends AbstractAction {
        private static final long serialVersionUID = 1L;
        private final String name;
        private final transient Action original;

        Recorder(String name, Action original) {
            super(name);
            this.name = name;
            this.original = original;
        }

        @Override
        public boolean isEnabled() {
            return original.isEnabled();
        }

        @Override
        public Object getValue(String key) {
            return original.getValue(key);
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            if (recording && actionDepth == 0 && original.isEnabled()) {
                recorded.add(MacroStep.action(name));
            }
            actionDepth++;
            try {
                original.actionPerformed(e);
            } finally {
                actionDepth--;
            }
        }
    }

    // ------------------------------------------------------------------ playing

    /**
     * Returns the last macro that was recorded (or set).
     *
     * @return the macro, or {@code null}
     */
    public Macro getLastMacro() {
        return last;
    }

    /**
     * Sets the macro {@link #playLast()} runs.
     *
     * @param macro the macro, or {@code null}
     */
    public void setLastMacro(Macro macro) {
        last = macro;
    }

    /**
     * Plays the last macro once.
     *
     * @return {@code true} if it ran to the end
     */
    public boolean playLast() {
        return last != null && play(last) == 1;
    }

    /**
     * Plays a macro once.
     *
     * @param macro the macro
     * @return 1 if it ran to the end, otherwise 0
     */
    public int play(Macro macro) {
        return play(macro, 1);
    }

    /**
     * Plays a macro several times as one undo step. Playback stops early when a step cannot run (an action that
     * does not exist or is disabled, or an exception).
     *
     * @param macro the macro
     * @param times the number of repetitions, at most {@link #MAX_RUNS}
     * @return how many times it ran to the end
     */
    public int play(Macro macro, int times) {
        return run(macro, Math.min(times, MAX_RUNS), false);
    }

    /**
     * Plays a macro again and again until a run changes nothing: typically until a "find next" step finds no
     * more matches, or the caret reaches the end of the document. At most {@link #MAX_RUNS} runs.
     *
     * @param macro the macro
     * @return how many runs changed something
     */
    public int playUntilNoProgress(Macro macro) {
        return run(macro, MAX_RUNS, true);
    }

    private int run(Macro macro, int times, boolean untilStuck) {
        if (recording || playing || macro == null || macro.isEmpty() || times <= 0
                || !area.isEditable() || !area.isEnabled()) {
            return 0;
        }
        playing = true;
        CompletionManager completion = editor.getCompletionManager();
        boolean completionOn = completion.isEnabled();
        completion.setEnabled(false);
        for (MacroListener l : listeners) {
            l.playbackStarted(this, macro);
        }
        int[] runs = {0};
        try {
            area.runAsSingleEdit(() -> {
                for (int i = 0; i < times; i++) {
                    int caret = area.getCaretPosition();
                    int length = area.getDocument().getLength();
                    long before = edits;
                    if (!runOnce(macro)) {
                        break;
                    }
                    if (untilStuck && before == edits && caret == area.getCaretPosition()
                            && length == area.getDocument().getLength()) {
                        break;
                    }
                    runs[0]++;
                }
            });
        } finally {
            completion.setEnabled(completionOn);
            playing = false;
            for (MacroListener l : listeners) {
                l.playbackFinished(this, macro, runs[0]);
            }
        }
        return runs[0];
    }

    private boolean runOnce(Macro macro) {
        for (MacroStep step : macro.getSteps()) {
            try {
                if (step.kind() == MacroStep.Kind.TYPE) {
                    editor.insertTyped(step.value());
                } else {
                    Action a = area.getActionMap().get(step.value());
                    if (a == null || !a.isEnabled()) {
                        return false;
                    }
                    a.actionPerformed(new ActionEvent(area, ActionEvent.ACTION_PERFORMED, step.value()));
                }
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "macro step failed: " + step, e);
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ library

    /**
     * Stores a macro under a name, replacing one with the same name.
     *
     * @param name  the name
     * @param macro the macro
     */
    public void saveMacro(String name, Macro macro) {
        Macro named = macro.withName(name);
        library.put(named.getName(), named);
        fireChanged();
    }

    /**
     * Looks up a stored macro.
     *
     * @param name the name
     * @return the macro if stored
     */
    public Optional<Macro> getMacro(String name) {
        return Optional.ofNullable(library.get(name));
    }

    /**
     * Returns the stored macros.
     *
     * @return a snapshot in the order they were saved
     */
    public List<Macro> getMacros() {
        return List.copyOf(library.values());
    }

    /**
     * Returns the names of the stored macros.
     *
     * @return a snapshot in the order they were saved
     */
    public List<String> getMacroNames() {
        return List.copyOf(library.keySet());
    }

    /**
     * Removes a stored macro.
     *
     * @param name the name
     * @return {@code true} if there was one
     */
    public boolean removeMacro(String name) {
        boolean removed = library.remove(name) != null;
        if (removed) {
            fireChanged();
        }
        return removed;
    }

    /**
     * Returns every stored macro in the text form of {@link Macro#toText()}, separated by blank lines.
     *
     * @return the text
     */
    public String exportText() {
        StringBuilder sb = new StringBuilder("# Tessel code editor macros\n\n");
        for (Macro m : library.values()) {
            sb.append(m.toText()).append('\n');
        }
        return sb.toString();
    }

    /**
     * Stores the macros of a text produced by {@link #exportText()} (or written by hand).
     *
     * @param text the text
     * @return the number of macros imported; unnamed ones are called "Imported macro"
     * @throws IllegalArgumentException if the text is malformed
     */
    public int importText(String text) {
        List<Macro> macros = Macro.parseAll(text);
        for (Macro m : macros) {
            Macro named = m.getName().isEmpty() ? m.withName("Imported macro") : m;
            library.put(named.getName(), named);
        }
        if (!macros.isEmpty()) {
            fireChanged();
        }
        return macros.size();
    }

    /**
     * Writes the stored macros to a UTF-8 file.
     *
     * @param file the file
     * @throws IOException if it cannot be written
     */
    public void exportMacros(Path file) throws IOException {
        Files.writeString(file, exportText(), StandardCharsets.UTF_8);
    }

    /**
     * Reads macros from a UTF-8 file written by {@link #exportMacros(Path)} and stores them.
     *
     * @param file the file
     * @return the number of macros imported
     * @throws IOException              if it cannot be read
     * @throws IllegalArgumentException if it is malformed
     */
    public int importMacros(Path file) throws IOException {
        return importText(Files.readString(file, StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ listeners

    /**
     * Adds a listener.
     *
     * @param l the listener
     */
    public void addMacroListener(MacroListener l) {
        listeners.add(l);
    }

    /**
     * Removes a listener.
     *
     * @param l the listener
     */
    public void removeMacroListener(MacroListener l) {
        listeners.remove(l);
    }

    private void fireChanged() {
        for (MacroListener l : listeners) {
            l.macrosChanged(this);
        }
    }

    /** Stops recording and releases listeners. Called by {@link CodeEditor#dispose()}. */
    public void dispose() {
        if (recording) {
            endRecording();
        }
        area.removeEditListener(editCounter);
        listeners.clear();
    }
}
