package net.tessel.laf.components.code.autocompletion;

import java.util.Objects;

/**
 * A replacement of the document range {@code [start, end)} by {@code text}, in offsets of the
 * {@link CompletionContext#text() context snapshot}.
 *
 * @param start start offset (inclusive)
 * @param end   end offset (exclusive), {@code >= start}
 * @param text  the replacement text
 */
public record TextEdit(int start, int end, String text) {

    /**
     * Validates the components.
     */
    public TextEdit {
        Objects.requireNonNull(text, "text");
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("bad range " + start + ".." + end);
        }
    }

    /**
     * Creates an insertion.
     *
     * @param offset where to insert
     * @param text   the text
     * @return the edit
     */
    public static TextEdit insert(int offset, String text) {
        return new TextEdit(offset, offset, text);
    }
}
