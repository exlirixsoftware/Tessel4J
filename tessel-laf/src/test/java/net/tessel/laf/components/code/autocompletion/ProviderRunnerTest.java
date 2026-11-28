package net.tessel.laf.components.code.autocompletion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Tests for {@link ProviderRunner}: isolation, timeouts and cancellation. */
class ProviderRunnerTest {

    private static final CompletionContext CTX =
            CompletionContext.of("int value = va", 14, "Java", CompletionContext.TriggerKind.TYPING);

    private interface Body {
        List<CompletionItem> run(CompletionContext ctx, CancellationToken token) throws Exception;
    }

    private static CompletionProvider provider(String id, Body body) {
        return new CompletionProvider() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public int priority() {
                return 0;
            }

            @Override
            public boolean isApplicable(CompletionContext ctx) {
                return true;
            }

            @Override
            public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
                try {
                    return CompletableFuture.completedFuture(body.run(ctx, token));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    private static List<CompletionItem> item(String label) {
        return List.of(CompletionItem.builder(label, CompletionItem.Kind.TEXT).build());
    }

    @Test
    void failingAndSlowProvidersDoNotBreakOthers() throws Exception {
        try (ProviderRunner runner = new ProviderRunner(200)) {
            Map<String, ProviderRunner.Result> results = new ConcurrentHashMap<>();
            CountDownLatch done = new CountDownLatch(1);
            long t0 = System.nanoTime();
            runner.run(CTX, List.of(
                    provider("good", (c, t) -> item("value")),
                    provider("throws", (c, t) -> {
                        throw new IllegalArgumentException("boom");
                    }),
                    provider("slow", (c, t) -> {
                        Thread.sleep(2_000);
                        return item("late");
                    })), new CancellationToken(), r -> results.put(r.provider().id(), r), done::countDown);
            assertTrue(done.await(2, TimeUnit.SECONDS), "finished despite the slow provider");
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue(ms < 1_500, "the timeout applies: " + ms + " ms");
            assertEquals(1, results.get("good").items().size());
            assertTrue(results.get("throws").error() != null);
            assertTrue(results.get("slow").timedOut());
            assertTrue(results.get("slow").items().isEmpty());
        }
    }

    @Test
    void cancelledRequestsDeliverNothing() throws Exception {
        try (ProviderRunner runner = new ProviderRunner(1_000)) {
            CancellationToken token = new CancellationToken();
            AtomicBoolean sawCancel = new AtomicBoolean();
            AtomicInteger delivered = new AtomicInteger();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch finished = new CountDownLatch(1);
            token.onCancel(() -> sawCancel.set(true));
            runner.run(CTX, List.of(provider("loop", (c, t) -> {
                started.countDown();
                while (!t.isCancelled()) {
                    Thread.onSpinWait();
                }
                finished.countDown();
                return item("stale");
            })), token, r -> delivered.incrementAndGet(), delivered::incrementAndGet);
            assertTrue(started.await(1, TimeUnit.SECONDS));
            token.cancel();
            assertTrue(finished.await(1, TimeUnit.SECONDS), "the provider observed the cancellation");
            Thread.sleep(100);
            assertTrue(sawCancel.get());
            assertEquals(0, delivered.get(), "stale results are discarded");
        }
    }

    @Test
    void onCancelRunsImmediatelyWhenAlreadyCancelled() {
        CancellationToken token = new CancellationToken();
        token.cancel();
        AtomicBoolean ran = new AtomicBoolean();
        token.onCancel(() -> ran.set(true));
        assertTrue(ran.get());
        assertTrue(token.isCancelled());
        assertFalse(new CancellationToken().isCancelled());
    }

    @Test
    void contextHelpers() {
        CompletionContext ctx = CompletionContext.of("a.toStr", 7, "Java", CompletionContext.TriggerKind.INVOKED);
        assertEquals("toStr", ctx.prefix());
        assertTrue(ctx.afterDot());
        assertEquals(0, ctx.line());
        assertEquals(7, ctx.column());
    }
}
