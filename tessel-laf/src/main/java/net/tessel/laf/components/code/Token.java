package net.tessel.laf.components.code;

import java.util.Objects;

/**
 * An immutable token within a single line of text.
 *
 * @param type   the token category
 * @param start  start offset relative to the beginning of the line
 * @param length number of characters covered by the token (always &gt; 0)
 */
public record Token(TokenType type, int start, int length) {

    /**
     * Validates the components.
     *
     * @throws IllegalArgumentException if {@code start} is negative or {@code length} is not positive
     */
    public Token {
        Objects.requireNonNull(type, "type");
        if (start < 0) {
            throw new IllegalArgumentException("start < 0: " + start);
        }
        if (length <= 0) {
            throw new IllegalArgumentException("length <= 0: " + length);
        }
    }

    /**
     * Returns the exclusive end offset of this token relative to the line start.
     *
     * @return {@code start + length}
     */
    public int end() {
        return start + length;
    }
}
