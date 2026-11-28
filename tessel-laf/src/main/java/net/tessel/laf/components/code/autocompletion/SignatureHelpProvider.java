package net.tessel.laf.components.code.autocompletion;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Service-provider interface for signature help (parameter hints for method and constructor
 * calls). Called off the EDT with the same context snapshot as completion.
 */
public interface SignatureHelpProvider {

    /**
     * Returns the languages served; empty means all.
     *
     * @return language names
     */
    default Set<String> languages() {
        return Set.of();
    }

    /**
     * Computes signature help for the call enclosing the caret.
     *
     * @param ctx   the request (caret inside the argument list)
     * @param token cancellation token
     * @return the signatures, or empty if the caret is not in a known call
     */
    CompletableFuture<Optional<SignatureHelp>> signatureHelp(CompletionContext ctx, CancellationToken token);
}
