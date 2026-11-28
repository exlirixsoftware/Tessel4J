package net.tessel.laf.components.code.spelling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JPopupMenu;
import net.tessel.laf.components.code.CodeEditor;
import net.tessel.laf.components.code.CodeTextArea;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for {@link SpellCheckManager} on a real {@link CodeEditor}. */
class SpellCheckManagerTest {

    private static final String SOURCE = """
            // The quick brown teh jumps
            /** Returns the databse connection. */
            int count = 1;
            String s = "Helo wrld\\n";
            int misspeltVariable = 2;
            """;

    private CodeEditor editor;
    private CodeTextArea area;
    private SpellCheckManager spelling;

    @BeforeEach
    void setUp() {
        java.util.Locale.setDefault(java.util.Locale.ENGLISH);
        editor = new CodeEditor();
        editor.setLanguage("Java");
        editor.setText(SOURCE);
        area = editor.getTextArea();
        spelling = editor.getSpellCheckManager();
    }

    @AfterEach
    void tearDown() {
        editor.dispose();
    }

    private List<String> words() {
        return spelling.checkNow().stream().map(Misspelling::word).toList();
    }

    @Test
    void isOffUntilEnabled() {
        assertFalse(spelling.isEnabled());
        assertTrue(spelling.misspellingsInLine(0).isEmpty());
        assertFalse(spelling.gotoNextMisspelling(true));
    }

    @Test
    void findsMisspellingsInCommentsAndStringsButNotInCodeOrIdentifiers() {
        spelling.setEnabled(true);
        List<String> found = words();
        assertTrue(found.contains("teh"), found.toString());
        assertTrue(found.contains("databse"), found.toString());
        assertTrue(found.contains("Helo"), found.toString());
        assertTrue(found.contains("wrld"), found.toString());
        assertFalse(found.contains("misspeltVariable"));
        assertFalse(found.contains("misspelt"));
        assertFalse(found.contains("nwrld"), "the \\n escape is not a word");
        assertEquals(4, found.size(), found.toString());
    }

    @Test
    void positionsMatchTheText() {
        spelling.setEnabled(true);
        for (Misspelling m : spelling.checkNow()) {
            assertEquals(m.word(), area.textBetween(m.offset(), m.endOffset()));
            assertEquals(area.lineOf(m.offset()), m.line());
            assertEquals(m.offset() - area.lineStart(m.line()), m.column());
        }
    }

    @Test
    void optionsChooseWhatIsChecked() {
        spelling.setEnabled(true);
        spelling.setOptions(SpellCheckOptions.defaults().withCheckComments(false));
        assertEquals(List.of("Helo", "wrld"), words());
        spelling.setOptions(SpellCheckOptions.defaults().withCheckStrings(false));
        assertEquals(List.of("teh", "databse"), words());
        spelling.setOptions(SpellCheckOptions.defaults().withCheckIdentifiers(true));
        assertTrue(words().contains("misspelt"));
    }

    @Test
    void plainTextDocumentsAreCheckedWhole() {
        editor.setLanguage("Plain Text");
        editor.setText("Nothing wrong here\nbut thsi line is wrong\n");
        spelling.setEnabled(true);
        assertEquals(List.of("thsi"), words());
        spelling.setOptions(SpellCheckOptions.defaults().withCheckPlainText(false));
        assertTrue(words().isEmpty());
    }

    @Test
    void ignoreAndAddToDictionaryRemoveTheUnderline() {
        spelling.setEnabled(true);
        assertTrue(words().contains("teh"));
        spelling.ignoreWord("TEH");
        assertFalse(words().contains("teh"));
        spelling.clearIgnoredWords();
        assertTrue(words().contains("teh"));
        spelling.addToDictionary("teh");
        assertFalse(words().contains("teh"));
    }

