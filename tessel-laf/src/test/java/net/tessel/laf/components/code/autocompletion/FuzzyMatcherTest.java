package net.tessel.laf.components.code.autocompletion;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for {@link FuzzyMatcher}. */
class FuzzyMatcherTest {

    private static FuzzyMatcher.Match m(String pattern, String candidate) {
        return new FuzzyMatcher(pattern, false).match(candidate);
    }

    @Test
    void prefixMatchesInAnyCaseWithExactCasePreferred() {
        FuzzyMatcher.Match exact = m("Str", "String");
        FuzzyMatcher.Match lower = m("str", "String");
        assertNotNull(exact);
        assertNotNull(lower);
        assertArrayEquals(new int[] {0, 1, 2}, exact.positions());
        assertTrue(exact.score() > lower.score(), "typed case wins");
        assertTrue(m("String", "String").score() > exact.score(), "exact match is best");
    }

    @Test
    void camelHumps() {
        FuzzyMatcher.Match sb = m("sBu", "StringBuilder");
        assertNotNull(sb);
        assertArrayEquals(new int[] {0, 6, 7}, sb.positions());
        assertArrayEquals(new int[] {0, 3, 7}, m("gNI", "getNextItem").positions());
        assertArrayEquals(new int[] {0, 5}, m("aL", "ArrayList").positions());
        assertNotNull(m("URLC", "URLConnection"));
        assertNotNull(m("hm", "HashMap"));
    }

    @Test
    void underscoreAndWordBoundaries() {
        FuzzyMatcher.Match mv = m("maxV", "MAX_VALUE");
        assertNotNull(mv);
        assertArrayEquals(new int[] {0, 1, 2, 4}, mv.positions());
        assertNotNull(m("mv", "MAX_VALUE"));
        assertNotNull(m("toS", "to_string"));
    }

    @Test
    void substringThenSubsequence() {
        FuzzyMatcher.Match sub = m("List", "ArrayList");
        FuzzyMatcher.Match seq = m("ays", "ArrayList"); // a, y and s are no word starts
        assertNotNull(sub);
        assertNotNull(seq);
        assertTrue(sub.score() >= FuzzyMatcher.HUMPS_INNER - 50, "inner hump / substring");
        assertTrue(seq.score() < FuzzyMatcher.SUBSTRING);
        assertNull(m("xyz", "ArrayList"));
        assertNull(m("ArrayListX", "ArrayList"));
    }

    @Test
    void kindsAreOrdered() {
        int prefix = m("Arr", "ArrayList").score();
        int humps = m("AL", "ArrayList").score();
        int substring = m("rray", "ArrayList").score();
        int subsequence = m("Ays", "ArrayList").score();
        assertTrue(prefix > humps && humps > substring && substring > subsequence,
                prefix + " > " + humps + " > " + substring + " > " + subsequence);
    }

    @Test
    void caseSensitiveMode() {
        FuzzyMatcher cs = new FuzzyMatcher("str", true);
        assertNull(cs.match("String"));
        assertNotNull(cs.match("strip"));
    }

    @Test
    void emptyPatternMatchesEverything() {
        FuzzyMatcher.Match e = m("", "anything");
        assertNotNull(e);
        assertArrayEquals(new int[0], e.positions());
    }
}
