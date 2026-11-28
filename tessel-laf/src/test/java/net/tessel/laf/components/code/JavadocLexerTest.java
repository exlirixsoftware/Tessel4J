package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests for Javadoc highlighting in {@link JavaLexer}. */
class JavadocLexerTest {

    private final JavaLexer lexer = new JavaLexer();

    /** "TYPE:text" for every token that is not plain comment text or whitespace. */
    private static List<String> special(String line, LexResult r) {
        List<String> out = new ArrayList<>();
        int pos = 0;
        for (Token t : r.tokens()) {
            assertEquals(pos, t.start(), "tokens must be contiguous");
            pos = t.end();
            if (t.type() != TokenType.COMMENT && t.type() != TokenType.WHITESPACE) {
                out.add(t.type() + ":" + line.substring(t.start(), t.end()));
            }
        }
        assertEquals(line.length(), pos, "tokens must cover the line");
        return out;
    }

    private List<String> doc(String line) {
        return special(line, lexer.tokenizeLine(line, JavaLexer.STATE_JAVADOC));
    }

    @Test
    void javadocStartsItsOwnState() {
        assertEquals(JavaLexer.STATE_JAVADOC, lexer.tokenizeLine("/** Docs", 0).endState());
        assertEquals(JavaLexer.STATE_BLOCK_COMMENT, lexer.tokenizeLine("/* plain", 0).endState());
        assertEquals(Lexer.INITIAL_STATE, lexer.tokenizeLine("/**/ int x;", 0).endState(), "/**/ is an empty block comment");
        assertEquals(List.of("TYPE:int", "IDENTIFIER:x", "OPERATOR:;"),
                special("/** @param a */ int x;", lexer.tokenizeLine("/** @param a */ int x;", 0)).subList(2, 5));
    }

    @Test
    void blockTagsAndTheirReferences() {
        assertEquals(List.of("DOC_TAG:@param", "DOC_REFERENCE:name"), doc(" * @param name the value"));
        assertEquals(List.of("DOC_TAG:@param", "DOC_REFERENCE:<T>"), doc(" * @param <T> element type"));
        assertEquals(List.of("DOC_TAG:@throws", "DOC_REFERENCE:IOException"), doc(" * @throws IOException if it fails"));
        assertEquals(List.of("DOC_TAG:@author"), doc(" * @author Jane Doe"));
        assertEquals(List.of("DOC_TAG:@return"), doc(" * @return the result"));
        assertEquals(List.of("DOC_TAG:@see", "DOC_REFERENCE:java.util.List#add(Object)"),
                doc(" * @see java.util.List#add(Object)"));
    }

    @Test
    void inlineTags() {
        assertEquals(List.of("DOC_TAG:{@link", "DOC_REFERENCE:List#add(int, Object)", "DOC_TAG:}"),
                doc(" * Uses {@link List#add(int, Object)} here."));
        assertEquals(List.of("DOC_TAG:{@link", "DOC_REFERENCE:Map", "DOC_TAG:}"),
                doc(" * See {@link Map the map}."));
        assertEquals(List.of("DOC_TAG:{@code", "DOC_TAG:}"), doc(" * {@code Map<String, List<int[]>>}"));
        assertEquals(List.of("DOC_TAG:{@code", "DOC_TAG:}"), doc(" * {@code new int[] {1, 2}} braces nest"));
    }

    @Test
    void htmlTags() {
        assertEquals(List.of("DOC_HTML:<p>", "DOC_HTML:<b>", "DOC_HTML:</b>"), doc(" * <p>Some <b>bold</b> text"));
        assertEquals(List.of(), doc(" * a < b and x > y"));
    }

    @Test
    void notTags() {
        assertEquals(List.of(), doc(" * mail me at jane@example.com"));
        assertEquals(List.of(), doc(" * just { braces } and @ alone"));
    }

    @Test
    void inlineTagContinuesOnNextLine() {
        LexResult r1 = lexer.tokenizeLine(" * see {@link Foo#bar(int,", JavaLexer.STATE_JAVADOC);
        assertEquals(JavaLexer.STATE_JAVADOC_INLINE, r1.endState());
        LexResult r2 = lexer.tokenizeLine(" *  String)} for details */ int y;", r1.endState());
        List<String> s = special(" *  String)} for details */ int y;", r2);
        assertTrue(s.contains("DOC_TAG:}"));
        assertTrue(s.contains("TYPE:int"));
        assertEquals(Lexer.INITIAL_STATE, r2.endState());
    }

    @Test
    void commentEndInsideInlineTagEndsTheComment() {
        LexResult r = lexer.tokenizeLine(" * {@code x */ int z;", JavaLexer.STATE_JAVADOC);
        assertEquals(Lexer.INITIAL_STATE, r.endState());
        assertTrue(special(" * {@code x */ int z;", r).contains("TYPE:int"));
    }

    @Test
    void markdownDocCommentsHighlightTags() {
        String line = "/// Returns {@link List} items. @since 21";
        LexResult r = lexer.tokenizeLine(line, 0);
        assertEquals(Lexer.INITIAL_STATE, r.endState());
        assertEquals(List.of("DOC_TAG:{@link", "DOC_REFERENCE:List", "DOC_TAG:}", "DOC_TAG:@since"), special(line, r));
        assertFalse(special("// plain @author", lexer.tokenizeLine("// plain @author", 0)).contains("DOC_TAG:@author"));
    }

    @Test
    void docTokensCountAsComments() {
        for (TokenType t : new TokenType[] {TokenType.COMMENT, TokenType.DOC_TAG, TokenType.DOC_REFERENCE, TokenType.DOC_HTML}) {
            assertTrue(t.isComment(), t.name());
        }
        assertFalse(TokenType.STRING.isComment());
    }

    @Test
    void themesWithoutDocColoursFallBackToCommentColour() {
        Theme light = Theme.light();
        java.util.Map<TokenType, java.awt.Color> colors = new java.util.EnumMap<>(light.tokenColors());
        colors.remove(TokenType.DOC_TAG);
        Theme custom = new Theme("Custom", false, light.background(), light.foreground(), light.caret(),
                light.selection(), light.currentLine(), light.gutterBackground(), light.gutterForeground(),
                light.gutterCurrentLine(), light.gutterBorder(), light.bracketMatch(), light.bracketMatchBorder(),
                light.searchMatch(), light.guide(), light.whitespace(), light.foldMarker(),
                light.statusBarBackground(), light.statusBarForeground(), colors);
        assertEquals(light.colorFor(TokenType.COMMENT), custom.colorFor(TokenType.DOC_TAG));
    }
}
