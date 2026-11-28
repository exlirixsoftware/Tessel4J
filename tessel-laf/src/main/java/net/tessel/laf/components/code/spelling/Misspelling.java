package net.tessel.laf.components.code.spelling;

/**
 * A misspelled word found in the editor.
 *
 * @param line   zero-based line
 * @param column zero-based column (character index in the line)
 * @param offset document offset of the first character
 * @param word   the word as written
 */
public record Misspelling(int line, int column, int offset, String word) {

    /**
     * Returns the number of characters.
     *
     * @return the length of the word
     */
    public int length() {
        return word.length();
    }

    /**
     * Returns the document offset just after the word.
     *
     * @return the end offset
     */
    public int endOffset() {
        return offset + word.length();
    }
}
