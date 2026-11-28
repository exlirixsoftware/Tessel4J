package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Filters and orders completion candidates. No Swing dependency.
 *
 * <p>Score = fuzzy match score + provider priority + kind relevance for the context (members
 * after '.', annotations after '@', variables and keywords otherwise) + locality (names that
 * occur near the caret) + usage history. Items with the same label and kind are merged,
 * keeping the best. Equal scores are ordered by sort text, then label, then provider, so the
 * order is stable.</p>
 */
public final class CompletionRanker {

    /** Weight of one point of provider priority. */
    static final int PRIORITY_WEIGHT = 4;
    /** Bonus for names that also occur near the caret. */
    static final int LOCALITY_BONUS = 50;

    /**
     * An item to rank together with the provider that produced it.
     *
     * @param item       the item
     * @param providerId provider id
     * @param priority   provider priority
     */
    public record Candidate(CompletionItem item, String providerId, int priority) {
    }

    /**
     * A ranked item.
     *
     * @param item       the item
     * @param providerId provider that produced it
     * @param score      the final score
     * @param matches    label indexes to highlight (empty if the filter text is not the label)
     */
    public record Ranked(CompletionItem item, String providerId, int score, int[] matches) {
    }

    /**
     * What the ranker needs to know about the request.
     *
     * @param prefix        the typed prefix
     * @param caseSensitive exact-case matching only
     * @param maxResults    maximum number of results
     * @param afterDot      the prefix follows a '.'
     * @param afterAt       the prefix follows an '@'
     * @param nearbyWords   identifiers occurring near the caret (locality), may be empty
     * @param history       usage history, or {@code null}
     */
    public record Query(String prefix, boolean caseSensitive, int maxResults, boolean afterDot, boolean afterAt,
                        Set<String> nearbyWords, UsageHistory history) {
    }

    private record DedupKey(String label, CompletionItem.Kind kind) {
    }

    private static final Comparator<Ranked> ORDER = Comparator
            .comparingInt((Ranked r) -> -r.score())
            .thenComparing(r -> r.item().sortText() != null ? r.item().sortText() : r.item().label())
            .thenComparing(r -> r.item().label())
            .thenComparing(Ranked::providerId);

    /** Creates a ranker. */
    public CompletionRanker() {
    }

    /**
     * Filters, scores, de-duplicates and sorts candidates.
     *
     * @param candidates all candidates
     * @param q          the query
     * @return the best {@code q.maxResults()} items, best first
     */
    public List<Ranked> rank(List<Candidate> candidates, Query q) {
        FuzzyMatcher matcher = new FuzzyMatcher(q.prefix(), q.caseSensitive());
        Map<DedupKey, Ranked> best = new HashMap<>(64);
        for (Candidate c : candidates) {
            CompletionItem item = c.item();
            FuzzyMatcher.Match m = matcher.match(item.filterText());
            if (m == null) {
                continue;
            }
            int score = m.score()
                    + c.priority() * PRIORITY_WEIGHT
                    + kindBonus(item.kind(), q)
                    + (q.nearbyWords().contains(item.label())
                       ? (item.kind() == CompletionItem.Kind.TEXT ? LOCALITY_BONUS / 2 : LOCALITY_BONUS) : 0)
                    + (q.history() != null ? q.history().bonus(item) : 0)
                    - (item.deprecated() ? 40 : 0);
            int[] highlight = item.filterText().equals(item.label()) ? m.positions() : new int[0];
            Ranked r = new Ranked(item, c.providerId(), score, highlight);
            DedupKey key = new DedupKey(item.label(), item.kind());
            Ranked prev = best.get(key);
            if (prev == null || ORDER.compare(r, prev) < 0) {
                best.put(key, r);
            }
        }
        // a plain word is redundant when a real symbol with the same name is offered
        Set<String> symbols = new HashSet<>();
        for (Ranked r : best.values()) {
            if (r.item().kind() != CompletionItem.Kind.TEXT) {
                symbols.add(r.item().label());
            }
        }
        List<Ranked> out = new ArrayList<>(best.size());
        for (Ranked r : best.values()) {
            if (r.item().kind() != CompletionItem.Kind.TEXT || !symbols.contains(r.item().label())) {
                out.add(r);
            }
        }
        out.sort(ORDER);
        return out.size() > q.maxResults() ? new ArrayList<>(out.subList(0, q.maxResults())) : out;
    }

    /**
     * Returns the context relevance of an item kind.
     *
     * @param kind the kind
     * @param q    the query
     * @return a bonus (may be negative)
     */
    static int kindBonus(CompletionItem.Kind kind, Query q) {
        if (q.afterDot()) {
            return switch (kind) {
                case METHOD, FIELD -> 120;
                case CLASS, INTERFACE, ENUM, PACKAGE -> 40;
                case KEYWORD -> -200;
                case SNIPPET -> -300;
                case TEXT -> -60;
                default -> 0;
            };
        }
        if (q.afterAt()) {
            return switch (kind) {
                case CLASS, INTERFACE -> 100;
                case TEXT -> -60;
                default -> -150;
            };
        }
        return switch (kind) {
            case VARIABLE -> 60;
            case FIELD -> 40;
            case METHOD -> 30;
            case KEYWORD -> 20;
            case CLASS, INTERFACE, ENUM -> 10;
            case TEXT -> -40;
            default -> 0;
        };
    }

    /**
     * Collects identifiers within {@code radius} characters of the caret (excluding the word at
     * the caret), for the locality bonus.
     *
     * @param text   the document text
     * @param caret  the caret offset
     * @param radius characters to look at on each side
     * @return the identifiers
     */
    public static Set<String> nearbyIdentifiers(String text, int caret, int radius) {
        Set<String> out = new HashSet<>();
        int from = Math.max(0, caret - radius);
        int to = Math.min(text.length(), caret + radius);
        int i = from;
        while (i < to && i > 0 && Character.isJavaIdentifierPart(text.charAt(i - 1))) {
            i++; // do not start in the middle of a word
        }
        int wordStart = caret;
        while (wordStart > 0 && Character.isJavaIdentifierPart(text.charAt(wordStart - 1))) {
            wordStart--;
        }
        while (i < to) {
            char c = text.charAt(i);
            if (Character.isJavaIdentifierStart(c)) {
                int s = i;
                while (i < to && Character.isJavaIdentifierPart(text.charAt(i))) {
                    i++;
                }
                if (s != wordStart && i - s > 1) {
                    out.add(text.substring(s, i));
                }
            } else {
                i++;
            }
        }
        return out;
    }
}
