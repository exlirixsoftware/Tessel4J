package net.tessel.laf.components.code.autocompletion;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Runs completion providers on background threads, isolated from each other: a provider that
 * throws or exceeds the timeout is logged and reported as failed, and the others still
 * deliver. No Swing dependency; callbacks run on the providers' threads.
 */
public final class ProviderRunner implements AutoCloseable {

    /** Default per-provider timeout. */
    public static final long DEFAULT_TIMEOUT_MS = 500;

    /**
     * The outcome of one provider.
     *
     * @param provider the provider
     * @param items    its items (empty on failure)
     * @param error    the failure, or {@code null}
     * @param timedOut whether it exceeded the timeout
     */
    public record Result(CompletionProvider provider, List<CompletionItem> items, Throwable error, boolean timedOut) {
    }

    private static final System.Logger LOG = System.getLogger(ProviderRunner.class.getName());

    private final ExecutorService executor;
    private volatile long timeoutMs;

    /**
     * Creates a runner with its own daemon thread pool (up to four threads).
     *
     * @param timeoutMs per-provider timeout in milliseconds
     */
    public ProviderRunner(long timeoutMs) {
        AtomicInteger n = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "completion-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        pool.allowCoreThreadTimeOut(true);
        this.executor = pool;
        this.timeoutMs = timeoutMs;
    }

    /**
     * Returns the executor used for provider work (also usable for documentation lookups).
     *
     * @return the executor
     */
    public ExecutorService executor() {
        return executor;
    }

    /**
     * Sets the per-provider timeout.
     *
     * @param ms milliseconds
     */
    public void setTimeoutMs(long ms) {
        timeoutMs = Math.max(1, ms);
    }

    /**
     * Queries providers in parallel.
     *
     * @param ctx       the request
     * @param providers the providers to query
     * @param token     cancellation token; once cancelled, no further callbacks are made
     * @param onResult  called once per provider with its result
     * @param onDone    called once after the last provider delivered (or failed)
     */
    public void run(CompletionContext ctx, List<CompletionProvider> providers, CancellationToken token,
                    Consumer<Result> onResult, Runnable onDone) {
        if (providers.isEmpty()) {
            onDone.run();
            return;
        }
        AtomicInteger remaining = new AtomicInteger(providers.size());
        for (CompletionProvider p : providers) {
            CompletableFuture<List<CompletionItem>> f;
            try {
                f = CompletableFuture.supplyAsync(() -> p.complete(ctx, token), executor)
                        .thenCompose(x -> x == null ? CompletableFuture.completedFuture(List.of()) : x)
                        .orTimeout(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (RuntimeException e) {
                f = CompletableFuture.failedFuture(e);
            }
            f.whenComplete((items, err) -> {
                try {
                    if (token.isCancelled()) {
                        return;
                    }
                    Throwable cause = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
                    boolean timedOut = cause instanceof TimeoutException;
                    if (cause != null) {
                        LOG.log(timedOut ? System.Logger.Level.INFO : System.Logger.Level.WARNING,
                                "completion provider '" + p.id() + "' " + (timedOut ? "timed out" : "failed"),
                                timedOut ? null : cause);
                        onResult.accept(new Result(p, List.of(), cause, timedOut));
                    } else {
                        onResult.accept(new Result(p, items, null, false));
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0 && !token.isCancelled()) {
                        onDone.run();
                    }
                }
            });
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
