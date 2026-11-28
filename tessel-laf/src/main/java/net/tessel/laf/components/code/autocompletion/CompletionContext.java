package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.TokenType;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Immutable snapshot describing one completion request. Providers read everything from here;
 * the text is a copy, so it is safe to use on background threads.
 *
 * @param text           the whole document text at request time ({@code \n} line breaks)
 * @param caret          caret offset in {@code text}
 * @param line           zero-based caret line
 * @param column         zero-based caret column (character index in the line)
 * @param prefix         the identifier characters immediately before the caret
 * @param prefixStart    offset where {@code prefix} starts
 * @param tokenText      text of the token at or before the caret, or {@code ""}
 * @param tokenType      type of that token, or {@code null}
 * @param insideString   whether the caret is inside a string, char literal or text block
 * @param insideComment  whether the caret is inside a comment
 * @param languageId     the editor language, e.g. {@code "Java"}
 * @param triggerKind    why completion was requested
 * @param triggerChar    the trigger character for {@link TriggerKind#TRIGGER_CHARACTER},
 *                       otherwise {@code '\0'}
 * @param file           the edited file, or {@code null} for an unsaved buffer
 */
public record CompletionContext(
        String text,
        int caret,
        int line,
        int column,
        String prefix,
        int prefixStart,
        String tokenText,
        TokenType tokenType,
        boolean insideString,
        boolean insideComment,
        String languageId,
        TriggerKind triggerKind,
        char triggerChar,
        Path file) {

    /** Why completion was requested. */
    public enum TriggerKind {
        /** Explicitly, e.g. Ctrl+Space. */
        INVOKED,
        /** A trigger character such as '.' or '@' was typed. */
        TRIGGER_CHARACTER,
        /** Automatically while typing an identifier. */
        TYPING
    }

    /**
     * Validates the components.
     */
    public CompletionContext {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(prefix, "prefix");
        Objects.requireNonNull(languageId, "languageId");
        Objects.requireNonNull(triggerKind, "triggerKind");
        tokenText = tokenText == null ? "" : tokenText;
        if (caret < 0 || caret > text.length()) {
            throw new IllegalArgumentException("caret out of range: " + caret);
        }
    }

    /**
     * Returns the character immediately before the prefix (e.g. '.' for member access).
     *
     * @return the character, or {@code '\0'} at the start of the document
     */
    public char charBeforePrefix() {
        return prefixStart > 0 ? text.charAt(prefixStart - 1) : '\0';
    }

    /**
     * Returns whether the prefix directly follows a '.' (member access).
     *
     * @return {@code true} after a dot
     */
    public boolean afterDot() {
        return charBeforePrefix() == '.';
    }

    /**
     * Returns whether the prefix directly follows an '@' (annotation).
     *
     * @return {@code true} after an at sign
     */
    public boolean afterAt() {
        return charBeforePrefix() == '@';
    }

    /**
     * Returns whether the caret is inside a string literal or comment.
     *
     * @return {@code true} inside a string or comment
     */
    public boolean insideStringOrComment() {
        return insideString || insideComment;
    }

    /**
     * Builds a context for plain text (used by tests and simple tools): computes line, column
     * and prefix from {@code text} and {@code caret}.
     *
     * @param text       the text
     * @param caret      caret offset
     * @param languageId language id
     * @param kind       trigger kind
     * @return the context
     */
    public static CompletionContext of(String text, int caret, String languageId, TriggerKind kind) {
        int start = caret;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) {
            start--;
        }
        int lineStart = text.lastIndexOf('\n', Math.max(0, caret - 1)) + 1;
        if (caret == 0) {
            lineStart = 0;
        }
        int line = 0;
        for (int i = 0; i < lineStart; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        char trigger = kind == TriggerKind.TRIGGER_CHARACTER && caret > 0 ? text.charAt(caret - 1) : '\0';
        return new CompletionContext(text, caret, line, caret - lineStart, text.substring(start, caret), start,
                text.substring(start, caret), null, false, false, languageId, kind, trigger, null);
    }
}
