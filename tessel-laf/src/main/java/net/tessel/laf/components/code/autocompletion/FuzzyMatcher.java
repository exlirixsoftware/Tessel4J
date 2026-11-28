package net.tessel.laf.components.code.autocompletion;

/**
 * Fuzzy matcher for completion: matches a typed pattern against candidate names and returns a
 * score plus the matched character positions (for bold highlighting).
 *
 * <p>Match kinds, best first: exact, prefix (exact case, then any case), camel-case humps and
 * word boundaries ({@code "sBu"} matches {@code StringBuilder}, {@code "gNI"} matches
 * {@code getNextItem}, {@code "max_v"} matches {@code MAX_VALUE}), substring, and finally any
 * subsequence. Within a kind, matches with the same case as typed, fewer gaps and shorter
 * candidates score higher.</p>
 *
 * <p>One instance is created per pattern and can be used from one thread at a time. No Swing
 * dependency; allocation happens only for successful matches.</p>
 */
public final class FuzzyMatcher {

    /**
     * A successful match.
     *
     * @param score     higher is better; only comparable between candidates of the same pattern
     * @param positions candidate indexes of the matched characters, ascending
     */
    public record Match(int score, int[] positions) {
    }

    /** Score of an exact match. */
    public static final int EXACT = 1200;
    /** Base score of a prefix match with the typed case. */
    public static final int PREFIX = 1000;
    /** Base score of a case-insensitive prefix match. */
    public static final int PREFIX_ANY_CASE = 900;
    /** Base score of a camel-hump / word-boundary match starting at the first character. */
    public static final int HUMPS = 800;
    /** Base score of a camel-hump match starting later in the name. */
    public static final int HUMPS_INNER = 700;
    /** Base score of a substring match. */
    public static final int SUBSTRING = 500;
    /** Base score of a subsequence match. */
    public static final int SUBSEQUENCE = 300;

    private static final int[] NO_POSITIONS = new int[0];

    private final String pattern;
    private final char[] pat;
    private final char[] patLower;
    private final boolean caseSensitive;
    private int[] work = new int[16];

    /**
     * Creates a matcher.
     *
     * @param pattern       the typed prefix
     * @param caseSensitive whether characters must match with exact case
     */
    public FuzzyMatcher(String pattern, boolean caseSensitive) {
        this.pattern = pattern;
        this.pat = pattern.toCharArray();
        this.patLower = pattern.toLowerCase(java.util.Locale.ROOT).toCharArray();
        this.caseSensitive = caseSensitive;
        if (work.length < pat.length) {
            work = new int[pat.length];
        }
    }

    /**
     * Returns the pattern.
     *
     * @return the typed prefix
     */
    public String pattern() {
        return pattern;
    }

    /**
     * Matches a candidate.
     *
     * @param candidate the candidate text
     * @return the match, or {@code null} if the candidate does not match
     */
    public Match match(String candidate) {
        int m = pat.length;
        if (m == 0) {
            return new Match(0, NO_POSITIONS);
        }
        int n = candidate.length();
        if (n < m || !isSubsequence(candidate)) {
            return null; // every kind of match is also a subsequence: reject cheaply
        }
        // prefix (and exact)
        boolean prefixAnyCase = true;
        int sameCase = 0;
        for (int j = 0; j < m; j++) {
            char c = candidate.charAt(j);
            if (c == pat[j]) {
                sameCase++;
            } else if (caseSensitive || Character.toLowerCase(c) != patLower[j]) {
                prefixAnyCase = false;
                break;
            }
        }
        if (prefixAnyCase) {
            int base = sameCase == m ? (n == m ? EXACT : PREFIX) : PREFIX_ANY_CASE;
            return new Match(base + sameCase * 2 - lengthPenalty(n, m), range(0, m));
        }
        Match humps = humps(candidate);
        if (humps != null) {
            return humps;
        }
        int sub = indexOfIgnoreCase(candidate);
        if (sub >= 0) {
            int same = 0;
            for (int j = 0; j < m; j++) {
                if (candidate.charAt(sub + j) == pat[j]) {
                    same++;
                }
            }
            return new Match(SUBSTRING - Math.min(sub, 50) + same * 2 - lengthPenalty(n, m), range(sub, sub + m));
        }
        return subsequence(candidate);
    }

