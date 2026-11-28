package net.tessel.laf.components.code;

/**
 * Categories of lexical tokens produced by a {@link Lexer}.
 *
 * <p>This type has no Swing dependency so lexers can be unit-tested in isolation.</p>
 */
public enum TokenType {
    /** Reserved word of the language (for example {@code class}, {@code if}). */
    KEYWORD,
    /** Type name: primitive types and identifiers recognised as types. */
    TYPE,
    /** String literal, including text blocks. */
    STRING,
    /** Character literal. */
    CHAR,
    /** Numeric literal. */
    NUMBER,
    /** Line or block comment. */
    COMMENT,
    /** Annotation such as {@code @Override}. */
    ANNOTATION,
    /** Operator or punctuation character. */
    OPERATOR,
    /** One of the brackets ( ) [ ] &#123; &#125;. */
    BRACKET,
    /** Any other identifier or unclassified text. */
    IDENTIFIER,
    /** Spaces and tabs. */
    WHITESPACE,
    /**
     * Documentation-comment tag: a block tag such as {@code @param} or {@code @author}, or an
     * inline tag such as <code>&#123;@link</code> together with its closing brace.
     */
    DOC_TAG,
    /**
     * The target of a documentation tag: a {@code @param} name, a {@code @throws} type, or a
     * {@code @see} / <code>&#123;@link&#125;</code> reference such as {@code List#add(Object)}.
     */
    DOC_REFERENCE,
    /** An HTML tag inside a documentation comment, such as {@code <p>} or {@code </code>}. */
    DOC_HTML;

    /**
     * Returns whether this token is part of a comment (plain or documentation comment).
     *
     * @return {@code true} for {@link #COMMENT} and the {@code DOC_*} types
     */
    public boolean isComment() {
        return this == COMMENT || this == DOC_TAG || this == DOC_REFERENCE || this == DOC_HTML;
    }
}
