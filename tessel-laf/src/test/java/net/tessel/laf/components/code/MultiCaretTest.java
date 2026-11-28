package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import javax.swing.text.DefaultEditorKit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests for {@link MultiCaret}. */
class MultiCaretTest {

    private CodeTextArea area;
    private MultiCaret mc;

    @BeforeEach
    void setUp() {
        area = new CodeTextArea(new JavaLexer());
        mc = area.getMultiCaret();
    }

    private void text(String t) {
        area.setTextWithoutUndo(t);
    }

    private List<Integer> dots() {
        List<Integer> out = new ArrayList<>();
        for (int[] c : mc.getCarets()) {
            out.add(c[0]);
        }
        return out;
    }

    /** Puts the primary caret at the first offset and secondary carets at the others. */
    private void carets(int... offsets) {
        area.setCaretPosition(offsets[0]);
        for (int i = 1; i < offsets.length; i++) {
            mc.addCaret(offsets[i], offsets[i]);
        }
    }

    @Test
    void normalizeMergesOverlappingCaretsAndKeepsPrimary() {
        List<MultiCaret.Sel> merged = MultiCaret.normalize(List.of(
                new MultiCaret.Sel(5, 2, false), new MultiCaret.Sel(4, 4, true),
                new MultiCaret.Sel(9, 9, false), new MultiCaret.Sel(9, 9, false)));
        assertEquals(2, merged.size());
        assertEquals(2, merged.get(0).start());
        assertEquals(5, merged.get(0).end());
        assertTrue(merged.get(0).primary());
    }

    @Test
    void typingInsertsAtEveryCaret() {
        text("a\nb\nc");
        carets(1, 3, 5);
        assertEquals(3, mc.getCaretCount());
        mc.type("X");
        assertEquals("aX\nbX\ncX", area.getText());
        assertEquals(List.of(2, 5, 8), dots());
    }

    @Test
    void typingAWordAtAllCaretsIsOneUndoStep() {
        text("a\nb");
        carets(1, 3);
        mc.type("x");
        mc.type("y");
        mc.type("z");
        assertEquals("axyz\nbxyz", area.getText());
        area.undo();
        assertEquals("a\nb", area.getText());
    }

    @Test
    void typingReplacesEachSelection() {
        text("foo bar foo");
        area.select(0, 3);
        mc.addCaret(11, 8);
        mc.type("baz");
        assertEquals("baz bar baz", area.getText());
    }

    @Test
    void backspaceAndDeleteAtEveryCaret() {
        text("ab\ncd");
        carets(2, 5);
        mc.backspace();
        assertEquals("a\nc", area.getText());
        carets(0);
        mc.addCaret(2, 2);
        mc.deleteForward();
        assertEquals("\n", area.getText());
    }

    @Test
    void newlineKeepsIndentationPerCaret() {
        text("    a {\nb");
        carets(7, 9);
        mc.newline();
        assertEquals("    a {\n        \nb\n", area.getText());
    }

    @Test
    void pasteDistributesOneLinePerCaret() {
        text("1\n2\n3");
        carets(1, 3, 5);
        mc.paste("a\nb\nc\n");
        assertEquals("1a\n2b\n3c", area.getText());
        mc.paste("Z");
        assertEquals("1aZ\n2bZ\n3cZ", area.getText());
    }

    @Test
    void selectAllOccurrencesThenType() {
        text("foo bar foo foo");
        area.setCaretPosition(1);
        assertEquals(3, mc.selectAllOccurrences());
        mc.type("x");
        assertEquals("x bar x x", area.getText());
    }

    @Test
    void addNextOccurrenceSelectsWordFirstThenAddsCarets() {
        text("foo foo foo");
        area.setCaretPosition(1);
        assertTrue(mc.addNextOccurrence());
        assertEquals(1, mc.getCaretCount());
        assertEquals("foo", area.getSelectedText());
        assertTrue(mc.addNextOccurrence());
        assertTrue(mc.addNextOccurrence());
        assertEquals(3, mc.getCaretCount());
        assertFalse(mc.addNextOccurrence()); // every occurrence already has a caret
        assertEquals(selectedTextOf(), "foo\nfoo\nfoo");
    }

    private String selectedTextOf() {
        return mc.selectedText();
    }

    @Test
    void movingKeysMoveAllCaretsAndMergeAtTheStart() {
        text("abc\ndef");
        carets(1, 5);
        assertTrue(mc.perform(DefaultEditorKit.forwardAction));
        assertEquals(List.of(2, 6), dots());
        mc.perform(DefaultEditorKit.selectionBackwardAction);
        assertEquals("b\ne", mc.selectedText());
        mc.perform(EditorActions.SMART_HOME);
        mc.perform(DefaultEditorKit.backwardAction);
        assertEquals(List.of(0, 3), dots());
        mc.clear();
        area.setCaretPosition(1);
        mc.addCaret(0, 0);
        mc.perform(DefaultEditorKit.backwardAction);
        assertEquals(1, mc.getCaretCount()); // both carets reached 0 and merged
    }

    @Test
    void escapeReturnsToOneCaret() {
        text("a\nb");
        carets(0, 2);
        assertTrue(mc.perform(EditorActions.ESCAPE));
        assertFalse(mc.hasSecondary());
        assertFalse(MultiCaret.keepsCarets(EditorActions.TOGGLE_COMMENT));
        assertTrue(MultiCaret.keepsCarets(EditorActions.UNDO));
    }

    @Test
    void addCaretBelowUsesTheSameColumn() {
        text("abcd\nabcd\nab");
        area.setSize(400, 200);
        area.setCaretPosition(3);
        assertTrue(mc.addCaretVertically(false));
        assertTrue(mc.addCaretVertically(false));
        assertEquals(List.of(3, 8, 12), dots()); // last line is shorter: caret at its end
    }

    @Test
    void secondaryCaretsFollowOtherEdits() {
        text("abc\ndef");
        carets(0, 5);
        area.insert("XY", 0);
        assertEquals(7, mc.getCarets().get(1)[0]);
    }
}
