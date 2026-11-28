package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Options for find / replace, plus the pure matching routines that use them.
 *
 * @param caseSensitive match case exactly
 * @param wholeWord     only match whole words
 * @param regex         interpret the query as a {@link Pattern regular expression}
 */
public record SearchOptions(boolean caseSensitive, boolean wholeWord, boolean regex) {

    /** Default options: case-insensitive literal search. */
    public static final SearchOptions DEFAULT = new SearchOptions(false, false, false);

    /**
     * Compiles a query into a pattern according to these options.
     *
     * @param query the search text
     * @return the compiled pattern
     * @throws PatternSyntaxException if {@code regex} is set and the query is invalid
     */
    public Pattern compile(String query) {
        String body = regex ? query : Pattern.quote(query);
        if (wholeWord) {
            body = "(?<![\\p{L}\\p{N}_$])(?:" + body + ")(?![\\p{L}\\p{N}_$])";
        }
        int flags = Pattern.MULTILINE;
        if (!caseSensitive) {
            flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        }
        return Pattern.compile(body, flags);
    }

    /**
     * Finds all non-empty matches.
     *
     * @param pattern the compiled pattern
     * @param text    the text to search
     * @param limit   maximum number of matches to return
     * @return a list of {@code {start, end}} pairs in ascending order
     */
    public static List<int[]> findAll(Pattern pattern, CharSequence text, int limit) {
        List<int[]> out = new ArrayList<>();
        Matcher m = pattern.matcher(text);
        while (out.size() < limit && m.find()) {
            if (m.end() > m.start()) {
                out.add(new int[] {m.start(), m.end()});
            }
        }
        return out;
    }

    /**
     * A planned replacement.
     *
     * @param start start offset of the match in the original text
     * @param end   end offset of the match in the original text
     * @param text  the expanded replacement text
     */
    public record Replacement(int start, int end, String text) {
    }

    /**
     * Finds the next (or previous) non-empty match relative to an offset, wrapping around.
     *
     * @param pattern the compiled pattern
     * @param text    the text
     * @param from    for forward search, matches starting at or after this offset are
     *                considered; for backward search, matches starting before it
     * @param forward search direction
     * @return {@code {start, end}} or {@code null} if there is no match at all
     */
    public static int[] findNext(Pattern pattern, CharSequence text, int from, boolean forward) {
        Matcher m = pattern.matcher(text);
        from = Math.max(0, Math.min(from, text.length()));
        if (forward) {
            int pos = from;
            while (pos <= text.length() && m.find(pos)) {
                if (m.end() > m.start()) {
                    return new int[] {m.start(), m.end()};
                }
                pos = m.end() + 1;
            }
            m.reset();
            while (m.find()) {
                if (m.end() > m.start()) {
                    return new int[] {m.start(), m.end()};
                }
            }
            return null;
        }
        int[] best = null;
        int[] last = null;
        while (m.find()) {
            if (m.end() > m.start()) {
                last = new int[] {m.start(), m.end()};
                if (m.start() < from) {
                    best = last;
                }
            }
        }
        return best != null ? best : last;
    }

    /**
     * Plans the replacement of every match in one pass (linear in the text length).
     *
     * @param pattern     the compiled pattern
     * @param text        the text
     * @param replacement the user's replacement ({@code $n} groups expanded in regex mode)
     * @return replacements in ascending order
     */
    public List<Replacement> planReplaceAll(Pattern pattern, CharSequence text, String replacement) {
        String repl = regex ? replacement : Matcher.quoteReplacement(replacement);
        List<Replacement> out = new ArrayList<>();
        Matcher m = pattern.matcher(text);
        StringBuilder sb = new StringBuilder();
        int lastEnd = 0;
        while (m.find()) {
            if (m.end() == m.start()) {
                continue;
            }
            sb.setLength(0);
            int gap = m.start() - lastEnd;
            m.appendReplacement(sb, repl);
            out.add(new Replacement(m.start(), m.end(), sb.substring(gap)));
            lastEnd = m.end();
        }
        return out;
    }

    /**
     * Computes the replacement string for the match beginning at {@code matchStart},
     * expanding group references ({@code $1}) in regex mode.
     *
     * @param pattern     the compiled pattern
     * @param text        the full text
     * @param matchStart  start offset of the match
     * @param replacement the user's replacement text
     * @return the expanded replacement, or {@code null} if there is no match at that offset
     */
    public String expandReplacement(Pattern pattern, CharSequence text, int matchStart, String replacement) {
        Matcher m = pattern.matcher(text);
        if (!m.find(matchStart) || m.start() != matchStart) {
            return null;
        }
        String repl = regex ? replacement : Matcher.quoteReplacement(replacement);
        StringBuilder sb = new StringBuilder();
        m.appendReplacement(sb, repl);
        return sb.substring(matchStart);
    }
}
