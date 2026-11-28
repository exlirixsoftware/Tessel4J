package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.PlainDocument;
import org.junit.jupiter.api.Test;

/** Tests for {@link FoldModel}, in particular which lines a collapsed fold hides. */
class FoldModelTest {

    /** Builds a fold model for a text; braces are taken literally (the test texts have none in strings). */
    private static FoldModel foldsFor(String text) throws BadLocationException {
        PlainDocument doc = new PlainDocument();
        doc.insertString(0, text, null);
        FoldModel fm = new FoldModel();
        fm.install(doc);
        Element root = doc.getDefaultRootElement();
        fm.setRegions(FoldModel.computeRegions(root.getElementCount(), line -> {
            Element el = root.getElement(line);
            try {
                String s = doc.getText(el.getStartOffset(), el.getEndOffset() - el.getStartOffset() - 1);
                return s.replaceAll("[^{}]", "").toCharArray();
            } catch (BadLocationException e) {
                return new char[0];
            }
        }));
        return fm;
    }

    private static final String IF_ELSE = String.join("\n",
            "if (x) {",      // 0  fold A: 0..2
            "    a();",      // 1
            "} else {",      // 2  fold B: 2..4
            "    b();",      // 3
            "}",             // 4
            "done();");      // 5

    @Test
    void collapsingIfKeepsElseLineVisible() throws BadLocationException {
        FoldModel fm = foldsFor(IF_ELSE);
        assertTrue(fm.collapse(0));
        assertTrue(fm.isHidden(1));
        assertFalse(fm.isHidden(2), "'} else {' stays visible");
        assertFalse(fm.hidesClosingLine(0));
        assertEquals(1, fm.lineToRow(2));
        assertEquals(2, fm.rowToLine(1));
    }

    @Test
    void bothBranchesCanBeFoldedIndependently() throws BadLocationException {
        FoldModel fm = foldsFor(IF_ELSE);
        assertTrue(fm.collapse(0));
        assertTrue(fm.collapse(2), "else fold is still reachable");
        assertTrue(fm.isHidden(1));
        assertFalse(fm.isHidden(2));
        assertTrue(fm.isHidden(3));
        assertTrue(fm.isHidden(4), "bare '}' is hidden");
        assertEquals(3, fm.visibleRowCount(6)); // lines 0, 2, 5
        assertEquals(5, fm.rowToLine(2));
        fm.expand(0);
        assertFalse(fm.isHidden(1));
        assertTrue(fm.isHidden(3));
    }

    @Test
    void bareClosingLinesAreHidden() throws BadLocationException {
        for (String closing : new String[] {"}", "  };", "});", "}, // end", "}]"}) {
            FoldModel fm = foldsFor("run(() -> {\n  a();\n" + closing + "\nnext();");
            assertTrue(fm.collapse(0), closing);
            assertTrue(fm.isHidden(2), "hidden: " + closing);
            assertTrue(fm.hidesClosingLine(0), closing);
        }
    }

    @Test
    void closingLinesWithCodeStayVisible() throws BadLocationException {
        for (String closing : new String[] {"} catch (Exception e) {", "} finally {", "} while (x);", "return 1; }"}) {
            FoldModel fm = foldsFor("try {\n  a();\n" + closing + "\n  b();\n}");
            assertTrue(fm.collapse(0), closing);
            assertTrue(fm.isHidden(1), closing);
            assertFalse(fm.isHidden(2), "visible: " + closing);
        }
    }

    @Test
    void emptyBlockWithCodeOnClosingLineCannotCollapse() throws BadLocationException {
        FoldModel fm = foldsFor("if (x) {\n} else {\n  b();\n}");
        assertFalse(fm.collapse(0), "nothing to hide between '{' and '} else {'");
        assertFalse(fm.isCollapsed(0));
        assertTrue(fm.collapse(1));
    }

    @Test
    void collapseAllSkipsFoldsWithNothingToHide() throws BadLocationException {
        FoldModel fm = foldsFor("if (x) {\n} else {\n  b();\n}");
        fm.collapseAll();
        assertFalse(fm.isCollapsed(0));
        assertTrue(fm.isCollapsed(1));
    }
}
