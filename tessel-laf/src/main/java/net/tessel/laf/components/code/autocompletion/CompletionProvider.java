package net.tessel.laf.components.code.autocompletion;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Service-provider interface for completion sources.
 *
 * <p>{@link #complete} is always called on a background thread, never on the EDT, and must
 * not touch Swing components; everything it needs is in the {@link CompletionContext}. It may
 * compute synchronously and return {@link CompletableFuture#completedFuture}, or return a
 * future completed later. Results that arrive after the request was superseded are discarded;
 * providers that throw or exceed the timeout (500 ms by default) are logged and skipped
 * without affecting other providers.</p>
 */
public interface CompletionProvider {

    /**
     * Returns a stable identifier, used for logging and usage statistics.
     *
     * @return the id
     */
    String id();

    /**
     * Returns the ranking weight of this provider; higher values rank its items higher when
     * the match quality is equal. Built-in values range from 0 (document words) to 50
     * (members after '.').
     *
     * @return the priority
     */
    int priority();

    /**
     * Returns whether the provider has anything to offer in this context (cheap check, called
     * on the EDT).
     *
     * @param ctx the request
     * @return {@code true} to be queried
     */
    boolean isApplicable(CompletionContext ctx);

    /**
     * Computes proposals. Called off the EDT.
     *
     * @param ctx   the request
     * @param token cancellation token for this request
     * @return the proposals (unfiltered; the ranker filters and sorts them)
     */
    CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token);

    /**
     * Lazily computes documentation for an item when it is selected in the popup. Called off
     * the EDT.
     *
     * @param item an item produced by this provider
     * @return simple HTML documentation, if any
     */
    default Optional<String> resolveDocumentation(CompletionItem item) {
        return Optional.ofNullable(item.documentation());
    }

    /**
     * Returns characters that open completion immediately when typed, e.g. '.' or '@'.
     *
     * @return the trigger characters
     */
    default Set<Character> triggerCharacters() {
        return Set.of();
    }

    /**
     * Returns the languages this provider serves (language names of the
     * {@link net.tessel.laf.components.code.LanguageRegistry}); an empty set means all languages.
     *
     * @return the language names
     */
    default Set<String> languages() {
        return Set.of();
    }

    /**
     * Returns whether the provider should also be queried inside string literals and comments
     * (normally only word completion is). Auto-trigger never happens there; only Ctrl+Space.
     *
     * @return {@code true} to be active in strings and comments
     */
    default boolean activeInStringsAndComments() {
        return false;
    }
}
