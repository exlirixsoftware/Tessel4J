package net.tessel.laf.components.code.spelling;

import java.util.function.Predicate;

/**
 * English inflection and a few common derivations: possessives, plurals, {@code -ed}, {@code -ing},
 * {@code -ly}, {@code -er}, {@code -est}, {@code -ness}, {@code -ment}, {@code -ful}, {@code -less},
 * {@code -able}, and the prefixes {@code un-}, {@code re-}, {@code pre-}, {@code non-}, {@code dis-},
 * {@code mis-}, {@code over-}, {@code under-} and {@code out-}. Handles the usual spelling changes (dropped
 * {@code e}, doubled consonant, {@code y} to {@code i}).
 */
public final class EnglishMorphology implements Morphology {

    private static final String[] PREFIXES = {"un", "re", "pre", "non", "dis", "mis", "over", "under", "out", "sub", "inter"};

    @Override
    public boolean accepts(String w, Predicate<String> known) {
        int n = w.length();
        if (n < 4) {
            return false;
        }
        if (w.endsWith("'s") || w.endsWith("s'")) {
            return known.test(w.substring(0, n - 2)) || known.test(w.substring(0, n - 1));
        }
        if (suffixed(w, known)) {
            return true;
        }
        for (String p : PREFIXES) {
            if (w.startsWith(p) && n - p.length() >= 3) {
                String rest = w.substring(p.length());
                if (known.test(rest) || suffixed(rest, known)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean suffixed(String w, Predicate<String> known) {
        int n = w.length();
        if (w.endsWith("ies") && n > 4 && known.test(w.substring(0, n - 3) + "y")) {
            return true;
        }
        if (w.endsWith("ves") && n > 4 && (known.test(w.substring(0, n - 3) + "f") || known.test(w.substring(0, n - 3) + "fe"))) {
            return true;
        }
        if (w.endsWith("es") && n > 3 && known.test(w.substring(0, n - 2))) {
            return true;
        }
        if (w.endsWith("s") && !w.endsWith("ss") && n > 3 && known.test(w.substring(0, n - 1))) {
            return true;
        }
        if (w.endsWith("ied") && n > 4 && known.test(w.substring(0, n - 3) + "y")) {
            return true;
        }
        if (w.endsWith("ed") && n > 3 && (stem(w, 2, known) || known.test(w.substring(0, n - 1)))) {
            return true;
        }
        if (w.endsWith("ing") && n > 4 && (stem(w, 3, known) || known.test(w.substring(0, n - 3) + "e"))) {
            return true;
        }
        if (w.endsWith("ily") && n > 4 && known.test(w.substring(0, n - 3) + "y")) {
            return true;
        }
        if (w.endsWith("ally") && n > 5 && known.test(w.substring(0, n - 4))) {
            return true;
        }
        if (w.endsWith("ly") && n > 3 && (known.test(w.substring(0, n - 2)) || known.test(w.substring(0, n - 2) + "e"))) {
            return true;
        }
        if (w.endsWith("ier") && n > 4 && known.test(w.substring(0, n - 3) + "y")) {
            return true;
        }
        if (w.endsWith("iest") && n > 5 && known.test(w.substring(0, n - 4) + "y")) {
            return true;
        }
        if (w.endsWith("er") && n > 3 && (stem(w, 2, known) || known.test(w.substring(0, n - 1)))) {
            return true;
        }
        if (w.endsWith("est") && n > 4 && (stem(w, 3, known) || known.test(w.substring(0, n - 2)))) {
            return true;
        }
        return derived(w, "ness", known) || derived(w, "ment", known) || derived(w, "ful", known)
                || derived(w, "less", known) || derived(w, "able", known) || derived(w, "ish", known);
    }

    /** The stem after cutting {@code cut} letters: as it is, or with a doubled final consonant undone. */
    private static boolean stem(String w, int cut, Predicate<String> known) {
        String base = w.substring(0, w.length() - cut);
        if (known.test(base)) {
            return true;
        }
        int b = base.length();
        return b > 2 && base.charAt(b - 1) == base.charAt(b - 2) && "bdfgklmnprstvz".indexOf(base.charAt(b - 1)) >= 0
                && known.test(base.substring(0, b - 1));
    }

    private static boolean derived(String w, String suffix, Predicate<String> known) {
        if (!w.endsWith(suffix) || w.length() <= suffix.length() + 2) {
            return false;
        }
        String base = w.substring(0, w.length() - suffix.length());
        return known.test(base) || known.test(base + "e") || base.endsWith("i") && known.test(base.substring(0, base.length() - 1) + "y");
    }
}
