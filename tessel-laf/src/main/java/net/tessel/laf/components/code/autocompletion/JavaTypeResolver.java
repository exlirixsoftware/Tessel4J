package net.tessel.laf.components.code.autocompletion;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight expression type inference for Java completion (no compiler). No Swing
 * dependency.
 *
 * <p>Resolves the expression before a '.' from: local variables and parameters with explicit
 * types, {@code var} with a {@code new X(...)}, literal or resolvable initializer, fields,
 * {@code this}/{@code super}, string literals, casts, static access through a type name,
 * {@code new X(...)}, packages, and chains of calls and field accesses whose types are known.
 * JDK types are inspected with reflection (public members only); types declared in the
 * current file come from the {@link JavaSourceModel}. Generic type variables are not
 * substituted, so a call returning {@code T} ends the chain.</p>
 */
public final class JavaTypeResolver {

    /** Looks up JDK types; implemented by {@link JdkIndex}. */
    public interface ClassIndex {
        /**
         * Returns the fully qualified names of the types with a simple name.
         *
         * @param simpleName the name
         * @return qualified names
         */
        List<String> fqcnsForSimpleName(String simpleName);

        /**
         * Returns whether a fully qualified name is an indexed type.
         *
         * @param fqcn the name
         * @return {@code true} if indexed
         */
        boolean isClass(String fqcn);

        /**
         * Returns whether a name is an indexed package (or a prefix of one).
         *
         * @param pkg the package name
         * @return {@code true} if known
         */
        boolean isPackage(String pkg);
    }

    /**
     * A resolved type.
     *
     * @param name      binary class name for JDK types ({@code java.util.Map$Entry}), simple
     *                  name for types of the current file, package name for packages, or a
     *                  primitive name
     * @param local     declared in the current file
     * @param staticRef the expression names the type itself (static access), not an instance
     * @param dims      array dimensions
     * @param isPackage the expression names a package
     * @param typeArgs  type arguments as written, e.g. {@code [String, Integer]} for
     *                  {@code Map<String, Integer>}; used to substitute type variables
     */
    public record JavaType(String name, boolean local, boolean staticRef, int dims, boolean isPackage,
                           List<String> typeArgs) {

        /**
         * Copies the type arguments.
         */
        public JavaType {
            typeArgs = typeArgs == null ? List.of() : List.copyOf(typeArgs);
        }

        /**
         * Creates a type without type arguments.
         *
         * @param name      the name
         * @param local     declared in the current file
         * @param staticRef static access
         * @param dims      array dimensions
         * @param isPackage names a package
         */
        public JavaType(String name, boolean local, boolean staticRef, int dims, boolean isPackage) {
            this(name, local, staticRef, dims, isPackage, List.of());
        }

        /**
         * Returns the simple name for display.
         *
         * @return the name after the last '.' or '$'
         */
        public String simpleName() {
            int i = Math.max(name.lastIndexOf('.'), name.lastIndexOf('$'));
            return (i < 0 ? name : name.substring(i + 1)) + "[]".repeat(dims);
        }

        /**
         * Returns whether this is a primitive type (no members).
         *
         * @return {@code true} for int, boolean, ...
         */
        public boolean primitive() {
            return !local && !isPackage && dims == 0 && PRIMITIVES.contains(name);
        }

        JavaType asInstance() {
            return new JavaType(name, local, false, dims, false, typeArgs);
        }
    }

    /**
     * A member of a type for completion.
     *
     * @param name           member name
     * @param kind           METHOD, FIELD, CLASS, INTERFACE or ENUM
     * @param type           field type or method return type for display
     * @param params         parameter list of the shortest overload for display
     * @param overloads      number of overloads (methods)
     * @param isStatic       whether it is static
     * @param deprecated     whether it is deprecated
     * @param owner          declaring type for display
     * @param takesArguments whether any overload has parameters
     */
    public record Member(String name, CompletionItem.Kind kind, String type, String params, int overloads,
                         boolean isStatic, boolean deprecated, String owner, boolean takesArguments) {
    }

    static final Set<String> PRIMITIVES = Set.of("boolean", "byte", "char", "short", "int", "long", "float",
            "double", "void");
    private static final Pattern PACKAGE_PREFIX = Pattern.compile("(?:[a-z_][\\w]*\\.)+(?=[A-Z_$])");
    private static final Pattern CAST = Pattern.compile("^\\s*\\(\\s*([A-Za-z_$][\\w$.<>\\[\\], ?]*?)\\s*\\)\\s*[\\w\"(]");
    private static final int MAX_DEPTH = 4;

    private enum SegKind { NAME, CALL, NEW, STRING, CHAR, NUMBER, THIS, SUPER, INDEX, CAST }

    private record Seg(SegKind kind, String name, int argCount) {
    }

    private final JavaSourceModel model;
    private final ClassIndex index;
    private final Map<String, Optional<Class<?>>> classes = new ConcurrentHashMap<>();

    /**
     * Creates a resolver.
     *
     * @param model symbols of the current file
     * @param index JDK type index (may be empty while loading)
     */
    public JavaTypeResolver(JavaSourceModel model, ClassIndex index) {
        this.model = model;
        this.index = index;
    }

