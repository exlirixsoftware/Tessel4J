package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link JavaLexer}. */
class JavaLexerTest {

    private final JavaLexer lexer = new JavaLexer();

    /** Returns "TYPE:text" strings for non-whitespace tokens. */
    private static List<String> describe(String line, LexResult r) {
        List<String> out = new ArrayList<>();
        for (Token t : r.tokens()) {
            if (t.type() != TokenType.WHITESPACE) {
                out.add(t.type() + ":" + line.substring(t.start(), t.end()));
            }
        }
        return out;
    }

    private List<String> lex(String line) {
        return describe(line, lexer.tokenizeLine(line, Lexer.INITIAL_STATE));
    }

    private static void assertContiguous(String line, LexResult r) {
        int pos = 0;
        for (Token t : r.tokens()) {
            assertEquals(pos, t.start(), "gap or overlap before token " + t);
            pos = t.end();
        }
        assertEquals(line.length(), pos, "tokens must cover the whole line");
    }

    @Test
    void keywordsTypesIdentifiersAndBrackets() {
        assertEquals(List.of("KEYWORD:public", "KEYWORD:class", "TYPE:Foo", "BRACKET:{"), lex("public class Foo {"));
        assertEquals(List.of("TYPE:int", "IDENTIFIER:x", "OPERATOR:=", "NUMBER:1", "OPERATOR:;"), lex("int x = 1;"));
        assertEquals(List.of("IDENTIFIER:MAX_VALUE"), lex("MAX_VALUE"));
        assertEquals(List.of("KEYWORD:non-sealed", "KEYWORD:class", "TYPE:A", "BRACKET:{", "BRACKET:}"),
                lex("non-sealed class A {}"));
    }

    @Test
    void lineComment() {
        assertEquals(List.of("IDENTIFIER:a", "COMMENT:// rest { \"x\""), lex("a // rest { \"x\""));
    }

    @Test
    void blockCommentOnOneLine() {
        assertEquals(List.of("IDENTIFIER:a", "COMMENT:/* c */", "IDENTIFIER:b"), lex("a /* c */ b"));
    }

    @Test
    void multiLineBlockCommentCarriesState() {
        String l1 = "int a; /* start";
        LexResult r1 = lexer.tokenizeLine(l1, Lexer.INITIAL_STATE);
        assertEquals(JavaLexer.STATE_BLOCK_COMMENT, r1.endState());
        assertEquals("COMMENT:/* start", describe(l1, r1).get(describe(l1, r1).size() - 1));

        String l2 = "  still { comment \"";
        LexResult r2 = lexer.tokenizeLine(l2, r1.endState());
        assertEquals(JavaLexer.STATE_BLOCK_COMMENT, r2.endState());
        assertEquals(1, r2.tokens().size());
        assertEquals(TokenType.COMMENT, r2.tokens().get(0).type());

        String l3 = "end */ int b;";
        LexResult r3 = lexer.tokenizeLine(l3, r2.endState());
        assertEquals(Lexer.INITIAL_STATE, r3.endState());
        assertEquals(List.of("COMMENT:end */", "TYPE:int", "IDENTIFIER:b", "OPERATOR:;"), describe(l3, r3));
    }

    @Test
    void javadocCommentWithStarLines() {
        LexResult r1 = lexer.tokenizeLine("/**", Lexer.INITIAL_STATE);
        assertEquals(JavaLexer.STATE_JAVADOC, r1.endState());
        LexResult r2 = lexer.tokenizeLine(" * @param x value", r1.endState());
        assertEquals(TokenType.COMMENT, r2.tokens().get(0).type());
        LexResult r3 = lexer.tokenizeLine(" */", r2.endState());
        assertEquals(Lexer.INITIAL_STATE, r3.endState());
    }

    @Test
    void stringsWithEscapes() {
        assertEquals(List.of("IDENTIFIER:s", "OPERATOR:=", "STRING:\"a\\\"b\\\\\"", "OPERATOR:;"),
                lex("s = \"a\\\"b\\\\\";"));
        assertEquals(List.of("STRING:\"// not a comment\""), lex("\"// not a comment\""));
        assertEquals(List.of("STRING:\"unterminated"), lex("\"unterminated"));
        assertEquals(Lexer.INITIAL_STATE, lexer.tokenizeLine("\"unterminated", 0).endState());
    }

