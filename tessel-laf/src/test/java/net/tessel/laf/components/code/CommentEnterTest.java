package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import org.junit.jupiter.api.Test;

/** Tests for Enter inside block and Javadoc comments. */
class CommentEnterTest {

    // ------------------------------------------------------------------ pure rule

    @Test
    void starLineContinues() {
        EditingLogic.CommentBreak b = EditingLogic.blockCommentBreak("     * Some text", "", true);
        assertEquals("\n     * ", b.insert());
        assertEquals(b.insert().length(), b.caret());
    }

    @Test
    void openerAtEndOfLineAlsoClosesTheComment() {
        EditingLogic.CommentBreak b = EditingLogic.blockCommentBreak("    /**", "", false);
        assertEquals("\n     * \n     */", b.insert());
        assertEquals("\n     * ".length(), b.caret());
    }

    @Test
    void openerDoesNotCloseWhenTheCommentAlreadyContinues() {
        assertEquals("\n * ", EditingLogic.blockCommentBreak("/**", "", true).insert());
    }

    @Test
    void openerWithTextAlignsTheStar() {
        assertEquals("\n   * ", EditingLogic.blockCommentBreak("  /* note", "", false).insert());
    }

    @Test
    void beforeTheClosingTokenOnlyIndents() {
        assertEquals("\n ", EditingLogic.blockCommentBreak(" * text", " */", false).insert());
    }

    @Test
    void otherLinesUseANormalBreak() {
        assertNull(EditingLogic.blockCommentBreak("    plain text in a comment", "", false));
        assertNull(EditingLogic.blockCommentBreak("    */", "", false));
    }

    // ------------------------------------------------------------------ through the editor

    private static CodeEditor editor(String text) {
        CodeEditor ed = new CodeEditor();
        ed.setLanguage("Java");
        ed.setText(text);
        return ed;
    }

    private static void enter(CodeEditor ed, int offset) {
        ed.getTextArea().setCaretPosition(offset);
        ed.getEditorAction(EditorActions.INSERT_BREAK)
                .actionPerformed(new ActionEvent(ed.getTextArea(), ActionEvent.ACTION_PERFORMED, ""));
    }

    @Test
    void enterAfterOpeningJavadocCreatesTheBlock() {
        CodeEditor ed = editor("    /**\n    void f() {}\n");
        enter(ed, "    /**".length());
        assertEquals("    /**\n     * \n     */\n    void f() {}\n", ed.getText());
        assertEquals("    /**\n     * ".length(), ed.getTextArea().getCaretPosition());
        ed.undo();
        assertEquals("    /**\n    void f() {}\n", ed.getText(), "one undo step");
        ed.dispose();
    }

    @Test
    void enterOnAStarLineAddsAStar() {
        String text = "/**\n * First line\n */\nclass A {}\n";
        CodeEditor ed = editor(text);
        enter(ed, text.indexOf(" line") + " line".length());
        assertEquals("/**\n * First line\n * \n */\nclass A {}\n", ed.getText());
        ed.dispose();
    }

    @Test
    void enterSplitsALineInsideTheComment() {
        String text = "/*\n * one two\n */";
        CodeEditor ed = editor(text);
        enter(ed, text.indexOf("two"));
        assertEquals("/*\n * one \n * two\n */", ed.getText());
        ed.dispose();
    }

    @Test
    void enterOutsideCommentsIsUnchanged() {
        String text = "/** done */\nint x;";
        CodeEditor ed = editor(text);
        enter(ed, "/** done */".length());
        assertEquals("/** done */\n\nint x;", ed.getText());
        CodeEditor ed2 = editor("// * not a block comment");
        enter(ed2, ed2.getText().length());
        assertEquals("// * not a block comment\n", ed2.getText());
        ed.dispose();
        ed2.dispose();
    }

    @Test
    void insideBlockCommentDetection() {
        CodeEditor ed = editor("/* a\n * b */ int x;\nString s = \"\"\"\n * text\n\"\"\";");
        CodeTextArea a = ed.getTextArea();
        assertTrue(a.isInsideBlockComment(4));
        assertTrue(a.isInsideBlockComment(a.lineStart(1) + 4));
        assertFalse(a.isInsideBlockComment(a.lineEnd(1)), "after */");
        assertFalse(a.isInsideBlockComment(a.lineEnd(3)), "inside a text block");
        ed.dispose();
    }

    @Test
    void enterAtSeveralCaretsContinuesComments() {
        String text = "/**\n * a\n * b\n */";
        CodeEditor ed = editor(text);
        CodeTextArea area = ed.getTextArea();
        area.setCaretPosition(area.lineEnd(1));
        area.getMultiCaret().addCaret(area.lineEnd(2), area.lineEnd(2));
        area.getMultiCaret().newline();
        assertEquals("/**\n * a\n * \n * b\n * \n */", ed.getText());
        ed.dispose();
    }

    // ------------------------------------------------------------------ fold marker styles

    @Test
    void foldMarkerStyleIsConfigurable() {
        CodeEditor ed = new CodeEditor();
        assertEquals(FoldMarkerStyle.BOX, ed.getFoldMarkerStyle());
        ed.setFoldMarkerStyle(FoldMarkerStyle.CHEVRON);
        assertEquals(FoldMarkerStyle.CHEVRON, ed.getFoldMarkerStyle());
        ed.setFoldMarkerStyle(FoldMarkerStyle.TRIANGLE);
        assertEquals(FoldMarkerStyle.TRIANGLE, ed.getFoldMarkerStyle());
        ed.dispose();
    }
}
