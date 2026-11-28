package net.tessel.laf.components.code.spelling;

/**
 * What the {@link SpellCheckManager} looks at. Immutable; the {@code with} methods return modified copies.
 *
 * @param checkComments        check comments (the text of Javadoc too, but not tags, references and HTML)
 * @param checkStrings         check string and character literals
 * @param checkIdentifiers     check identifiers and type names, split at camelCase humps and underscores
 * @param checkPlainText       check everything in a plain-text document (the language "Plain Text")
 * @param minWordLength        shorter words are not checked
 * @param ignoreAllCaps        skip words in capitals such as {@code HTTP} or {@code TODO}
 * @param ignoreWordsWithDigits skip words that touch a digit ({@code utf8}, {@code 0x2A}, {@code v2})
 * @param splitCamelCase       check the parts of {@code camelCase} and {@code HTTPServer} separately
 * @param maxSuggestions       the most suggestions offered for a word
 */
public record SpellCheckOptions(
        boolean checkComments,
        boolean checkStrings,
        boolean checkIdentifiers,
        boolean checkPlainText,
        int minWordLength,
        boolean ignoreAllCaps,
        boolean ignoreWordsWithDigits,
        boolean splitCamelCase,
        int maxSuggestions) {

    /**
     * Validates the numbers.
     */
    public SpellCheckOptions {
        minWordLength = Math.max(1, minWordLength);
        maxSuggestions = Math.max(1, maxSuggestions);
    }

    /**
     * Returns the default options: comments, strings and plain text are checked, identifiers are not; words of
     * fewer than three letters, capitals and words with digits are skipped; camelCase is split; eight suggestions.
     *
     * @return the defaults
     */
    public static SpellCheckOptions defaults() {
        return new SpellCheckOptions(true, true, false, true, 3, true, true, true, 8);
    }

    /**
     * Returns a copy with another {@code checkComments}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withCheckComments(boolean value) {
        return new SpellCheckOptions(value, checkStrings, checkIdentifiers, checkPlainText, minWordLength,
                ignoreAllCaps, ignoreWordsWithDigits, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code checkStrings}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withCheckStrings(boolean value) {
        return new SpellCheckOptions(checkComments, value, checkIdentifiers, checkPlainText, minWordLength,
                ignoreAllCaps, ignoreWordsWithDigits, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code checkIdentifiers}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withCheckIdentifiers(boolean value) {
        return new SpellCheckOptions(checkComments, checkStrings, value, checkPlainText, minWordLength,
                ignoreAllCaps, ignoreWordsWithDigits, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code checkPlainText}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withCheckPlainText(boolean value) {
        return new SpellCheckOptions(checkComments, checkStrings, checkIdentifiers, value, minWordLength,
                ignoreAllCaps, ignoreWordsWithDigits, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code minWordLength}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withMinWordLength(int value) {
        return new SpellCheckOptions(checkComments, checkStrings, checkIdentifiers, checkPlainText, value,
                ignoreAllCaps, ignoreWordsWithDigits, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code ignoreAllCaps}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withIgnoreAllCaps(boolean value) {
        return new SpellCheckOptions(checkComments, checkStrings, checkIdentifiers, checkPlainText, minWordLength,
                value, ignoreWordsWithDigits, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code ignoreWordsWithDigits}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withIgnoreWordsWithDigits(boolean value) {
        return new SpellCheckOptions(checkComments, checkStrings, checkIdentifiers, checkPlainText, minWordLength,
                ignoreAllCaps, value, splitCamelCase, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code splitCamelCase}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withSplitCamelCase(boolean value) {
        return new SpellCheckOptions(checkComments, checkStrings, checkIdentifiers, checkPlainText, minWordLength,
                ignoreAllCaps, ignoreWordsWithDigits, value, maxSuggestions);
    }

    /**
     * Returns a copy with another {@code maxSuggestions}.
     *
     * @param value the new value
     * @return the copy
     */
    public SpellCheckOptions withMaxSuggestions(int value) {
        return new SpellCheckOptions(checkComments, checkStrings, checkIdentifiers, checkPlainText, minWordLength,
                ignoreAllCaps, ignoreWordsWithDigits, splitCamelCase, value);
    }
}
