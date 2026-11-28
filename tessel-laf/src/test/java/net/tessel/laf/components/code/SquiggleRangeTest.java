package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import javax.swing.text.BadLocationException;
import javax.swing.text.PlainDocument;
import org.junit.jupiter.api.Test;

/** Tests for squiggle column ranges and how they follow typing within a line. */
class SquiggleRangeTest {

    private static ErrorStripModel.Marker range(int column, int length) {
        return new ErrorStripModel.Marker(MarkerSeverity.ERROR, "x", null, column, length);
    }

    @Test
    void wholeLineSkipsSurroundingWhitespace() {
        ErrorStripModel.Marker m = new ErrorStripModel.Marker(MarkerSeverity.WARNING, "w", null);
        assertArrayEquals(new int[] {4, 9}, CodeTextArea.squiggleRange(m, "    foo()  "));
        assertArrayEquals(new int[] {0, 0}, CodeTextArea.squiggleRange(m, ""));
    }

    @Test
    void columnRangeIsClampedToLine() {
        assertArrayEquals(new int[] {2, 5}, CodeTextArea.squiggleRange(range(2, 3), "abcdefg"));
        assertArrayEquals(new int[] {3, 3}, CodeTextArea.squiggleRange(range(10, 3), "abc"));
        assertArrayEquals(new int[] {1, 1}, CodeTextArea.squiggleRange(range(1, 0), "abc"));
    }

    @Test
    void problemColumnsAreOneBased() {
        CodeEditor.Problem p = new CodeEditor.Problem(3, MarkerSeverity.ERROR, "e", 5, 2);
        assertEquals(4, p.toMarker().column());
        assertEquals(true, new CodeEditor.Problem(3, MarkerSeverity.ERROR, "e").toMarker().wholeLine());
    }

    @Test
    void rangesFollowTypingInTheirLine() throws BadLocationException {
        PlainDocument doc = new PlainDocument();
        doc.insertString(0, "int x = foo(1);", null);
        ErrorStripModel model = new ErrorStripModel();
        model.install(doc);
        model.add(0, range(8, 3)); // "foo"
        doc.insertString(0, "  ", null); // before the range: moves
        assertEquals(10, model.getMarkers(0).get(0).column());
        doc.insertString(11, "oo", null); // inside the range: grows
        assertEquals(5, model.getMarkers(0).get(0).length());
        doc.remove(10, 2); // removes part of the range: shrinks
        ErrorStripModel.Marker m = model.getMarkers(0).get(0);
        assertEquals(10, m.column());
        assertEquals(3, m.length());
        doc.insertString(doc.getLength(), " // end", null); // after the range: unchanged
        assertEquals(10, model.getMarkers(0).get(0).column());
    }
}
