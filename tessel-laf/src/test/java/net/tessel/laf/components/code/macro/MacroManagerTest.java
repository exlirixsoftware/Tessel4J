package net.tessel.laf.components.code.macro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.Action;
import javax.swing.text.DefaultEditorKit;
import net.tessel.laf.components.code.CodeEditor;
import net.tessel.laf.components.code.CodeTextArea;
import net.tessel.laf.components.code.EditorActions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for {@link MacroManager} on a real {@link CodeEditor}. */
class MacroManagerTest {

    private CodeEditor editor;
    private CodeTextArea area;
    private MacroManager macros;

    @BeforeEach
    void setUp() {
        editor = new CodeEditor();
        editor.setLanguage("Java");
        area = editor.getTextArea();
        macros = editor.getMacroManager();
    }

    @AfterEach
    void tearDown() {
        editor.dispose();
    }

    private void run(String action) {
        Action a = area.getActionMap().get(action);
        assertNotNull(a, action);
        a.actionPerformed(new ActionEvent(area, ActionEvent.ACTION_PERFORMED, action));
    }

    /** What a key press does for a printable character. */
    private void type(String s) {
        area.getKeymap().getDefaultAction().actionPerformed(new ActionEvent(area, ActionEvent.ACTION_PERFORMED, s));
    }

    // The tests use actions that work on the model: line-end and cursor-down actions need a laid-out view.

    @Test
    void recordsTypedTextAndActionsInOrder() {
        editor.setText("abc\ndef\n");
        area.setCaretPosition(0);
        assertTrue(macros.startRecording());
        assertTrue(macros.isRecording());
        run(DefaultEditorKit.beginAction);
        type("x");
        type("y");
        run(EditorActions.DUPLICATE);
        Macro m = macros.stopRecording();

        assertFalse(macros.isRecording());
        assertEquals(List.of(MacroStep.action(DefaultEditorKit.beginAction), MacroStep.type("xy"),
                MacroStep.action(EditorActions.DUPLICATE)), m.getSteps());
        assertSame(m, macros.getLastMacro());
    }

    @Test
    void playbackReproducesTheEditAsOneUndoStep() {
        editor.setText("a\nb\n");
        area.setCaretPosition(0);
        macros.startRecording();
        run(EditorActions.DUPLICATE);
        Macro m = macros.stopRecording();
        assertEquals("a\na\nb\n", area.getText());

        editor.setText("a\nb\n");
        area.setCaretPosition(0);
        assertEquals(3, macros.play(m, 3));
        assertEquals("a\na\na\na\nb\n", area.getText());
        editor.undo();
        assertEquals("a\nb\n", area.getText(), "the whole playback is one undo step");
    }

    @Test
    void typedTextPlaysThroughTheTypingLogic() {
        editor.setText("");
        macros.startRecording();
        type("f");
        type("(");
        Macro m = macros.stopRecording();
        String recorded = area.getText();
        editor.setText("");
        macros.play(m);
        assertEquals(recorded, area.getText(), "auto-closing brackets behave the same on replay");
    }

    @Test
    void playUntilNoProgressStopsWhenNothingChanges() {
        editor.setText("a\nb\nc");
        area.setCaretPosition(0);
        Macro down = new Macro("down", List.of(MacroStep.action(EditorActions.MOVE_LINES_DOWN)));
        assertEquals(2, macros.playUntilNoProgress(down));
        assertEquals("b\nc\na", area.getText());
    }

    @Test
    void dialogAndHistoryActionsAreNotRecorded() {
        macros.startRecording();
        run(EditorActions.FIND);
        run(EditorActions.UNDO);
        type("a");
        Macro m = macros.stopRecording();
        assertEquals(List.of(MacroStep.type("a")), m.getSteps());
    }

    @Test
    void actionsAreRestoredAfterRecording() {
        Action before = area.getActionMap().get(EditorActions.DUPLICATE);
        Action arrow = area.getActionMap().get(DefaultEditorKit.beginAction);
        macros.startRecording();
        assertNotSame(before, area.getActionMap().get(EditorActions.DUPLICATE));
        macros.stopRecording();
        assertSame(before, area.getActionMap().get(EditorActions.DUPLICATE));
        assertSame(arrow, area.getActionMap().get(DefaultEditorKit.beginAction));
    }

    @Test
    void cancelDiscardsTheStepsAndKeepsTheLastMacro() {
        macros.startRecording();
        type("a");
        Macro first = macros.stopRecording();
        macros.startRecording();
        type("b");
        macros.cancelRecording();
        assertFalse(macros.isRecording());
        assertSame(first, macros.getLastMacro());
    }

    @Test
    void completionIsSwitchedOffWhileRecordingAndPlaying() {
        boolean was = editor.getCompletionManager().isEnabled();
        macros.startRecording();
        assertFalse(editor.getCompletionManager().isEnabled());
        Macro m = macros.stopRecording();
        assertEquals(was, editor.getCompletionManager().isEnabled());
        macros.play(m);
        assertEquals(was, editor.getCompletionManager().isEnabled());
    }

    @Test
    void cannotPlayWhileRecordingOrOnAReadOnlyEditor() {
        Macro m = new Macro("m", List.of(MacroStep.type("x")));
        macros.startRecording();
        assertEquals(0, macros.play(m));
        assertFalse(macros.startRecording());
        macros.cancelRecording();
        editor.setReadOnly(true);
        assertEquals(0, macros.play(m));
    }

    @Test
    void missingActionStopsPlayback() {
        editor.setText("");
        Macro m = new Macro("m", List.of(MacroStep.type("a"), MacroStep.action("no-such-action"), MacroStep.type("b")));
        assertEquals(0, macros.play(m, 5));
        assertEquals("a", area.getText());
    }

    @Test
    void toggleStartsAndStops() {
        assertTrue(macros.toggleRecording());
        assertFalse(macros.toggleRecording());
        assertNull(macros.stopRecording());
    }

    @Test
    void listenersAreTold() {
        List<String> events = new ArrayList<>();
        macros.addMacroListener(new MacroListener() {
            @Override
            public void recordingStarted(MacroManager m) {
                events.add("start");
            }

            @Override
            public void recordingStopped(MacroManager m, Macro macro) {
                events.add("stop");
            }

            @Override
            public void playbackFinished(MacroManager m, Macro macro, int runs) {
                events.add("played " + runs);
            }

            @Override
            public void macrosChanged(MacroManager m) {
                events.add("changed");
            }
        });
        macros.startRecording();
        type("q");
        Macro m = macros.stopRecording();
        macros.play(m, 2);
        macros.saveMacro("q", m);
        assertEquals(List.of("start", "stop", "played 2", "changed"), events);
    }

    @Test
    void libraryStoresRenamesAndExports(@TempDir Path dir) throws IOException {
        Macro m = new Macro("tmp", List.of(MacroStep.action("code-duplicate"), MacroStep.type("x\ty")));
        macros.saveMacro("Dup", m);
        macros.saveMacro("Other", new Macro("", List.of(MacroStep.type("z"))));
        assertEquals(List.of("Dup", "Other"), macros.getMacroNames());
        assertEquals("Dup", macros.getMacro("Dup").orElseThrow().getName());

        Path file = dir.resolve("macros.txt");
        macros.exportMacros(file);
        assertTrue(Files.readString(file).contains("macro Dup"));

        assertTrue(macros.removeMacro("Dup"));
        assertFalse(macros.removeMacro("Dup"));
        assertEquals(2, macros.importMacros(file));
        assertEquals(m.withName("Dup"), macros.getMacro("Dup").orElseThrow());
    }
}
