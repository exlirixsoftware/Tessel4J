package net.tessel.laf.components.code.autocompletion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for {@link CompletionRanker} and {@link UsageHistory}. */
class CompletionRankerTest {

    private static CompletionRanker.Candidate c(String label, CompletionItem.Kind kind, int priority) {
        return new CompletionRanker.Candidate(CompletionItem.builder(label, kind).build(), "p" + priority, priority);
    }

    private static CompletionRanker.Query q(String prefix, UsageHistory h) {
        return new CompletionRanker.Query(prefix, false, 200, false, false, Set.of(), h);
    }

    private static List<String> labels(List<CompletionRanker.Ranked> r) {
        return r.stream().map(x -> x.item().label()).toList();
    }

    @Test
    void matchQualityDecidesFirst() {
        List<CompletionRanker.Candidate> cands = List.of(
                c("ArrayList", CompletionItem.Kind.CLASS, 15),
                c("Array", CompletionItem.Kind.CLASS, 15),
                c("CharArrayReader", CompletionItem.Kind.CLASS, 15),
                c("AbstractList", CompletionItem.Kind.CLASS, 15));
        List<CompletionRanker.Ranked> r = new CompletionRanker().rank(cands, q("Arr", null));
        assertEquals(List.of("Array", "ArrayList", "CharArrayReader"), labels(r));
        assertEquals(List.of("AbstractList", "ArrayList"),
                labels(new CompletionRanker().rank(cands, q("AL", null))).subList(0, 2).stream().sorted().toList());
    }

    @Test
    void usageHistoryLiftsAcceptedItems() {
        AtomicLong now = new AtomicLong(1_000_000_000L);
        UsageHistory h = new UsageHistory(null, now::get);
        List<CompletionRanker.Candidate> cands = List.of(
                c("count", CompletionItem.Kind.VARIABLE, 40),
                c("counter", CompletionItem.Kind.VARIABLE, 40));
        assertEquals("count", labels(new CompletionRanker().rank(cands, q("cou", h))).get(0));
        for (int i = 0; i < 5; i++) {
            h.record(cands.get(1).item());
        }
        assertEquals("counter", labels(new CompletionRanker().rank(cands, q("cou", h))).get(0));
        // after many half-lives the boost has decayed
        now.addAndGet((long) (UsageHistory.HALF_LIFE_DAYS * 10 * 86_400_000L));
        assertEquals("count", labels(new CompletionRanker().rank(cands, q("cou", h))).get(0));
    }

    @Test
    void historyPersistsAndClears(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("usage-Java.properties");
        UsageHistory h = new UsageHistory(file, System::currentTimeMillis);
        CompletionItem item = CompletionItem.builder("println", CompletionItem.Kind.METHOD).build();
        h.record(item);
        h.record(item);
        h.save();
        assertTrue(Files.exists(file));
        UsageHistory loaded = new UsageHistory(file, System::currentTimeMillis);
        assertTrue(loaded.bonus(item) > 0);
        assertEquals(h.bonus(item), loaded.bonus(item));
        loaded.clear();
        assertEquals(0, loaded.bonus(item));
        assertTrue(Files.notExists(file));
    }

    @Test
    void duplicatesAreMergedKeepingTheBest() {
        List<CompletionRanker.Candidate> cands = List.of(
                c("names", CompletionItem.Kind.TEXT, 0),
                c("names", CompletionItem.Kind.VARIABLE, 40),
                c("names", CompletionItem.Kind.VARIABLE, 10));
        List<CompletionRanker.Ranked> r = new CompletionRanker().rank(cands, q("na", null));
        assertEquals(1, r.size(), "one per label+kind, and the plain word is dropped next to the symbol");
        assertEquals(CompletionItem.Kind.VARIABLE, r.get(0).item().kind());
        assertEquals("p40", r.get(0).providerId());
        List<CompletionRanker.Ranked> kinds = new CompletionRanker().rank(List.of(
                c("size", CompletionItem.Kind.FIELD, 10),
                c("size", CompletionItem.Kind.METHOD, 10),
                c("size", CompletionItem.Kind.METHOD, 50)), q("si", null));
        assertEquals(2, kinds.size(), "different kinds with the same label stay");
    }

