package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests for clickable fold placeholders, preview mode and the highlighter start state. */
class FoldPlaceholderTest {

    private CodeTextArea area;

    @BeforeEach
    void setUp() {
        area = new CodeTextArea(new JavaLexer());
        area.setTextWithoutUndo("if (x) {\n    a();\n} else {\n    b();\n}\n");
        area.setSize(500, 300);
        area.getFoldModel().setRegions(List.of(new FoldModel.FoldRegion(0, 2), new FoldModel.FoldRegion(2, 4)));
    }

    @Test
    void placeholderTextDependsOnClosingLine() {
        assertEquals("…", area.foldPlaceholderText(0));   // "} else {" stays visible
        assertEquals("…}", area.foldPlaceholderText(2));  // bare "}" is hidden
    }

    @Test
    void placeholderIsHitOnlyWhenCollapsed() {
        assertNull(area.foldPlaceholderBounds(0));
        assertTrue(area.getFoldModel().collapse(0));
        Rectangle b = area.foldPlaceholderBounds(0);
        assertNotNull(b);
        Point inside = new Point(b.x + b.width / 2, b.y + b.height / 2);
        assertEquals(0, area.foldPlaceholderAt(inside));
        assertEquals(-1, area.foldPlaceholderAt(new Point(b.x - 20, inside.y)), "text left of it");
        assertEquals(-1, area.foldPlaceholderAt(new Point(b.x + b.width + 30, inside.y)), "space right of it");
    }

    @Test
    void placeholderStartsOneCharacterAfterTheLineEnd() throws Exception {
        area.getFoldModel().collapse(0);
        Rectangle b = area.foldPlaceholderBounds(0);
        int endX = (int) area.modelToView2D(area.lineEnd(0)).getX();
        assertEquals(endX + area.getCharWidth(), b.x);
    }

    @Test
    void unfoldFromPlaceholderExpands() {
        area.getFoldModel().collapse(0);
        area.unfoldFromPlaceholder(0);
        assertFalse(area.getFoldModel().isCollapsed(0));
        assertNull(area.foldPlaceholderBounds(0));
    }

    @Test
    void previewModeDisablesEditingAndCaret() {
        area.setPreviewMode(true);
        assertTrue(area.isPreviewMode());
        assertFalse(area.isEditable());
        assertFalse(area.isFocusable());
        assertFalse(area.getCaret().isVisible());
    }

    @Test
    void highlighterHonoursInitialState() {
        CodeTextArea preview = new CodeTextArea(new JavaLexer());
        preview.setTextWithoutUndo("still comment */ int x;");
        preview.getSyntaxHighlighter().setInitialState(JavaLexer.STATE_BLOCK_COMMENT);
        Token[] tokens = preview.getSyntaxHighlighter().getTokens(0);
        assertEquals(TokenType.COMMENT, tokens[0].type());
        assertEquals("still comment */".length(), tokens[0].length());
    }

    @Test
    void startStateOfALineInsideABlockComment() {
        CodeTextArea a = new CodeTextArea(new JavaLexer());
        a.setTextWithoutUndo("void f() { /* open\n  inside\n */ }\n");
        assertEquals(JavaLexer.STATE_BLOCK_COMMENT, a.getSyntaxHighlighter().getStartState(1));
        assertEquals(Lexer.INITIAL_STATE, a.getSyntaxHighlighter().getStartState(0));
    }
}