    @Test
    void addToDictionarySavesTheUserDictionaryFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("words.txt");
        Files.writeString(file, "wrld\n");
        spelling.setEnabled(true);
        spelling.setUserDictionaryFile(file);
        assertFalse(words().contains("wrld"), "words of the file are known");
        spelling.addToDictionary("databse");
        assertTrue(Files.readString(file).contains("databse"));
    }

    @Test
    void replaceCorrectsTheWordAsOneUndoStep() {
        spelling.setEnabled(true);
        Misspelling m = spelling.checkNow().get(0);
        assertEquals("teh", m.word());
        String before = area.getText();
        assertTrue(spelling.replace(m, "the"));
        assertTrue(area.getText().contains("brown the jumps"));
        editor.undo();
        assertEquals(before, area.getText());
        assertFalse(spelling.replace(new Misspelling(0, 0, 0, "nope"), "x"), "stale misspellings are refused");
    }

    @Test
    void misspellingAtFindsTheWordUnderAnOffset() {
        spelling.setEnabled(true);
        Misspelling m = spelling.checkNow().get(0);
        assertEquals(m, spelling.misspellingAt(m.offset() + 1).orElseThrow());
        assertEquals(m, spelling.misspellingAt(m.endOffset()).orElseThrow(), "just after the word counts");
        assertTrue(spelling.misspellingAt(0).isEmpty());
    }

    @Test
    void gotoNextAndPreviousSelectAndWrapAround() {
        spelling.setEnabled(true);
        area.setCaretPosition(0);
        assertTrue(spelling.gotoNextMisspelling(true));
        assertEquals("teh", area.getSelectedText());
        assertTrue(spelling.gotoNextMisspelling(true));
        assertEquals("databse", area.getSelectedText());
        assertTrue(spelling.gotoNextMisspelling(true));
        assertEquals("Helo", area.getSelectedText());
        assertTrue(spelling.gotoNextMisspelling(true));
        assertEquals("wrld", area.getSelectedText());
        assertTrue(spelling.gotoNextMisspelling(true));
        assertEquals("teh", area.getSelectedText(), "wraps around");
        assertTrue(spelling.gotoNextMisspelling(false));
        assertEquals("wrld", area.getSelectedText(), "and back");
        assertTrue(spelling.gotoNextMisspelling(false));
        assertEquals("Helo", area.getSelectedText());
    }

    @Test
    void popupOffersSuggestionsIgnoreAndAdd() {
        spelling.setEnabled(true);
        Misspelling m = spelling.checkNow().get(0);
        JPopupMenu menu = spelling.createPopup(m);
        List<String> labels = new ArrayList<>();
        for (java.awt.Component c : menu.getComponents()) {
            if (c instanceof javax.swing.JMenuItem item) {
                labels.add(item.getText());
            }
        }
        assertTrue(labels.contains("the"), labels.toString());
        assertTrue(labels.size() >= 3, labels.toString());
        ((javax.swing.JMenuItem) menu.getComponent(0)).doClick();
        assertFalse(area.getText().contains("brown teh"));
    }

    @Test
    void listenersAreToldWhenScansFinishAndWhenSwitchedOff() {
        List<Integer> sizes = new ArrayList<>();
        spelling.addSpellCheckListener(m -> sizes.add(m.getMisspellings().size()));
        spelling.setEnabled(true);
        spelling.checkNow();
        spelling.setEnabled(false);
        assertEquals(List.of(4, 0), sizes);
        assertTrue(spelling.getMisspellings().isEmpty());
    }

    @Test
    void anotherSpellCheckerCanBePlugged() {
        SpellChecker everythingWrong = new SpellChecker() {
            @Override
            public boolean isCorrect(String word) {
                return false;
            }

            @Override
            public List<String> suggest(String word, int max) {
                return List.of("fixed");
            }
        };
        spelling.setSpellChecker(everythingWrong);
        spelling.setEnabled(true);
        assertTrue(words().size() > 4);
        assertEquals(List.of("fixed"), spelling.suggestions("anything"));
        assertFalse(everythingWrong.canLearn());
        spelling.addToDictionary("teh"); // cannot learn: ignored instead
        assertFalse(words().contains("teh"));
    }
}
