package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Graphics;
import java.util.List;
import javax.swing.Icon;
import javax.swing.text.BadLocationException;
import javax.swing.text.PlainDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests that {@link LineIconModel} keeps icons on their lines while the document is edited. */
class LineIconModelTest {

    private static final Icon DOT = new Icon() {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            // not painted in tests
        }

        @Override
        public int getIconWidth() {
            return 8;
        }

        @Override
        public int getIconHeight() {
            return 8;
        }
    };

    private PlainDocument doc;
    private LineIconModel model;

    @BeforeEach
    void setUp() throws BadLocationException {
        doc = new PlainDocument();
        doc.insertString(0, "l0\nl1\nl2\nl3\nl4\nl5", null);
        model = new LineIconModel();
        model.install(doc);
        model.setIcon(2, DOT, "a");
        model.setIcon(5, DOT, "b");
    }

    private int lineStart(int line) {
        return doc.getDefaultRootElement().getElement(line).getStartOffset();
    }

    @Test
    void insertingLinesAboveShiftsIcons() throws BadLocationException {
        doc.insertString(1, "\n\n", null); // in the middle of line 0
        assertEquals(List.of(4, 7), model.getLines());
        assertEquals("a", model.getIcon(4).tooltip());
    }

    @Test
    void enterAtLineStartMovesIconWithContent() throws BadLocationException {
        doc.insertString(lineStart(2), "\n", null);
        assertEquals(List.of(3, 6), model.getLines());
    }

    @Test
    void enterAtLineEndKeepsIcon() throws BadLocationException {
        doc.insertString(lineStart(2) + 2, "\n", null);
        assertEquals(List.of(2, 6), model.getLines());
    }

    @Test
    void typingInsideLineDoesNotMoveIcons() throws BadLocationException {
        doc.insertString(lineStart(2) + 1, "xyz", null);
        doc.remove(lineStart(5), 1);
        assertEquals(List.of(2, 5), model.getLines());
    }

    @Test
    void deletingWholeLineRemovesItsIcon() throws BadLocationException {
        doc.remove(lineStart(2), lineStart(3) - lineStart(2));
        assertEquals(List.of(4), model.getLines());
        assertEquals("b", model.getIcon(4).tooltip());
    }

    @Test
    void mergingLinesRemovesIconsOfConsumedLines() throws BadLocationException {
        // from the middle of line 1 to the middle of line 3: lines 2 and 3 disappear
        doc.remove(lineStart(1) + 1, lineStart(3) + 1 - (lineStart(1) + 1));
        assertEquals(List.of(3), model.getLines());
    }

    @Test
    void deletingFromLineStartKeepsFollowingLineIcon() throws BadLocationException {
        // delete lines 3 and 4 entirely: icon of line 5 moves to 3
        doc.remove(lineStart(3), lineStart(5) - lineStart(3));
        assertEquals(List.of(2, 3), model.getLines());
    }

    @Test
    void installClearsAndNotifies() {
        int[] events = new int[1];
        model.addChangeListener(e -> events[0]++);
        model.install(new PlainDocument());
        assertTrue(model.isEmpty());
        assertEquals(1, events[0]);
    }

    @Test
    void setReplacesAndRemoveReports() {
        model.setIcon(2, DOT, "c");
        assertEquals("c", model.getIcon(2).tooltip());
        assertTrue(model.removeIcon(2));
        assertEquals(List.of(5), model.getLines());
    }
}