    private boolean isSubsequence(String s) {
        int j = 0;
        int m = pat.length;
        for (int k = 0, n = s.length(); k < n && j < m; k++) {
            if (eq(s.charAt(k), j)) {
                j++;
            }
        }
        return j == m;
    }

    private static int lengthPenalty(int n, int m) {
        return Math.min(30, (n - m) / 2);
    }

    private static int[] range(int from, int to) {
        int[] r = new int[to - from];
        for (int i = 0; i < r.length; i++) {
            r[i] = from + i;
        }
        return r;
    }

    private boolean eq(char c, int j) {
        return c == pat[j] || (!caseSensitive && Character.toLowerCase(c) == patLower[j]);
    }

    /** Whether position {@code i} starts a word: first char, camel hump, after _ $ - . or space, digit run. */
    static boolean isBoundary(String s, int i) {
        if (i == 0) {
            return true;
        }
        char c = s.charAt(i);
        char p = s.charAt(i - 1);
        if (p == '_' || p == '$' || p == '-' || p == '.' || p == ' ' || p == '/') {
            return Character.isLetterOrDigit(c);
        }
        if (Character.isUpperCase(c)) {
            if (!Character.isUpperCase(p)) {
                return true;
            }
            // end of an acronym: "URLConnection" -> 'C'
            return i + 1 < s.length() && Character.isLowerCase(s.charAt(i + 1));
        }
        return Character.isDigit(c) && !Character.isDigit(p);
    }

    /**
     * Each pattern character must match either right after the previous match or at a word
     * boundary; consecutive matches are preferred.
     */
    private Match humps(String s) {
        int m = pat.length;
        int n = s.length();
        int last = -1;
        int jumps = 0;
        int sameCase = 0;
        for (int j = 0; j < m; j++) {
            int found = -1;
            if (last >= 0 && last + 1 < n && eq(s.charAt(last + 1), j)) {
                found = last + 1;
            } else {
                for (int k = last + 1; k < n; k++) {
                    if (isBoundary(s, k) && eq(s.charAt(k), j)) {
                        found = k;
                        break;
                    }
                }
                if (found < 0) {
                    return null;
                }
                if (last >= 0) {
                    jumps++;
                }
            }
            if (s.charAt(found) == pat[j]) {
                sameCase++;
            }
            work[j] = found;
            last = found;
        }
        int[] pos = new int[m];
        System.arraycopy(work, 0, pos, 0, m);
        int base = pos[0] == 0 ? HUMPS : HUMPS_INNER;
        return new Match(base - jumps * 8 + sameCase * 2 - lengthPenalty(n, m), pos);
    }

    private int indexOfIgnoreCase(String s) {
        int m = pat.length;
        int last = s.length() - m;
        outer:
        for (int i = 1; i <= last; i++) {
            for (int j = 0; j < m; j++) {
                if (!eq(s.charAt(i + j), j)) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private Match subsequence(String s) {
        int m = pat.length;
        int n = s.length();
        int k = 0;
        int gaps = 0;
        int sameCase = 0;
        for (int j = 0; j < m; j++) {
            int start = k;
            while (k < n && !eq(s.charAt(k), j)) {
                k++;
            }
            if (k >= n) {
                return null;
            }
            if (j > 0 && k > start) {
                gaps += k - start;
            }
            if (s.charAt(k) == pat[j]) {
                sameCase++;
            }
            work[j] = k;
            k++;
        }
        int[] pos = new int[m];
        System.arraycopy(work, 0, pos, 0, m);
        return new Match(SUBSEQUENCE - Math.min(gaps * 3, 150) - Math.min(pos[0], 50) + sameCase * 2
                - lengthPenalty(n, m), pos);
    }
}
