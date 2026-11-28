package net.tessel.laf.components.code;

/**
 * Enum representing different styles for the text caret.
 *
 * <ol>
 *  <li>{@link #VERTICAL_LINE}: A thin vertical line (like <code>DefaultCaret</code>).</li>
 *  <li>{@link #UNDERLINE}: A horizontal line under the text.</li>
 *  <li>{@link #BLOCK}: A filled rectangle covering the character.</li>
 *  <li>{@link #BLOCK_BORDER}: A rectangle border around the character.</li>
 *  <li>{@link #THICK_VERTICAL_LINE}: A thicker vertical line.</li>
 * </ol>
 */
public enum CaretStyle {
    /** A thin (2 px) vertical line before the character. */
    VERTICAL_LINE,
    /** A horizontal bar under the character. */
    UNDERLINE,
    /** A filled rectangle covering the character, which is redrawn in the background colour. */
    BLOCK,
    /** An outlined rectangle around the character. */
    BLOCK_BORDER,
    /** A vertical line about a quarter of a character wide (at least 3 px). */
    THICK_VERTICAL_LINE
}
