package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.List;

/**
 * Fallback lexer that performs no syntax analysis: it only separates whitespace from text.
 *
 * <p>Immutable and thread-safe.</p>
 */
public final class PlainTextLexer implements Lexer {

    /** Creates a plain-text lexer. */
    public PlainTextLexer() {
        // stateless
    }

    @Override
    public LexResult tokenizeLine(CharSequence line, int startState) {
        List<Token> out = new ArrayList<>();
        int n = line.length();
        int i = 0;
        while (i < n) {
            int start = i;
            boolean ws = Character.isWhitespace(line.charAt(i));
            while (i < n && Character.isWhitespace(line.charAt(i)) == ws) {
                i++;
            }
            out.add(new Token(ws ? TokenType.WHITESPACE : TokenType.IDENTIFIER, start, i - start));
        }
        return new LexResult(out, INITIAL_STATE);
    }

    @Override
    public String lineCommentPrefix() {
        return null;
    }
}
