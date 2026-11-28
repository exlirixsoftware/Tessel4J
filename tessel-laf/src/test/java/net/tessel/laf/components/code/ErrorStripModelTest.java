package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import javax.swing.text.BadLocationException;
import javax.swing.text.PlainDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests for {@link ErrorStripModel}. */
class ErrorStripModelTest {

    private PlainDocument doc;
    private ErrorStripModel model;

    private static ErrorStripModel.Marker m(MarkerSeverity s, String msg) {
        return new ErrorStripModel.Marker(s, msg, null);
    }

    @BeforeEach
    void setUp() throws BadLocationException {
        doc = new PlainDocument();
        doc.insertString(0, "a\nb\nc\nd\ne", null);
        model = new ErrorStripModel();
        model.install(doc);
        model.add(1, m(MarkerSeverity.WARNING, "w"));
        model.add(1, m(MarkerSeverity.ERROR, "e"));
        model.add(3, m(MarkerSeverity.INFO, "i"));
    }

    @Test
    void severalMarkersPerLineAndCounts() {
        assertEquals(2, model.getMarkers(1).size());
        Map<MarkerSeverity, Integer> c = model.counts();
        assertEquals(1, c.get(MarkerSeverity.ERROR));
        assertEquals(1, c.get(MarkerSeverity.WARNING));
        assertEquals(1, c.get(MarkerSeverity.INFO));
        assertEquals(MarkerSeverity.ERROR, model.maxSeverity());
    }

    @Test
    void nextLineWrapsAndFiltersBySeverity() {
        assertEquals(3, model.nextLine(1, true, MarkerSeverity.INFO));
        assertEquals(1, model.nextLine(3, true, MarkerSeverity.INFO));
        assertEquals(1, model.nextLine(4, true, MarkerSeverity.ERROR));
        assertEquals(3, model.nextLine(0, false, MarkerSeverity.INFO));
        assertEquals(-1, new ErrorStripModel().nextLine(0, true, MarkerSeverity.INFO));
    }

    @Test
    void markersFollowEdits() throws BadLocationException {
        doc.insertString(0, "new\n", null);
        assertEquals(List.of(2, 4), List.copyOf(model.asMap().keySet()));
        // delete the whole line that holds the two markers
        int start = doc.getDefaultRootElement().getElement(2).getStartOffset();
        int end = doc.getDefaultRootElement().getElement(3).getStartOffset();
        doc.remove(start, end - start);
        assertEquals(List.of(3), List.copyOf(model.asMap().keySet()));
    }

    @Test
    void setAllReplacesAndClearEmpties() {
        model.setAll(Map.of(0, List.of(m(MarkerSeverity.INFO, "x"))));
        assertEquals(List.of(0), List.copyOf(model.asMap().keySet()));
        model.clear();
        assertTrue(model.isEmpty());
        assertNull(model.maxSeverity());
    }

    @Test
    void customColourOverridesSeverityColour() {
        java.awt.Color c = new java.awt.Color(1, 2, 3);
        assertEquals(c, new ErrorStripModel.Marker(MarkerSeverity.ERROR, "x", c).effectiveColor());
        assertEquals(MarkerSeverity.ERROR.color(), m(MarkerSeverity.ERROR, "x").effectiveColor());
    }
}