    /**
     * Returns the file model.
     *
     * @return the model
     */
    public JavaSourceModel model() {
        return model;
    }

    // ------------------------------------------------------------------ expressions

    /**
     * Resolves the type of the expression that ends just before {@code dotOffset}, which must
     * be the offset of a '.'.
     *
     * @param text      the source text
     * @param dotOffset offset of the '.'
     * @return the type, or empty if it cannot be inferred
     */
    public Optional<JavaType> resolveReceiver(String text, int dotOffset) {
        return resolveBefore(text, dotOffset, dotOffset, 0);
    }

    /**
     * Resolves the type of a standalone expression (e.g. an initializer).
     *
     * @param expression  the expression text
     * @param scopeOffset offset whose scope is used for names
     * @return the type, or empty
     */
    public Optional<JavaType> resolveExpression(String expression, int scopeOffset) {
        return resolveBefore(expression.strip(), expression.strip().length(), scopeOffset, 0);
    }

    private Optional<JavaType> resolveBefore(String text, int end, int scopeOffset, int depth) {
        if (depth > MAX_DEPTH) {
            return Optional.empty();
        }
        List<Seg> segs = segmentsBefore(text, end);
        if (segs == null || segs.isEmpty()) {
            return Optional.empty();
        }
        Optional<JavaType> cur = first(segs.get(0), segs.size() > 1 ? segs.get(1) : null, scopeOffset, depth);
        for (int i = 1; i < segs.size() && cur.isPresent(); i++) {
            cur = step(cur.get(), segs.get(i), scopeOffset);
        }
        return cur;
    }

    private static int skipWsBack(String s, int p) {
        while (p > 0 && Character.isWhitespace(s.charAt(p - 1))) {
            p--;
        }
        return p;
    }

    private static int identStartBack(String s, int p) {
        while (p > 0 && Character.isJavaIdentifierPart(s.charAt(p - 1))) {
            p--;
        }
        return p;
    }

    /** Returns the offset of the bracket matching the closing bracket at {@code close}, or -1. */
    private static int matchBack(String s, int close, char open, char closeCh) {
        int depth = 0;
        for (int k = close; k >= 0; k--) {
            char c = s.charAt(k);
            if (c == '"' || c == '\'') {
                int j = k - 1;
                while (j >= 0 && !(s.charAt(j) == c && (j == 0 || s.charAt(j - 1) != '\\'))) {
                    j--;
                }
                k = Math.max(0, j);
                continue;
            }
            if (c == closeCh) {
                depth++;
            } else if (c == open) {
                depth--;
                if (depth == 0) {
                    return k;
                }
            }
        }
        return -1;
    }

