package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Symbols of the current file visible at the caret: local variables and parameters in scope,
 * fields and methods of the enclosing types, types declared in the file, and imported type
 * names. Uses the lightweight {@link JavaSourceParser}.
 */
public final class LocalSymbolProvider implements CompletionProvider {

    private final JavaAnalysis analysis;

    /**
     * Creates the provider.
     *
     * @param analysis shared parse cache
     */
    public LocalSymbolProvider(JavaAnalysis analysis) {
        this.analysis = analysis;
    }

    @Override
    public String id() {
        return "local-symbols";
    }

    @Override
    public int priority() {
        return 40;
    }

    @Override
    public Set<String> languages() {
        return Set.of("Java");
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return !ctx.afterDot() && !ctx.afterAt() && !ctx.insideStringOrComment();
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        JavaSourceModel m = analysis.model(ctx.text());
        int pos = ctx.prefixStart();
        List<CompletionItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JavaSourceModel.LocalVar v : m.localsAt(pos)) {
            if (seen.add("v:" + v.name())) {
                out.add(CompletionItem.builder(v.name(), CompletionItem.Kind.VARIABLE)
                        .detail(v.type() != null ? v.type() : "lambda parameter")
                        .commitCharacters(JavaItems.VALUE_COMMIT)
                        .build());
            }
        }
        boolean staticContext = m.methodAt(pos).map(JavaSourceModel.MethodInfo::isStatic).orElse(false);
        for (JavaSourceModel.TypeInfo t : m.enclosingTypes(pos)) {
            for (JavaSourceModel.FieldInfo f : t.fields()) {
                if ((!staticContext || f.isStatic()) && seen.add("f:" + f.name())) {
                    out.add(JavaItems.field(f.name(), f.type(), f.isStatic(), false, null));
                }
            }
            for (JavaSourceModel.MethodInfo mi : t.methods()) {
                if (mi.constructor() || staticContext && !mi.isStatic() || !seen.add("m:" + mi.name())) {
                    continue;
                }
                long overloads = t.methods().stream().filter(x -> !x.constructor() && x.name().equals(mi.name())).count();
                StringBuilder ps = new StringBuilder();
                for (JavaSourceModel.Param p : mi.params()) {
                    ps.append(ps.length() > 0 ? ", " : "").append(p.type()).append(' ').append(p.name());
                }
                boolean args = t.methods().stream().anyMatch(x -> x.name().equals(mi.name()) && !x.params().isEmpty());
                out.add(JavaItems.method(mi.name(), ps.toString(), mi.returnType(), (int) overloads, args, false, null));
            }
            staticContext |= t.isStatic();
        }
        for (JavaSourceModel.TypeInfo t : m.types()) {
            if (seen.add("t:" + t.name())) {
                char kind = switch (t.kind()) {
                    case INTERFACE -> 'I';
                    case ANNOTATION -> 'A';
                    case ENUM -> 'E';
                    case RECORD -> 'R';
                    default -> 'C';
                };
                out.add(JavaItems.type(t.name(), kind, "this file", null, null));
            }
        }
        for (JavaSourceModel.Import im : m.imports()) {
            if (!im.isStatic() && !im.wildcard()) {
                String simple = im.name().substring(im.name().lastIndexOf('.') + 1);
                if (seen.add("t:" + simple)) {
                    out.add(JavaItems.type(simple, 'C', im.name().substring(0, Math.max(0, im.name().lastIndexOf('.'))),
                            null, im.name()));
                }
            }
        }
        return CompletableFuture.completedFuture(out);
    }
}