    @Test
    void equalScoresHaveAStableOrder() {
        List<CompletionRanker.Candidate> cands = new ArrayList<>();
        for (String s : new String[] {"beta", "alpha", "gamma"}) {
            cands.add(new CompletionRanker.Candidate(
                    CompletionItem.builder(s, CompletionItem.Kind.KEYWORD).build(), "k", 0));
        }
        assertEquals(List.of("alpha", "beta", "gamma"), labels(new CompletionRanker().rank(cands, q("", null))));
        cands.add(0, new CompletionRanker.Candidate(
                CompletionItem.builder("zeta", CompletionItem.Kind.KEYWORD).sortText("0").build(), "k", 0));
        assertEquals("zeta", labels(new CompletionRanker().rank(cands, q("", null))).get(0), "sortText first");
    }

    @Test
    void membersArePreferredAfterADot() {
        List<CompletionRanker.Candidate> cands = List.of(
                c("length", CompletionItem.Kind.METHOD, 0),
                c("length", CompletionItem.Kind.SNIPPET, 50),
                c("lengthy", CompletionItem.Kind.KEYWORD, 50));
        CompletionRanker.Query dot = new CompletionRanker.Query("len", false, 200, true, false, Set.of(), null);
        assertEquals(CompletionItem.Kind.METHOD, new CompletionRanker().rank(cands, dot).get(0).item().kind());
    }

    @Test
    void localityBonusForNearbyNames() {
        List<CompletionRanker.Candidate> cands = List.of(
                c("valueA", CompletionItem.Kind.FIELD, 0),
                c("valueB", CompletionItem.Kind.FIELD, 0));
        CompletionRanker.Query near = new CompletionRanker.Query("val", false, 200, false, false, Set.of("valueB"), null);
        assertEquals("valueB", labels(new CompletionRanker().rank(cands, near)).get(0));
        assertTrue(CompletionRanker.nearbyIdentifiers("int alpha; beta = gam", 21, 100).containsAll(Set.of("alpha", "beta")));
        assertTrue(!CompletionRanker.nearbyIdentifiers("int alpha; beta = gam", 21, 100).contains("gam"),
                "the word at the caret is excluded");
    }

    @Test
    void maxResultsIsHonoured() {
        List<CompletionRanker.Candidate> cands = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            cands.add(c("item" + i, CompletionItem.Kind.TEXT, 0));
        }
        assertEquals(50, new CompletionRanker().rank(cands,
                new CompletionRanker.Query("it", false, 50, false, false, Set.of(), null)).size());
    }

    @Test
    void ranksTenThousandCandidatesInUnderTenMilliseconds() {
        List<CompletionRanker.Candidate> cands = new ArrayList<>();
        String[] parts = {"String", "Builder", "List", "Map", "Hash", "Array", "Linked", "Tree", "Set", "Queue",
                          "Reader", "Writer", "Stream", "Buffer", "Factory", "Manager", "Provider", "Handler"};
        for (int i = 0; i < 10_000; i++) {
            String name = parts[i % parts.length] + parts[(i / parts.length) % parts.length] + (i % 7 == 0 ? "Impl" : "")
                    + parts[(i / 31) % parts.length];
            cands.add(new CompletionRanker.Candidate(CompletionItem.builder(name + i, CompletionItem.Kind.CLASS).build(),
                    "jdk", 15));
        }
        CompletionRanker ranker = new CompletionRanker();
        CompletionRanker.Query query = new CompletionRanker.Query("sBu", false, 200, false, false, Set.of(), null);
        for (int i = 0; i < 30; i++) {
            ranker.rank(cands, query); // warm up the JIT
        }
        long[] times = new long[21];
        for (int i = 0; i < times.length; i++) {
            long t = System.nanoTime();
            ranker.rank(cands, query);
            times[i] = System.nanoTime() - t;
        }
        java.util.Arrays.sort(times);
        double medianMs = times[times.length / 2] / 1e6;
        System.out.printf("ranking 10,000 candidates: median %.2f ms%n", medianMs);
        assertTrue(medianMs < 10, "median " + medianMs + " ms");
    }
}
