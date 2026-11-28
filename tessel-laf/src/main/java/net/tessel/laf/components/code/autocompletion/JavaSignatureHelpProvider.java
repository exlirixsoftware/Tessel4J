package net.tessel.laf.components.code.autocompletion;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Signature help for Java calls: finds the enclosing call with {@link ActiveParameter},
 * resolves the receiver like {@link MemberProvider} (or the class after {@code new}) and lists
 * the overloads; the active signature is the first one with enough parameters for the
 * argument the caret is in.
 */
public final class JavaSignatureHelpProvider implements SignatureHelpProvider {

    private final JavaAnalysis analysis;

    /**
     * Creates the provider.
     *
     * @param analysis shared parse cache and JDK index
     */
    public JavaSignatureHelpProvider(JavaAnalysis analysis) {
        this.analysis = analysis;
    }

    @Override
    public Set<String> languages() {
        return Set.of("Java");
    }

    @Override
    public CompletableFuture<Optional<SignatureHelp>> signatureHelp(CompletionContext ctx, CancellationToken token) {
        return CompletableFuture.completedFuture(compute(ctx.text(), ctx.caret()));
    }

    /**
     * Computes signature help synchronously.
     *
     * @param text  the source
     * @param caret the caret offset
     * @return the help, or empty if the caret is not in a resolvable call
     */
    public Optional<SignatureHelp> compute(String text, int caret) {
        Optional<ActiveParameter.Call> oc = ActiveParameter.find(text, caret);
        if (oc.isEmpty()) {
            return Optional.empty();
        }
        ActiveParameter.Call call = oc.get();
        JavaTypeResolver r = analysis.resolver(text);
        List<SignatureInformation> sigs;
        if (call.constructor()) {
            sigs = r.resolveTypeName(call.name()).map(r::constructorSignatures).orElse(List.of());
        } else {
            int k = call.nameStart();
            while (k > 0 && Character.isWhitespace(text.charAt(k - 1))) {
                k--;
            }
            if (k > 0 && text.charAt(k - 1) == '.') {
                int dot = k - 1;
                sigs = r.resolveReceiver(text, dot).map(t -> r.methodSignatures(t, call.name())).orElse(List.of());
            } else {
                sigs = List.of();
                for (JavaSourceModel.TypeInfo t : r.model().enclosingTypes(caret)) {
                    sigs = r.methodSignatures(new JavaTypeResolver.JavaType(t.name(), true, false, 0, false), call.name());
                    if (!sigs.isEmpty()) {
                        break;
                    }
                }
            }
        }
        if (sigs.isEmpty()) {
            return Optional.empty();
        }
        int active = 0;
        for (int i = 0; i < sigs.size(); i++) {
            SignatureInformation s = sigs.get(i);
            if (s.parameters().size() > call.activeParameter() || s.varargs()) {
                active = i;
                break;
            }
        }
        return Optional.of(new SignatureHelp(sigs, active, call.activeParameter()));
    }
}
