package net.tessel.laf.components.code;

import java.util.List;

/**
 * The outcome of lexing one line: its tokens and the lexer state at the end of the line.
 *
 * @param tokens   tokens covering the whole line contiguously, in order (unmodifiable)
 * @param endState lexer state to feed into the next line (e.g. "inside block comment")
 */
public record LexResult(List<Token> tokens, int endState) {

    /**
     * Creates a result, defensively copying the token list.
     */
    public LexResult {
        tokens = List.copyOf(tokens);
    }
}
