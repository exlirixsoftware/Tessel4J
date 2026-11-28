package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Public JDK types by simple name, with the package as detail and an import added on
 * acceptance (unless {@code java.lang} or already imported). Uses the background-loaded
 * {@link JdkIndex}; offers nothing until it is ready.
 */
public final class JdkTypeProvider implements CompletionProvider {

    private final JavaAnalysis analysis;

    /**
     * Creates the provider.
     *
     * @param analysis shared parse cache and JDK index
     */
    public JdkTypeProvider(JavaAnalysis analysis) {
        this.analysis = analysis;
    }

    @Override
    public String id() {
        return "jdk-types";
    }

    @Override
    public int priority() {
        return 15;
    }

    @Override
    public Set<String> languages() {
        return Set.of("Java");
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return !ctx.prefix().isEmpty() && !ctx.afterDot() && !ctx.afterAt() && !ctx.insideStringOrComment()
                && analysis.index().isReady();
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        char first = Character.toLowerCase(ctx.prefix().charAt(0));
        JavaSourceModel model = analysis.model(ctx.text());
        List<CompletionItem> out = new ArrayList<>();
        for (JdkIndex.Entry e : analysis.index().entries()) {
            if (token.isCancelled()) {
                break;
            }
            String simple = e.simpleName();
            if (Character.toLowerCase(simple.charAt(0)) != first) {
                continue;
            }
            String pkg = e.packageName();
            boolean needsImport = !pkg.equals("java.lang") && !pkg.equals(model.packageName());
            out.add(JavaItems.type(simple, e.kind(), pkg, needsImport ? e.fqcn() : null, e.fqcn()));
        }
        return CompletableFuture.completedFuture(out);
    }

    @Override
    public Optional<String> resolveDocumentation(CompletionItem item) {
        if (!(item.data() instanceof String fqcn)) {
            return Optional.empty();
        }
        try {
            return Optional.of(JavaItems.classDoc(Class.forName(fqcn, false, JdkTypeProvider.class.getClassLoader())));
        } catch (ClassNotFoundException | LinkageError e) {
            return Optional.empty();
        }
    }
}
