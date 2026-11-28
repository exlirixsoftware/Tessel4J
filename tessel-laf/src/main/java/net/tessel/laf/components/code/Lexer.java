package net.tessel.laf.components.code;

/**
 * A line-oriented lexer.
 *
 * <p>The editor lexes one line at a time. Constructs that span lines (block comments,
 * text blocks, ...) are handled through an integer state: the state returned for line
 * {@code n} is passed as {@code startState} when lexing line {@code n + 1}. The first line
 * always starts with {@link #INITIAL_STATE}.</p>
 *
 * <p>Implementations must be stateless and thread-safe: the same instance is used on the
 * Event Dispatch Thread and on background highlighting threads concurrently. They must not
 * depend on Swing.</p>
 *
 * <p>Contract for {@link #tokenizeLine}: the returned tokens cover every character of the
 * line exactly once, in ascending order, with no gaps. The line never contains line
 * terminators.</p>
 */
public interface Lexer {

    /** The state at the beginning of a document. */
    int INITIAL_STATE = 0;

    /**
     * Tokenizes one line.
     *
     * @param line       the line content without terminator
     * @param startState the end state of the previous line, or {@link #INITIAL_STATE}
     * @return tokens and the state at the end of this line
     */
    LexResult tokenizeLine(CharSequence line, int startState);

    /**
     * Returns the prefix used for line comments (for example {@code "//"}), used by the
     * toggle-comment command.
     *
     * @return the prefix, or {@code null} if the language has no line comments
     */
    String lineCommentPrefix();
}
