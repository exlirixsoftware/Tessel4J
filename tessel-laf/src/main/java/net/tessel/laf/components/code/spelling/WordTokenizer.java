package net.tessel.laf.components.code.spelling;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the words to check in a piece of text. It skips URLs and e-mail addresses, escape sequences in string
 * literals ({@code \n}, {@code é}), words that touch digits, and splits {@code camelCase} and
 * {@code snake_case}. No Swing dependency.
 */
public final class WordTokenizer {

    private static final Pattern SKIP = Pattern.compile(
            "(?:https?|ftp|file)://\\S+|\\bwww\\.\\S+|[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");

    private WordTokenizer() {
    }

    /**
     * A word to check.
     *
     * @param start  index of the first character in the text
     * @param length number of characters
     * @param text   the word
     */
    public record Word(int start, int length, String text) {
    }

    /**
     * Returns the words of a text that are worth checking under the options.
     *
     * @param text           the text (one line, or a comment or string token)
     * @param options        the options (minimum length, capitals, digits, camelCase)
     * @param stringLiteral  {@code true} if the text is the body of a string or character literal, so that a
     *                       backslash starts an escape sequence
     * @return the words in order
     */
    public static List<Word> words(CharSequence text, SpellCheckOptions options, boolean stringLiteral) {
        List<Word> out = new ArrayList<>();
        boolean[] skip = new boolean[text.length()];
        Matcher m = SKIP.matcher(text);
        while (m.find()) {
            for (int i = m.start(); i < m.end(); i++) {
                skip[i] = true;
            }
        }
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (stringLiteral && c == '\\') {
                i += escapeLength(text, i);
                continue;
            }
            if (!Character.isLetter(c) || skip[i]) {
                i++;
                continue;
            }
            int start = i;
            while (i < n && !skip[i] && (Character.isLetter(text.charAt(i)) || isInnerApostrophe(text, i))) {
                i++;
            }
            addRun(out, text, start, i, options);
        }
        return out;
    }

    private static int escapeLength(CharSequence text, int at) {
        int n = text.length();
        if (at + 1 >= n) {
            return 1;
        }
        if (text.charAt(at + 1) == 'u') {
            int i = at + 2;
            while (i < n && i < at + 6 && Character.digit(text.charAt(i), 16) >= 0) {
                i++;
            }
            return i - at;
        }
        return 2;
    }

    private static boolean isInnerApostrophe(CharSequence text, int i) {
        char c = text.charAt(i);
        return (c == '\'' || c == '’') && i > 0 && i + 1 < text.length()
                && Character.isLetter(text.charAt(i - 1)) && Character.isLetter(text.charAt(i + 1));
    }

    private static void addRun(List<Word> out, CharSequence text, int start, int end, SpellCheckOptions o) {
        if (o.ignoreWordsWithDigits()
                && (start > 0 && Character.isDigit(text.charAt(start - 1))
                || end < text.length() && Character.isDigit(text.charAt(end)))) {
            return;
        }
        if (!o.splitCamelCase()) {
            addPart(out, text, start, end, o);
            return;
        }
        int partStart = start;
        for (int i = start + 1; i < end; i++) {
            char prev = text.charAt(i - 1);
            char cur = text.charAt(i);
            boolean hump = Character.isLowerCase(prev) && Character.isUpperCase(cur);
            boolean acronymEnd = Character.isUpperCase(prev) && Character.isUpperCase(cur)
                    && i + 1 < end && Character.isLowerCase(text.charAt(i + 1));
            if (hump || acronymEnd) {
                addPart(out, text, partStart, i, o);
                partStart = i;
            }
        }
        addPart(out, text, partStart, end, o);
    }

    private static void addPart(List<Word> out, CharSequence text, int start, int end, SpellCheckOptions o) {
        String w = text.subSequence(start, end).toString();
        if (w.length() < o.minWordLength()) {
            return;
        }
        boolean allCaps = w.length() > 1 && w.equals(w.toUpperCase(java.util.Locale.ROOT))
                && !w.equals(w.toLowerCase(java.util.Locale.ROOT));
        if (allCaps && o.ignoreAllCaps()) {
            return;
        }
        out.add(new Word(start, end - start, w));
    }
}
