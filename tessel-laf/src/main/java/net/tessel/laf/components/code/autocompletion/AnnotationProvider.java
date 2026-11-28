package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Annotations after '@': JDK annotation types plus annotation types declared in the file. */
public final class AnnotationProvider implements CompletionProvider {

    private final JavaAnalysis analysis;

    /**
     * Creates the provider.
     *
     * @param analysis shared parse cache and JDK index
     */
    public AnnotationProvider(JavaAnalysis analysis) {
        this.analysis = analysis;
    }

    @Override
    public String id() {
        return "java-annotations";
    }

    @Override
    public int priority() {
        return 45;
    }

    @Override
    public Set<String> languages() {
        return Set.of("Java");
    }

    @Override
    public Set<Character> triggerCharacters() {
        return Set.of('@');
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return ctx.afterAt() && !ctx.insideStringOrComment();
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        List<CompletionItem> out = new ArrayList<>();
        JavaSourceModel model = analysis.model(ctx.text());
        for (JavaSourceModel.TypeInfo t : model.types()) {
            if (t.kind() == JavaSourceModel.TypeKind.ANNOTATION) {
                out.add(JavaItems.type(t.name(), 'A', "this file", null, null));
            }
        }
        if (analysis.index().isReady()) {
            for (JdkIndex.Entry e : analysis.index().entries()) {
                if (e.kind() == 'A') {
                    String pkg = e.packageName();
                    out.add(JavaItems.type(e.simpleName(), 'A', pkg,
                            pkg.equals("java.lang") || pkg.equals(model.packageName()) ? null : e.fqcn(), e.fqcn()));
                }
            }
        } else {
            for (String a : List.of("Override", "Deprecated", "SuppressWarnings", "FunctionalInterface", "SafeVarargs")) {
                out.add(JavaItems.type(a, 'A', "java.lang", null, "java.lang." + a));
            }
        }
        return CompletableFuture.completedFuture(out);
    }

    @Override
    public java.util.Optional<String> resolveDocumentation(CompletionItem item) {
        if (item.data() instanceof String fqcn) {
            try {
                return java.util.Optional.of(JavaItems.classDoc(Class.forName(fqcn, false, getClass().getClassLoader())));
            } catch (ClassNotFoundException | LinkageError e) {
                return java.util.Optional.empty();
            }
        }
        return java.util.Optional.empty();
    }
}
