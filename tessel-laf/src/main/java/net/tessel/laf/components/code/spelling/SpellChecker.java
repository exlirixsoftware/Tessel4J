package net.tessel.laf.components.code.spelling;

import java.util.List;

/**
 * Decides whether a word is spelled correctly and suggests corrections. Implement it to plug in another engine
 * (Hunspell through JNA, an online service, a domain vocabulary, ...);
 * {@link DictionarySpellChecker} is the built-in implementation. No Swing dependency.
 *
 * <p>The methods are called with single words (letters, possibly with inner apostrophes) from the editor's
 * {@link SpellCheckManager}, on the Event Dispatch Thread, so they must be fast. Implementations that wrap a
 * slow engine should cache.</p>
 */
public interface SpellChecker {

    /**
     * Returns whether a word is spelled correctly.
     *
     * @param word a word, e.g. {@code "colour"} or {@code "don't"}; never empty
     * @return {@code true} if it is correct
     */
    boolean isCorrect(String word);

    /**
     * Suggests corrections, best first.
     *
     * @param word           the misspelled word
     * @param maxSuggestions the most suggestions wanted
     * @return the suggestions in the case style of {@code word}; possibly empty
     */
    List<String> suggest(String word, int maxSuggestions);

    /**
     * Returns whether {@link #addWord(String)} is supported.
     *
     * @return {@code true} if words can be added to the dictionary
     */
    default boolean canLearn() {
        return false;
    }

    /**
     * Adds a word to the user dictionary, so it is correct from now on.
     *
     * @param word the word
     * @throws UnsupportedOperationException if {@link #canLearn()} is {@code false}
     */
    default void addWord(String word) {
        throw new UnsupportedOperationException("this spell checker cannot learn words");
    }
}
