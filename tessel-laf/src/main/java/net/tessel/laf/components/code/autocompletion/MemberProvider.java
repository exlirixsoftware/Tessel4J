package net.tessel.laf.components.code.autocompletion;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Members after '.': resolves the receiver with {@link JavaTypeResolver} and lists its fields,
 * methods (overloads merged) and, for static access, nested types; after a package name it
 * lists the package's types and sub-packages. When the type cannot be inferred it falls back
 * to document words and says so in the detail.
 */
public final class MemberProvider implements CompletionProvider {

    private final JavaAnalysis analysis;
    private final DocumentWordProvider words;

    /**
     * Creates the provider.
     *
     * @param analysis shared parse cache and JDK index
     * @param words    fallback word source
     */
    public MemberProvider(JavaAnalysis analysis, DocumentWordProvider words) {
        this.analysis = analysis;
        this.words = words;
    }

    @Override
    public String id() {
        return "java-members";
    }

    @Override
    public int priority() {
        return 50;
    }

    @Override
    public Set<String> languages() {
        return Set.of("Java");
    }

    @Override
    public Set<Character> triggerCharacters() {
        return Set.of('.');
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return ctx.afterDot() && !ctx.insideStringOrComment();
    }

    /** Data attached to member items for documentation. */
    record MemberRef(String typeName, boolean local, String member) {
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        JavaTypeResolver r = analysis.resolver(ctx.text());
        Optional<JavaTypeResolver.JavaType> type = r.resolveReceiver(ctx.text(), ctx.prefixStart() - 1);
        List<CompletionItem> out = new ArrayList<>();
        if (type.isEmpty()) {
            for (CompletionItem w : words.complete(ctx, token).join()) {
                out.add(w.toBuilder().detail("type not resolved – word from document").build());
            }
            return CompletableFuture.completedFuture(out);
        }
        JavaTypeResolver.JavaType t = type.get();
        if (t.isPackage()) {
            for (String sub : analysis.index().subPackages(t.name())) {
                out.add(CompletionItem.builder(sub, CompletionItem.Kind.PACKAGE).detail(t.name() + "." + sub).build());
            }
            for (JdkIndex.Entry e : analysis.index().typesIn(t.name())) {
                out.add(JavaItems.type(e.simpleName(), e.kind(), e.packageName(), null, e.fqcn()));
            }
            return CompletableFuture.completedFuture(out);
        }
        for (JavaTypeResolver.Member m : r.members(t)) {
            MemberRef ref = new MemberRef(t.name(), t.local(), m.name());
            switch (m.kind()) {
                case METHOD -> out.add(JavaItems.method(m.name(), m.params(), m.type(), m.overloads(),
                        m.takesArguments(), m.deprecated(), ref));
                case FIELD -> out.add(JavaItems.field(m.name(), m.type(), m.isStatic(), m.deprecated(), ref));
                default -> out.add(CompletionItem.builder(m.name(), m.kind()).detail("nested in " + m.owner())
                        .commitCharacters(JavaItems.TYPE_COMMIT).build());
            }
        }
        return CompletableFuture.completedFuture(out);
    }

    @Override
    public Optional<String> resolveDocumentation(CompletionItem item) {
        if (!(item.data() instanceof MemberRef ref) || ref.local()) {
            return Optional.ofNullable(item.documentation());
        }
        try {
            Class<?> c = Class.forName(ref.typeName(), false, MemberProvider.class.getClassLoader());
            StringBuilder sb = new StringBuilder("<html><body><b>").append(JavaItems.esc(c.getSimpleName()))
                    .append('.').append(JavaItems.esc(ref.member())).append("</b><br>");
            int n = 0;
            for (Method m : c.getMethods()) {
                if (m.getName().equals(ref.member()) && n++ < 12) {
                    sb.append("<br>").append(java.lang.reflect.Modifier.isStatic(m.getModifiers()) ? "static " : "")
                            .append(JavaItems.esc(JavaTypeResolver.simplify(m.getGenericReturnType().getTypeName())))
                            .append(' ').append(JavaItems.esc(m.getName())).append('(');
                    java.lang.reflect.Type[] ps = m.getGenericParameterTypes();
                    for (int i = 0; i < ps.length; i++) {
                        sb.append(i > 0 ? ", " : "").append(JavaItems.esc(JavaTypeResolver.simplify(ps[i].getTypeName())));
                    }
                    sb.append(')');
                    if (m.isAnnotationPresent(Deprecated.class)) {
                        sb.append(" <i>deprecated</i>");
                    }
                }
            }
            if (n == 0) {
                try {
                    java.lang.reflect.Field f = c.getField(ref.member());
                    sb.append("<br>").append(JavaItems.esc(JavaTypeResolver.simplify(f.getGenericType().getTypeName())))
                            .append(' ').append(JavaItems.esc(f.getName()));
                } catch (NoSuchFieldException e) {
                    sb.append("<br>nested type");
                }
            }
            sb.append("<br><br><i>declared in ").append(JavaItems.esc(c.getName().replace('$', '.'))).append("</i>");
            return Optional.of(sb.append("</body></html>").toString());
        } catch (ClassNotFoundException | LinkageError e) {
            return Optional.empty();
        }
    }
}
