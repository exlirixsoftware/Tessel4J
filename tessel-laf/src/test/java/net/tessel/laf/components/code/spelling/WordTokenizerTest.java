package net.tessel.laf.components.code.spelling;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests for {@link WordTokenizer}. */
class WordTokenizerTest {

    private static List<String> words(String text, SpellCheckOptions o, boolean string) {
        return WordTokenizer.words(text, o, string).stream().map(WordTokenizer.Word::text).toList();
    }

    private static List<String> words(String text) {
        return words(text, SpellCheckOptions.defaults(), false);
    }

    @Test
    void splitsAtNonLettersAndKeepsApostrophes() {
        assertEquals(List.of("This", "isn't", "dog's", "bone"), words("This isn't a dog's bone, ok?"));
    }

    @Test
    void positionsPointIntoTheText() {
        String text = "  hello, world";
        List<WordTokenizer.Word> w = WordTokenizer.words(text, SpellCheckOptions.defaults(), false);
        assertEquals(2, w.get(0).start());
        assertEquals("hello", text.substring(w.get(0).start(), w.get(0).start() + w.get(0).length()));
        assertEquals(9, w.get(1).start());
    }

    @Test
    void camelCaseAndSnakeCaseAreSplit() {
        assertEquals(List.of("get", "Response", "Code"), words("getResponseCode"));
        assertEquals(List.of("Server", "name"), words("HTTPServer_name"));
        assertEquals(List.of("getresponsecode"), words("getresponsecode"));
        SpellCheckOptions whole = SpellCheckOptions.defaults().withSplitCamelCase(false);
        assertEquals(List.of("getResponseCode"), words("getResponseCode", whole, false));
    }

    @Test
    void shortWordsAndCapitalsAreSkipped() {
        assertEquals(List.of("quick"), words("a is of TODO HTTP quick"));
        SpellCheckOptions o = SpellCheckOptions.defaults().withIgnoreAllCaps(false).withMinWordLength(2);
        assertEquals(List.of("is", "of", "TODO", "HTTP", "quick"), words("a is of TODO HTTP quick", o, false));
    }

    @Test
    void wordsTouchingDigitsAreSkipped() {
        assertEquals(List.of("plain"), words("utf8 0x2A v2 plain"));
        SpellCheckOptions o = SpellCheckOptions.defaults().withIgnoreWordsWithDigits(false);
        assertEquals(List.of("utf", "plain"), words("utf8 plain", o, false));
    }

    @Test
    void urlsAndEmailAddressesAreSkipped() {
        assertEquals(List.of("see", "and", "mail"), words("see https://example.com/some/pathh and name@exampel.org mail"));
        assertEquals(List.of("visit"), words("visit www.exampel.com"));
    }

    @Test
    void escapesInStringLiteralsAreSkipped() {
        assertEquals(List.of("hello", "world"), words("hello\\nworld", SpellCheckOptions.defaults(), true));
        assertEquals(List.of("caf", "latte"), words("caf\\u00e9 latte", SpellCheckOptions.defaults(), true));
        assertEquals(List.of("nhello"), words("\\nhello", SpellCheckOptions.defaults(), false));
    }

    @Test
    void unicodeLettersAreWords() {
        assertEquals(List.of("Grüße", "façade"), words("Grüße façade"));
    }
}
