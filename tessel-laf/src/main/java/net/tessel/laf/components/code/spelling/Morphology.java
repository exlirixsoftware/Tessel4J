package net.tessel.laf.components.code.spelling;

import java.util.function.Predicate;

/**
 * Accepts inflected forms (plurals, past tense, ...) of the words a dictionary lists, so a dictionary of base
 * forms does not flag "builds" and "tested".
 */
@FunctionalInterface
public interface Morphology {

    /**
     * Returns whether a lowercase word is a valid form of a known word.
     *
     * @param word  the lowercase word
     * @param known tells whether a lowercase base form is in the dictionary
     * @return {@code true} if the word is derived from a known word
     */
    boolean accepts(String word, Predicate<String> known);
}