    private static int countArgs(String s, int from, int to) {
        if (s.substring(from, to).isBlank()) {
            return 0;
        }
        int depth = 0;
        int count = 1;
        for (int k = from; k < to; k++) {
            char c = s.charAt(k);
            if (c == '(' || c == '[' || c == '{' || c == '<') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}' || c == '>') {
                depth--;
            } else if (c == ',' && depth == 0) {
                count++;
            } else if (c == '"') {
                int j = k + 1;
                while (j < to && s.charAt(j) != '"') {
                    j += s.charAt(j) == '\\' ? 2 : 1;
                }
                k = j;
            }
        }
        return count;
    }

    /** Splits the expression ending at {@code end} into segments, left to right; null if unsupported. */
    private List<Seg> segmentsBefore(String s, int end) {
        List<Seg> segs = new ArrayList<>();
        int p = end;
        while (true) {
            p = skipWsBack(s, p);
            if (p == 0) {
                break;
            }
            char c = s.charAt(p - 1);
            Seg seg;
            int segStart;
            boolean stop = false;
            if (c == ')') {
                int open = matchBack(s, p - 1, '(', ')');
                if (open < 0) {
                    return null;
                }
                int q = skipWsBack(s, open);
                if (q > 0 && s.charAt(q - 1) == '>') {
                    int lt = matchBack(s, q - 1, '<', '>');
                    if (lt > 0) {
                        q = skipWsBack(s, lt);
                    }
                }
                int ns = identStartBack(s, q);
                if (ns == q) {
                    Matcher cast = CAST.matcher(s.substring(open + 1, p - 1));
                    if (cast.find()) {
                        segs.add(0, new Seg(SegKind.CAST, cast.group(1), 0));
                        break;
                    }
                    return null;
                }
                // qualified constructor: new java.util.ArrayList<>(...)
                int qs = ns;
                while (qs > 1 && s.charAt(qs - 1) == '.' && Character.isJavaIdentifierPart(s.charAt(qs - 2))) {
                    qs = identStartBack(s, qs - 1);
                }
                String name = s.substring(ns, q);
                int beforeQ = skipWsBack(s, qs);
                if (name.isEmpty()) {
                    return null;
                }
                if (beforeQ >= 3 && s.startsWith("new", beforeQ - 3)
                        && (beforeQ - 3 == 0 || !Character.isJavaIdentifierPart(s.charAt(beforeQ - 4)))) {
                    seg = new Seg(SegKind.NEW, s.substring(qs, q), 0);
                    segStart = beforeQ - 3;
                    stop = true;
                } else if (q < open && s.charAt(q) == '>') {
                    return null;
                } else {
                    seg = new Seg(SegKind.CALL, name, countArgs(s, open + 1, p - 1));
                    segStart = ns;
                }
            } else if (c == '>') {
                // "new ArrayList<String>()" was handled above; a generic call like foo.<T>bar is unsupported
                return null;
            } else if (c == ']') {
                int open = matchBack(s, p - 1, '[', ']');
                if (open < 0) {
                    return null;
                }
                seg = new Seg(SegKind.INDEX, "", 0);
                segStart = open;
            } else if (c == '"') {
                int k = p - 2;
                while (k >= 0 && !(s.charAt(k) == '"' && (k == 0 || s.charAt(k - 1) != '\\'))) {
                    k--;
                }
                seg = new Seg(SegKind.STRING, "", 0);
                segStart = Math.max(0, k);
                stop = true;
            } else if (c == '\'') {
                seg = new Seg(SegKind.CHAR, "", 0);
                segStart = p - 1;
                stop = true;
            } else if (Character.isJavaIdentifierPart(c)) {
                int ns = identStartBack(s, p);
                String name = s.substring(ns, p);
                segStart = ns;
                if (Character.isDigit(name.charAt(0))) {
                    seg = new Seg(SegKind.NUMBER, name, 0);
                    stop = true;
                } else if (name.equals("this")) {
                    seg = new Seg(SegKind.THIS, name, 0);
                } else if (name.equals("super")) {
                    seg = new Seg(SegKind.SUPER, name, 0);
                } else {
                    seg = new Seg(SegKind.NAME, name, 0);
                }
            } else {
                break;
            }
            segs.add(0, seg);
            if (stop) {
                break;
            }
            int q = skipWsBack(s, segStart);
            if (q > 0 && s.charAt(q - 1) == '.') {
                p = q - 1;
            } else {
                break;
            }
        }
        return segs;
    }

    private Optional<JavaType> first(Seg seg, Seg next, int offset, int depth) {
        switch (seg.kind()) {
            case STRING:
                return Optional.of(jdk("java.lang.String", false));
            case CHAR:
            case NUMBER:
                return Optional.empty();
            case CAST:
                return resolveTypeName(seg.name()).map(JavaType::asInstance);
            case THIS:
                return model.typeAt(offset).map(t -> new JavaType(t.name(), true, false, 0, false));
            case SUPER:
                return model.typeAt(offset).flatMap(t -> t.superclass() != null
                        ? resolveTypeName(t.superclass()).map(JavaType::asInstance)
                        : Optional.of(jdk("java.lang.Object", false)));
            case NEW:
                return resolveTypeName(seg.name()).map(JavaType::asInstance);
            case CALL:
                for (JavaSourceModel.TypeInfo t : model.enclosingTypes(offset)) {
                    Optional<JavaType> r = step(new JavaType(t.name(), true, false, 0, false), seg, offset);
                    if (r.isPresent()) {
                        return r;
                    }
                }
                return Optional.empty();
            case NAME:
                return name(seg.name(), next, offset, depth);
            default:
                return Optional.empty();
        }
    }

    private Optional<JavaType> name(String name, Seg next, int offset, int depth) {
        for (JavaSourceModel.LocalVar v : model.localsAt(offset)) {
            if (v.name().equals(name)) {
                return typeOfVariable(v, depth);
            }
        }
        for (JavaSourceModel.TypeInfo t : model.enclosingTypes(offset)) {
            for (JavaSourceModel.FieldInfo f : t.fields()) {
                if (f.name().equals(name)) {
                    return resolveTypeName(f.type()).map(JavaType::asInstance);
                }
            }
        }
        Optional<JavaType> type = resolveTypeName(name);
        if (type.isPresent()) {
            return type;
        }
        if (Character.isLowerCase(name.charAt(0)) && (index.isPackage(name) || name.equals("java") || name.equals("javax"))) {
            return Optional.of(new JavaType(name, false, true, 0, true));
        }
        return Optional.empty();
    }

    private Optional<JavaType> typeOfVariable(JavaSourceModel.LocalVar v, int depth) {
        if (v.type() == null) {
            return Optional.empty();
        }
        if (v.type().equals("var")) {
            if (v.initializer() == null) {
                return Optional.empty();
            }
            String init = v.initializer().strip();
            if (init.startsWith("\"")) {
                return Optional.of(jdk("java.lang.String", false));
            }
            return resolveBefore(init, init.length(), v.offset(), depth + 1);
        }
        return resolveTypeName(v.type()).map(JavaType::asInstance);
    }

    private Optional<JavaType> step(JavaType cur, Seg seg, int offset) {
        if (cur.isPackage()) {
            if (seg.kind() != SegKind.NAME) {
                return Optional.empty();
            }
            String qn = cur.name() + "." + seg.name();
            if (index.isClass(qn) || loadClass(qn).isPresent()) {
                return Optional.of(jdk(qn, true));
            }
            return index.isPackage(qn) ? Optional.of(new JavaType(qn, false, true, 0, true)) : Optional.empty();
        }
        if (cur.dims() > 0) {
            if (seg.kind() == SegKind.INDEX) {
                return Optional.of(new JavaType(cur.name(), cur.local(), false, cur.dims() - 1, false));
            }
            if (seg.kind() == SegKind.CALL && seg.name().equals("clone")) {
                return Optional.of(cur);
            }
            return seg.kind() == SegKind.CALL
                    ? step(jdk("java.lang.Object", false), seg, offset) : Optional.empty();
        }
        if (cur.primitive()) {
            return Optional.empty();
        }
        if (cur.local()) {
            return stepLocal(cur, seg, new HashSet<>());
        }
        return stepJdk(cur, seg);
    }

    private Optional<JavaType> stepLocal(JavaType cur, Seg seg, Set<String> visited) {
        Optional<JavaSourceModel.TypeInfo> ti = model.findType(cur.name());
        if (ti.isEmpty() || !visited.add(cur.name())) {
            return Optional.empty();
        }
        JavaSourceModel.TypeInfo t = ti.get();
        if (seg.kind() == SegKind.NAME) {
            for (JavaSourceModel.FieldInfo f : t.fields()) {
                if (f.name().equals(seg.name())) {
                    return f.type().equals(t.name()) && t.kind() == JavaSourceModel.TypeKind.ENUM
                            ? Optional.of(new JavaType(t.name(), true, false, 0, false))
                            : resolveTypeName(f.type()).map(JavaType::asInstance);
                }
            }
            for (JavaSourceModel.TypeInfo nested : model.types()) {
                if (seg.name().equals(nested.name()) && t.name().equals(nested.outer())) {
                    return Optional.of(new JavaType(nested.name(), true, true, 0, false));
                }
            }
        } else if (seg.kind() == SegKind.CALL) {
            JavaSourceModel.MethodInfo best = null;
            for (JavaSourceModel.MethodInfo m : t.methods()) {
                if (!m.constructor() && m.name().equals(seg.name())
                        && (best == null || m.params().size() == seg.argCount())) {
                    best = m;
                }
            }
            if (best != null) {
                return best.returnType() == null ? Optional.empty() : resolveTypeName(best.returnType()).map(JavaType::asInstance);
            }
            if (t.kind() == JavaSourceModel.TypeKind.ENUM) {
                Optional<JavaType> e = stepJdk(jdk("java.lang.Enum", false), seg);
                if (e.isPresent()) {
                    return e;
                }
            }
        } else {
            return Optional.empty();
        }
        if (t.superclass() != null) {
            Optional<JavaType> sup = resolveTypeName(t.superclass());
            if (sup.isPresent()) {
                JavaType s = new JavaType(sup.get().name(), sup.get().local(), cur.staticRef(), 0, false);
                return s.local() ? stepLocal(s, seg, visited) : stepJdk(s, seg);
            }
        }
        for (String iface : t.interfaces()) {
            Optional<JavaType> it = resolveTypeName(iface);
            if (it.isPresent() && !it.get().local()) {
                Optional<JavaType> r = stepJdk(new JavaType(it.get().name(), false, cur.staticRef(), 0, false), seg);
                if (r.isPresent()) {
                    return r;
                }
            }
        }
        return seg.kind() == SegKind.CALL && !cur.staticRef() ? stepJdk(jdk("java.lang.Object", false), seg) : Optional.empty();
    }

    private Optional<JavaType> stepJdk(JavaType cur, Seg seg) {
        Optional<Class<?>> oc = loadClass(cur.name());
        if (oc.isEmpty()) {
            return Optional.empty();
        }
        Class<?> c = oc.get();
        try {
            if (seg.kind() == SegKind.NAME) {
                if (seg.name().equals("class") && cur.staticRef()) {
                    return Optional.of(jdk("java.lang.Class", false));
                }
                for (Field f : c.getFields()) {
                    if (f.getName().equals(seg.name())) {
                        return fromType(f.getGenericType(), f.getType());
                    }
                }
                for (Class<?> nested : c.getClasses()) {
                    if (nested.getSimpleName().equals(seg.name())) {
                        return Optional.of(jdk(nested.getName(), true));
                    }
                }
                return Optional.empty();
            }
            if (seg.kind() == SegKind.CALL) {
                Method best = null;
                Method[] methods = c.isInterface()
                        ? concat(c.getMethods(), Object.class.getMethods()) : c.getMethods();
                for (Method m : methods) {
                    if (!m.getName().equals(seg.name())) {
                        continue;
                    }
                    if (best == null) {
                        best = m;
                        continue;
                    }
                    boolean argsMatch = m.getParameterCount() == seg.argCount();
                    boolean bestMatch = best.getParameterCount() == seg.argCount();
                    if (argsMatch && !bestMatch
                            || argsMatch == bestMatch && best.getReturnType().isAssignableFrom(m.getReturnType())
                               && best.getReturnType() != m.getReturnType()) {
                        best = m;
                    }
                }
                if (best == null) {
                    return Optional.empty();
                }
                if (best.getGenericReturnType() instanceof java.lang.reflect.TypeVariable<?> tv) {
                    return substitute(cur, c, tv.getName());
                }
                return fromType(best.getGenericReturnType(), best.getReturnType());
            }
        } catch (LinkageError | SecurityException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static Method[] concat(Method[] a, Method[] b) {
        Method[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /**
     * Substitutes a type variable by the receiver's written type argument at the position of
     * the class's type parameter with that name ({@code List<String>.get} gives String).
     */
    private Optional<JavaType> substitute(JavaType cur, Class<?> c, String variable) {
        java.lang.reflect.TypeVariable<?>[] params = c.getTypeParameters();
        for (int i = 0; i < params.length && i < cur.typeArgs().size(); i++) {
            if (params[i].getName().equals(variable)) {
                String arg = cur.typeArgs().get(i);
                if (arg.startsWith("?")) {
                    arg = arg.startsWith("? extends ") ? arg.substring(10) : "Object";
                }
                return resolveTypeName(arg).map(JavaType::asInstance);
            }
        }
        return Optional.empty();
    }

    /** Converts a reflected type; type variables are substituted by the caller or end the chain. */
    private static Optional<JavaType> fromType(Type generic, Class<?> erased) {
        if (generic instanceof Class<?> || generic instanceof ParameterizedType) {
            Class<?> raw = erased;
            int dims = 0;
            while (raw.isArray()) {
                raw = raw.getComponentType();
                dims++;
            }
            if (raw.isPrimitive()) {
                return Optional.of(new JavaType(raw.getName(), false, false, dims, false));
            }
            return Optional.of(new JavaType(raw.getName(), false, false, dims, false));
        }
        return Optional.empty();
    }

    private static JavaType jdk(String binaryName, boolean staticRef) {
        return new JavaType(binaryName, false, staticRef, 0, false);
    }

    // ------------------------------------------------------------------ type names

    /**
     * Resolves a type name as written in source (generics and array brackets allowed) to a
     * static reference of that type.
     *
     * @param written e.g. {@code "List<String>"}, {@code "java.util.Map.Entry"}, {@code "int[]"}
     * @return the type, or empty if unknown
     */
    public Optional<JavaType> resolveTypeName(String written) {
        String raw = stripGenerics(written.strip());
        int dims = 0;
        while (raw.endsWith("[]")) {
            raw = raw.substring(0, raw.length() - 2).strip();
            dims++;
        }
        if (raw.endsWith("...")) {
            raw = raw.substring(0, raw.length() - 3).strip();
            dims++;
        }
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        if (PRIMITIVES.contains(raw)) {
            return Optional.of(new JavaType(raw, false, false, dims, false));
        }
        Optional<JavaType> base = raw.indexOf('.') >= 0 ? qualified(raw) : simple(raw);
        int d = dims;
        List<String> args = dims == 0 ? typeArguments(written) : List.of();
        return base.map(b -> new JavaType(b.name(), b.local(), d == 0, d, false, args));
    }

    private Optional<JavaType> simple(String name) {
        if (model.findType(name).isPresent()) {
            return Optional.of(new JavaType(name, true, true, 0, false));
        }
        for (JavaSourceModel.Import im : model.imports()) {
            if (!im.isStatic() && !im.wildcard() && im.name().endsWith("." + name)) {
                return Optional.of(jdk(binaryNameOf(im.name()), true));
            }
        }
        if (loadClass("java.lang." + name).isPresent()) {
            return Optional.of(jdk("java.lang." + name, true));
        }
        for (JavaSourceModel.Import im : model.imports()) {
            if (!im.isStatic() && im.wildcard()) {
                String qn = im.name().substring(0, im.name().length() - 2) + "." + name;
                if (index.isClass(qn) || loadClass(binaryNameOf(qn)).isPresent()) {
                    return Optional.of(jdk(binaryNameOf(qn), true));
                }
            }
        }
        List<String> candidates = index.fqcnsForSimpleName(name);
        if (candidates.size() == 1) {
            return Optional.of(jdk(candidates.get(0), true));
        }
        return Optional.empty();
    }

    private Optional<JavaType> qualified(String raw) {
        String binary = binaryNameOf(raw);
        if (loadClass(binary).isPresent()) {
            return Optional.of(jdk(binary, true));
        }
        int dot = raw.indexOf('.');
        String head = raw.substring(0, dot);
        Optional<JavaType> outer = simple(head);
        if (outer.isEmpty()) {
            return Optional.empty();
        }
        String rest = raw.substring(dot + 1);
        if (outer.get().local()) {
            String last = rest.substring(rest.lastIndexOf('.') + 1);
            return model.findType(last).map(t -> new JavaType(last, true, true, 0, false));
        }
        String nested = outer.get().name() + "$" + rest.replace('.', '$');
        return loadClass(nested).map(c -> jdk(nested, true));
    }

    /** "java.util.Map.Entry" -> "java.util.Map$Entry" when the outer class exists. */
    private String binaryNameOf(String qualified) {
        if (loadClass(qualified).isPresent() || index.isClass(qualified)) {
            return qualified;
        }
        String[] parts = qualified.split("\\.");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('.');
            }
            sb.append(parts[i]);
            if (Character.isUpperCase(parts[i].isEmpty() ? 'a' : parts[i].charAt(0)) && loadClass(sb.toString()).isPresent()) {
                StringBuilder nested = new StringBuilder(sb);
                for (int k = i + 1; k < parts.length; k++) {
                    nested.append('$').append(parts[k]);
                }
                return nested.toString();
            }
        }
        return qualified;
    }

    /** Top-level type arguments of a written type: "Map<String, List<X>>" gives [String, List<X>]. */
    static List<String> typeArguments(String written) {
        int lt = written.indexOf('<');
        int gt = written.lastIndexOf('>');
        if (lt < 0 || gt < lt) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = lt + 1;
        for (int i = lt + 1; i < gt; i++) {
            char c = written.charAt(i);
            if (c == '<') {
                depth++;
            } else if (c == '>') {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(written.substring(start, i).strip());
                start = i + 1;
            }
        }
        String last = written.substring(start, gt).strip();
        if (!last.isEmpty()) {
            out.add(last);
        }
        return out;
    }

    static String stripGenerics(String s) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') {
                depth++;
            } else if (c == '>') {
                depth--;
            } else if (depth == 0 && !Character.isWhitespace(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Loads a class by binary name without initializing it.
     *
     * @param binaryName e.g. {@code java.util.Map$Entry}
     * @return the class, or empty
     */
    public Optional<Class<?>> loadClass(String binaryName) {
        return classes.computeIfAbsent(binaryName, n -> {
            try {
                return Optional.of(Class.forName(n, false, JavaTypeResolver.class.getClassLoader()));
            } catch (ClassNotFoundException | LinkageError | SecurityException e) {
                return Optional.empty();
            }
        });
    }

    // ------------------------------------------------------------------ members and signatures

    /**
     * Simplifies a reflected type name for display: {@code java.util.List<java.lang.String>}
     * becomes {@code List<String>}.
     *
     * @param typeName the type name
     * @return the short form
     */
    public static String simplify(String typeName) {
        return PACKAGE_PREFIX.matcher(typeName.replace('$', '.')).replaceAll("");
    }

    /**
     * Lists the members accessible on a type: static members (and nested types) for a static
     * reference, instance members otherwise; overloads merged.
     *
     * @param type the type
     * @return the members
     */
    public List<Member> members(JavaType type) {
        Map<String, Member> out = new LinkedHashMap<>();
        if (type.isPackage() || type.primitive()) {
            return List.of();
        }
        if (type.dims() > 0) {
            out.put("length:F", new Member("length", CompletionItem.Kind.FIELD, "int", "", 0, false, false,
                    type.simpleName(), false));
            jdkMembers(Object.class, false, out);
            return List.copyOf(out.values());
        }
        if (type.local()) {
            localMembers(type.name(), type.staticRef(), out, new HashSet<>());
        } else {
            loadClass(type.name()).ifPresent(c -> {
                if (type.staticRef()) {
                    out.put("class:F", new Member("class", CompletionItem.Kind.FIELD, "Class<" + c.getSimpleName() + ">",
                            "", 0, true, false, c.getSimpleName(), false));
                }
                jdkMembers(c, type.staticRef(), out);
            });
        }
        return List.copyOf(out.values());
    }

    private void localMembers(String typeName, boolean statics, Map<String, Member> out, Set<String> visited) {
        Optional<JavaSourceModel.TypeInfo> oti = model.findType(typeName);
        if (oti.isEmpty() || !visited.add(typeName)) {
            return;
        }
        JavaSourceModel.TypeInfo t = oti.get();
        for (JavaSourceModel.FieldInfo f : t.fields()) {
            if (t.kind() == JavaSourceModel.TypeKind.RECORD && !f.isStatic()) {
                continue; // components are private; the accessor methods are listed instead
            }
            if (f.isStatic() == statics) {
                out.putIfAbsent(f.name() + ":F", new Member(f.name(), CompletionItem.Kind.FIELD, f.type(), "", 0,
                        f.isStatic(), false, t.name(), false));
            }
        }
        Map<String, List<JavaSourceModel.MethodInfo>> byName = new LinkedHashMap<>();
        for (JavaSourceModel.MethodInfo m : t.methods()) {
            if (!m.constructor() && m.isStatic() == statics) {
                byName.computeIfAbsent(m.name(), k -> new ArrayList<>()).add(m);
            }
        }
        for (Map.Entry<String, List<JavaSourceModel.MethodInfo>> e : byName.entrySet()) {
            List<JavaSourceModel.MethodInfo> ms = e.getValue();
            ms.sort(Comparator.comparingInt(m -> m.params().size()));
            JavaSourceModel.MethodInfo m = ms.get(0);
            StringBuilder ps = new StringBuilder();
            for (JavaSourceModel.Param p : m.params()) {
                if (ps.length() > 0) {
                    ps.append(", ");
                }
                ps.append(p.type()).append(' ').append(p.name());
            }
            boolean args = ms.stream().anyMatch(x -> !x.params().isEmpty());
            out.putIfAbsent(e.getKey() + ":M", new Member(e.getKey(), CompletionItem.Kind.METHOD, m.returnType(),
                    ps.toString(), ms.size(), m.isStatic(), false, t.name(), args));
        }
        if (statics) {
            for (JavaSourceModel.TypeInfo nested : model.types()) {
                if (t.name().equals(nested.outer())) {
                    out.putIfAbsent(nested.name() + ":T", new Member(nested.name(), kindOf(nested.kind()), nested.name(),
                            "", 0, true, false, t.name(), false));
                }
            }
            if (t.kind() == JavaSourceModel.TypeKind.ENUM) {
                out.putIfAbsent("values:M", new Member("values", CompletionItem.Kind.METHOD, t.name() + "[]", "", 1,
                        true, false, t.name(), false));
                out.putIfAbsent("valueOf:M", new Member("valueOf", CompletionItem.Kind.METHOD, t.name(), "String name",
                        1, true, false, t.name(), true));
            }
        }
        if (t.superclass() != null) {
            Optional<JavaType> sup = resolveTypeName(t.superclass());
            if (sup.isPresent() && sup.get().local()) {
                localMembers(sup.get().name(), statics, out, visited);
            } else {
                sup.flatMap(s -> loadClass(s.name())).ifPresent(c -> jdkMembers(c, statics, out));
            }
        } else if (!statics) {
            Class<?> base = switch (t.kind()) {
                case ENUM -> Enum.class;
                case RECORD -> Record.class;
                default -> Object.class;
            };
            jdkMembers(base, false, out);
        }
        if (!statics) {
            for (String iface : t.interfaces()) {
                resolveTypeName(iface).filter(it -> !it.local()).flatMap(it -> loadClass(it.name()))
                        .ifPresent(c -> jdkMembers(c, false, out));
            }
        }
    }

    private static CompletionItem.Kind kindOf(JavaSourceModel.TypeKind k) {
        return switch (k) {
            case INTERFACE, ANNOTATION -> CompletionItem.Kind.INTERFACE;
            case ENUM -> CompletionItem.Kind.ENUM;
            default -> CompletionItem.Kind.CLASS;
        };
    }

    private static void jdkMembers(Class<?> c, boolean statics, Map<String, Member> out) {
        try {
            for (Field f : c.getFields()) {
                if (Modifier.isStatic(f.getModifiers()) == statics) {
                    out.putIfAbsent(f.getName() + ":F", new Member(f.getName(), CompletionItem.Kind.FIELD,
                            simplify(f.getGenericType().getTypeName()), "", 0, statics,
                            f.isAnnotationPresent(Deprecated.class), c.getSimpleName(), false));
                }
            }
            Map<String, List<Method>> byName = new LinkedHashMap<>();
            Method[] methods = c.getMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            for (Method m : methods) {
                if (Modifier.isStatic(m.getModifiers()) == statics) {
                    byName.computeIfAbsent(m.getName(), k -> new ArrayList<>()).add(m);
                }
            }
            for (Map.Entry<String, List<Method>> e : byName.entrySet()) {
                List<Method> ms = e.getValue();
                ms.sort(Comparator.comparing((Method x) -> x.isBridge()).thenComparingInt(Method::getParameterCount));
                Method m = ms.get(0);
                boolean args = ms.stream().anyMatch(x -> x.getParameterCount() > 0);
                boolean deprecated = ms.stream().allMatch(x -> x.isAnnotationPresent(Deprecated.class));
                long distinct = ms.stream().filter(x -> !x.isBridge()).map(x -> Arrays.toString(x.getParameterTypes())).distinct().count();
                out.putIfAbsent(e.getKey() + ":M", new Member(e.getKey(), CompletionItem.Kind.METHOD,
                        simplify(m.getGenericReturnType().getTypeName()), paramList(m.getGenericParameterTypes(), m.isVarArgs()),
                        (int) distinct, statics, deprecated, c.getSimpleName(), args));
            }
            if (statics) {
                for (Class<?> nested : c.getClasses()) {
                    if (Modifier.isPublic(nested.getModifiers())) {
                        CompletionItem.Kind k = nested.isInterface() ? CompletionItem.Kind.INTERFACE
                                : nested.isEnum() ? CompletionItem.Kind.ENUM : CompletionItem.Kind.CLASS;
                        out.putIfAbsent(nested.getSimpleName() + ":T", new Member(nested.getSimpleName(), k,
                                simplify(nested.getName()), "", 0, true, nested.isAnnotationPresent(Deprecated.class),
                                c.getSimpleName(), false));
                    }
                }
            }
        } catch (LinkageError | SecurityException e) {
            // incomplete reflection data: offer what was collected
        }
    }

    private static String paramList(Type[] types, boolean varargs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            String t = simplify(types[i].getTypeName());
            if (varargs && i == types.length - 1 && t.endsWith("[]")) {
                t = t.substring(0, t.length() - 2) + "...";
            }
            sb.append(t);
        }
        return sb.toString();
    }

    /**
     * Returns the overloads of a method for signature help.
     *
     * @param type the receiver type
     * @param name the method name
     * @return signatures sorted by parameter count
     */
    public List<SignatureInformation> methodSignatures(JavaType type, String name) {
        List<SignatureInformation> out = new ArrayList<>();
        if (type.local()) {
            localSignatures(type.name(), name, out, new HashSet<>());
        } else if (type.dims() == 0) {
            loadClass(type.name()).ifPresent(c -> jdkSignatures(c.getMethods(), name, out));
        }
        out.sort(Comparator.comparingInt(s -> s.parameters().size()));
        return dedupe(out);
    }

    private void localSignatures(String typeName, String name, List<SignatureInformation> out, Set<String> visited) {
        Optional<JavaSourceModel.TypeInfo> oti = model.findType(typeName);
        if (oti.isEmpty() || !visited.add(typeName)) {
            return;
        }
        for (JavaSourceModel.MethodInfo m : oti.get().methods()) {
            if (!m.constructor() && m.name().equals(name)) {
                out.add(localSignature(m));
            }
        }
        String sup = oti.get().superclass();
        if (sup != null) {
            resolveTypeName(sup).ifPresent(s -> {
                if (s.local()) {
                    localSignatures(s.name(), name, out, visited);
                } else {
                    loadClass(s.name()).ifPresent(c -> jdkSignatures(c.getMethods(), name, out));
                }
            });
        } else {
            jdkSignatures(Object.class.getMethods(), name, out);
        }
    }

    private static SignatureInformation localSignature(JavaSourceModel.MethodInfo m) {
        List<ParameterInformation> ps = new ArrayList<>();
        for (JavaSourceModel.Param p : m.params()) {
            ps.add(new ParameterInformation(p.type() + " " + p.name(), null));
        }
        boolean varargs = !m.params().isEmpty() && m.params().get(m.params().size() - 1).type().endsWith("...");
        return new SignatureInformation(m.name(), m.returnType(), ps, varargs, null);
    }

    private static void jdkSignatures(Method[] methods, String name, List<SignatureInformation> out) {
        // one signature per parameter list; bridge methods only when nothing else declares it
        Map<String, Method> byParams = new LinkedHashMap<>();
        for (Method m : methods) {
            if (m.getName().equals(name)) {
                String key = Arrays.toString(m.getParameterTypes());
                Method prev = byParams.get(key);
                if (prev == null || prev.isBridge() && !m.isBridge()) {
                    byParams.put(key, m);
                }
            }
        }
        for (Method m : byParams.values()) {
            out.add(new SignatureInformation(name, simplify(m.getGenericReturnType().getTypeName()),
                    params(m.getGenericParameterTypes(), m.isVarArgs()), m.isVarArgs(), null));
        }
    }

    private static List<ParameterInformation> params(Type[] types, boolean varargs) {
        List<ParameterInformation> ps = new ArrayList<>();
        for (int i = 0; i < types.length; i++) {
            String t = simplify(types[i].getTypeName());
            if (varargs && i == types.length - 1 && t.endsWith("[]")) {
                t = t.substring(0, t.length() - 2) + "...";
            }
            ps.add(new ParameterInformation(t, null));
        }
        return ps;
    }

    /**
     * Returns the constructors of a type for signature help after {@code new}.
     *
     * @param type the type
     * @return signatures sorted by parameter count
     */
    public List<SignatureInformation> constructorSignatures(JavaType type) {
        List<SignatureInformation> out = new ArrayList<>();
        if (type.local()) {
            model.findType(type.name()).ifPresent(t -> {
                for (JavaSourceModel.MethodInfo m : t.methods()) {
                    if (m.constructor() && !m.params().isEmpty() || m.constructor() && m.bodyStart() >= 0) {
                        out.add(new SignatureInformation(t.name(), null, localSignature(m).parameters(),
                                localSignature(m).varargs(), null));
                    }
                }
                if (out.isEmpty() && t.kind() == JavaSourceModel.TypeKind.RECORD) {
                    List<ParameterInformation> ps = new ArrayList<>();
                    for (JavaSourceModel.FieldInfo f : t.fields()) {
                        if (!f.isStatic()) {
                            ps.add(new ParameterInformation(f.type() + " " + f.name(), null));
                        }
                    }
                    out.add(new SignatureInformation(t.name(), null, ps, false, null));
                }
                if (out.isEmpty()) {
                    out.add(new SignatureInformation(t.name(), null, List.of(), false, null));
                }
            });
        } else {
            loadClass(type.name()).ifPresent(c -> {
                try {
                    for (Constructor<?> k : c.getConstructors()) {
                        out.add(new SignatureInformation(c.getSimpleName(), null,
                                params(k.getGenericParameterTypes(), k.isVarArgs()), k.isVarArgs(), null));
                    }
                } catch (LinkageError | SecurityException e) {
                    // no constructors available
                }
            });
        }
        out.sort(Comparator.comparingInt(s -> s.parameters().size()));
        return dedupe(out);
    }

    private static List<SignatureInformation> dedupe(List<SignatureInformation> in) {
        Map<String, SignatureInformation> m = new LinkedHashMap<>();
        for (SignatureInformation s : in) {
            m.putIfAbsent(s.label(), s);
        }
        return new ArrayList<>(m.values());
    }
}
