package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.List;

/**
 * Cooperative cancellation for completion requests. Providers should check
 * {@link #isCancelled()} in long loops; {@link #onCancel(Runnable)} callbacks run once, on the
 * thread that cancels (or immediately if already cancelled). Thread-safe.
 */
public final class CancellationToken {

    private final List<Runnable> callbacks = new ArrayList<>();
    private volatile boolean cancelled;

    /** Creates an active (not cancelled) token. */
    public CancellationToken() {
    }

    /**
     * Returns whether the request was cancelled (a newer request superseded it, the popup was
     * closed, or the provider timed out).
     *
     * @return {@code true} if cancelled
     */
    public boolean isCancelled() {
        return cancelled;
    }

    /**
     * Registers a callback run when the token is cancelled.
     *
     * @param callback the callback
     */
    public void onCancel(Runnable callback) {
        boolean runNow;
        synchronized (callbacks) {
            runNow = cancelled;
            if (!runNow) {
                callbacks.add(callback);
            }
        }
        if (runNow) {
            callback.run();
        }
    }

    /** Cancels the token and runs the registered callbacks (only the first call has an effect). */
    public void cancel() {
        List<Runnable> toRun;
        synchronized (callbacks) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            toRun = new ArrayList<>(callbacks);
            callbacks.clear();
        }
        for (Runnable r : toRun) {
            try {
                r.run();
            } catch (RuntimeException e) {
                System.getLogger(CancellationToken.class.getName())
                        .log(System.Logger.Level.WARNING, "onCancel callback failed", e);
            }
        }
    }
}
