package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.TokenType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Symbols extracted from one Java source text by {@link JavaSourceParser}: package, imports,
 * type declarations with their fields and methods, and local variables with their scopes.
 * Immutable; offsets refer to the parsed text. No Swing dependency.
 */
public final class JavaSourceModel {

    /**
     * A significant token (no whitespace or comments); operators are split into single
     * characters.
     *
     * @param type  lexer token type
     * @param text  token text
     * @param start offset in the text
     */
    public record Tok(TokenType type, String text, int start) {

        /**
         * Returns the offset just past the token.
         *
         * @return the end offset
         */
        public int end() {
            return start + text.length();
        }
    }

    /**
     * An import declaration.
     *
     * @param name     the imported name, e.g. {@code java.util.List} or {@code java.util.*}
     * @param isStatic whether it is a static import
     */
    public record Import(String name, boolean isStatic) {

        /**
         * Returns whether this is an on-demand import ({@code .*}).
         *
         * @return {@code true} for wildcard imports
         */
        public boolean wildcard() {
            return name.endsWith(".*");
        }
    }

    /**
     * A method or record parameter.
     *
     * @param type the declared type as written
     * @param name the name
     */
    public record Param(String type, String name) {
    }

    /**
     * A field (including enum constants and record components).
     *
     * @param type     declared type as written
     * @param name     the name
     * @param isStatic whether it is static
     * @param offset   offset of the name
     */
    public record FieldInfo(String type, String name, boolean isStatic, int offset) {
    }

    /**
     * A method or constructor.
     *
     * @param name        the name (class name for constructors)
     * @param returnType  return type as written, {@code null} for constructors
     * @param params      the parameters
     * @param isStatic    whether it is static
     * @param constructor whether it is a constructor
     * @param offset      offset of the name
     * @param bodyStart   offset of the body's '{', or -1 for abstract methods
     * @param bodyEnd     offset of the body's '}', or -1
     */
    public record MethodInfo(String name, String returnType, List<Param> params, boolean isStatic, boolean constructor,
                             int offset, int bodyStart, int bodyEnd) {
    }

    /** Kinds of type declarations. */
    public enum TypeKind {
        /** A class. */
        CLASS,
        /** An interface. */
        INTERFACE,
        /** An enum. */
        ENUM,
        /** A record. */
        RECORD,
        /** An annotation type ({@code @interface}). */
        ANNOTATION
    }

    /**
     * A type declaration.
     *
     * @param name          simple name
     * @param kind          the kind
     * @param outer         simple name of the enclosing type, or {@code null}
     * @param offset        offset of the name
     * @param bodyStart     offset of the body's '{'
     * @param bodyEnd       offset of the body's '}' (end of text if unclosed)
     * @param superclass    the extended class as written, or {@code null}
     * @param interfaces    implemented (or, for interfaces, extended) types as written
     * @param fields        fields, enum constants and record components
     * @param methods       methods and constructors
     * @param isStatic      whether the type is declared static (nested types)
     */
    public record TypeInfo(String name, TypeKind kind, String outer, int offset, int bodyStart, int bodyEnd,
                           String superclass, List<String> interfaces, List<FieldInfo> fields,
                           List<MethodInfo> methods, boolean isStatic) {
    }

    /**
     * A local variable, parameter of a lambda, or pattern variable.
     *
     * @param type        declared type as written ({@code "var"} for inferred), or {@code null}
     *                    for untyped lambda parameters
     * @param name        the name
     * @param offset      offset of the name
     * @param scopeEnd    offset where its scope ends
     * @param initializer the initializer expression text, or {@code null}
     */
    public record LocalVar(String type, String name, int offset, int scopeEnd, String initializer) {
    }

    private final String packageName;
    private final List<Import> imports;
    private final List<TypeInfo> types;
    private final List<LocalVar> locals;
    private final List<Tok> tokens;

    JavaSourceModel(String packageName, List<Import> imports, List<TypeInfo> types, List<LocalVar> locals,
                    List<Tok> tokens) {
        this.packageName = packageName;
        this.imports = List.copyOf(imports);
        this.types = List.copyOf(types);
        this.locals = List.copyOf(locals);
        this.tokens = List.copyOf(tokens);
    }

    /**
     * Returns the package name.
     *
     * @return the package, or {@code ""} for the default package
     */
    public String packageName() {
        return packageName;
    }

    /**
     * Returns the imports.
     *
     * @return imports in source order
     */
    public List<Import> imports() {
        return imports;
    }

    /**
     * Returns all type declarations, nested ones included.
     *
     * @return types in source order
     */
    public List<TypeInfo> types() {
        return types;
    }

    /**
     * Returns all local variables of the file.
     *
     * @return locals in source order
     */
    public List<LocalVar> locals() {
        return locals;
    }

    /**
     * Returns the significant tokens.
     *
     * @return tokens in source order
     */
    public List<Tok> tokens() {
        return tokens;
    }

    /**
     * Finds a type declared in this file.
     *
     * @param simpleName the name
     * @return the type, if declared here
     */
    public Optional<TypeInfo> findType(String simpleName) {
        return types.stream().filter(t -> t.name().equals(simpleName)).findFirst();
    }

    /**
     * Returns the innermost type whose body contains an offset.
     *
     * @param offset document offset
     * @return the type, if any
     */
    public Optional<TypeInfo> typeAt(int offset) {
        TypeInfo best = null;
        for (TypeInfo t : types) {
            if (t.bodyStart() < offset && offset <= t.bodyEnd()
                    && (best == null || t.bodyStart() > best.bodyStart())) {
                best = t;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Returns the types enclosing an offset, innermost first.
     *
     * @param offset document offset
     * @return the enclosing types
     */
    public List<TypeInfo> enclosingTypes(int offset) {
        List<TypeInfo> out = new ArrayList<>();
        for (TypeInfo t : types) {
            if (t.bodyStart() < offset && offset <= t.bodyEnd()) {
                out.add(t);
            }
        }
        out.sort((a, b) -> Integer.compare(b.bodyStart(), a.bodyStart()));
        return out;
    }

    /**
     * Returns the method whose body contains an offset.
     *
     * @param offset document offset
     * @return the method, if any
     */
    public Optional<MethodInfo> methodAt(int offset) {
        MethodInfo best = null;
        for (TypeInfo t : types) {
            for (MethodInfo m : t.methods()) {
                if (m.bodyStart() >= 0 && m.bodyStart() < offset && offset <= m.bodyEnd()
                        && (best == null || m.bodyStart() > best.bodyStart())) {
                    best = m;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Returns the variables visible at an offset: locals declared before it whose scope
     * contains it, and the parameters of the enclosing method; inner declarations shadow
     * outer ones; nearest first.
     *
     * @param offset document offset
     * @return the visible variables
     */
    public List<LocalVar> localsAt(int offset) {
        List<LocalVar> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = locals.size() - 1; i >= 0; i--) {
            LocalVar v = locals.get(i);
            if (v.offset() < offset && offset <= v.scopeEnd() && seen.add(v.name())) {
                out.add(v);
            }
        }
        methodAt(offset).ifPresent(m -> {
            for (Param p : m.params()) {
                if (seen.add(p.name())) {
                    out.add(new LocalVar(p.type(), p.name(), m.offset(), m.bodyEnd(), null));
                }
            }
        });
        return out;
    }

    /**
     * Returns the index of the last token that starts before an offset.
     *
     * @param offset document offset
     * @return the token index, or -1
     */
    public int tokenIndexBefore(int offset) {
        int lo = 0;
        int hi = tokens.size() - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (tokens.get(mid).start() < offset) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }
}