    @Test
    void charLiterals() {
        assertEquals(List.of("CHAR:'a'", "OPERATOR:,", "CHAR:'\\''", "OPERATOR:,", "CHAR:'\\n'"),
                lex("'a', '\\'', '\\n'"));
    }

    @Test
    void textBlocks() {
        String l1 = "String s = \"\"\"";
        LexResult r1 = lexer.tokenizeLine(l1, Lexer.INITIAL_STATE);
        assertEquals(JavaLexer.STATE_TEXT_BLOCK, r1.endState());
        assertEquals("STRING:\"\"\"", describe(l1, r1).get(describe(l1, r1).size() - 1));

        String l2 = "    contains \"quotes\" and \\\"\"\" escaped /* no comment */";
        LexResult r2 = lexer.tokenizeLine(l2, r1.endState());
        assertEquals(JavaLexer.STATE_TEXT_BLOCK, r2.endState());
        assertEquals(1, r2.tokens().size());
        assertEquals(TokenType.STRING, r2.tokens().get(0).type());

        String l3 = "    end\"\"\";";
        LexResult r3 = lexer.tokenizeLine(l3, r2.endState());
        assertEquals(Lexer.INITIAL_STATE, r3.endState());
        assertEquals(List.of("STRING:    end\"\"\"", "OPERATOR:;"), describe(l3, r3));
    }

    @Test
    void numbers() {
        for (String n : new String[] {"0", "42", "1_000_000L", "0x1F", "0XcafeBABEL", "0b1010_1010",
                                      "3.14", "3.14e-2f", "1e10", ".5", "5.", "2D", "0x1.8p3", "077"}) {
            assertEquals(List.of("NUMBER:" + n), lex(n), n);
        }
        assertEquals(List.of("IDENTIFIER:a", "OPERATOR:.", "IDENTIFIER:b"), lex("a.b"));
        assertEquals(List.of("NUMBER:1", "OPERATOR:+", "NUMBER:2"), lex("1+2"));
    }

    @Test
    void annotations() {
        assertEquals(List.of("ANNOTATION:@Override"), lex("@Override"));
        assertEquals(List.of("ANNOTATION:@SuppressWarnings", "BRACKET:(", "STRING:\"x\"", "BRACKET:)"),
                lex("@SuppressWarnings(\"x\")"));
        assertEquals(List.of("ANNOTATION:@java.lang.Deprecated"), lex("@java.lang.Deprecated"));
        assertEquals(List.of("ANNOTATION:@interface", "TYPE:Marker", "BRACKET:{", "BRACKET:}"),
                lex("@interface Marker {}"));
    }

    @Test
    void operatorsDoNotSwallowComments() {
        assertEquals(List.of("IDENTIFIER:a", "OPERATOR:=", "COMMENT:// c"), lex("a =// c"));
        assertEquals(List.of("IDENTIFIER:x", "OPERATOR:>>>=", "NUMBER:2"), lex("x >>>= 2"));
    }

    @Test
    void tokensAlwaysCoverTheLine() {
        String[] lines = {"", "   ", "\t\tint x;", "a /* b", "\"\"\"", "@", "#weird€", "x = 'c", "0x"};
        for (String l : lines) {
            for (int state : new int[] {0, JavaLexer.STATE_BLOCK_COMMENT, JavaLexer.STATE_TEXT_BLOCK,
                                          JavaLexer.STATE_JAVADOC, JavaLexer.STATE_JAVADOC_INLINE}) {
                assertContiguous(l, lexer.tokenizeLine(l, state));
            }
        }
    }

    @Test
    void lineCommentPrefix() {
        assertEquals("//", lexer.lineCommentPrefix());
        assertNull(new PlainTextLexer().lineCommentPrefix());
        assertTrue(new PlainTextLexer().tokenizeLine("a b", 0).tokens().size() == 3);
    }
}
