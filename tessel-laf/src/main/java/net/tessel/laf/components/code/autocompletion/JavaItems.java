package net.tessel.laf.components.code.autocompletion;

import java.lang.reflect.Modifier;
import java.util.Set;

/** Factory methods for Java completion items shared by the built-in providers. */
final class JavaItems {

    private JavaItems() {
    }

    static final Set<Character> METHOD_COMMIT = Set.of('(');
    static final Set<Character> VALUE_COMMIT = Set.of(';');
    static final Set<Character> TYPE_COMMIT = Set.of('.', '(');

    /** A method item: "name(params) : ret", inserting "name()" or "name($0)" with the caret inside. */
    static CompletionItem method(String name, String params, String returnType, int overloads, boolean takesArguments,
                                 boolean deprecated, Object data) {
        String detail = "(" + params + ")" + (returnType != null ? " : " + returnType : "")
                + (overloads > 1 ? "   +" + (overloads - 1) + " overload" + (overloads > 2 ? "s" : "") : "");
        CompletionItem.Builder b = CompletionItem.builder(name, CompletionItem.Kind.METHOD)
                .detail(detail)
                .deprecated(deprecated)
                .commitCharacters(METHOD_COMMIT)
                .data(data);
        if (takesArguments) {
            b.snippet(name + "($0)");
        } else {
            b.insertText(name + "()");
        }
        return b.build();
    }

    static CompletionItem field(String name, String type, boolean isStatic, boolean deprecated, Object data) {
        return CompletionItem.builder(name, CompletionItem.Kind.FIELD)
                .detail(type + (isStatic ? "  (static)" : ""))
                .deprecated(deprecated)
                .commitCharacters(VALUE_COMMIT)
                .data(data)
                .build();
    }

    static CompletionItem type(String simpleName, char kind, String packageName, String importClass, Object data) {
        CompletionItem.Kind k = switch (kind) {
            case 'I', 'A' -> CompletionItem.Kind.INTERFACE;
            case 'E' -> CompletionItem.Kind.ENUM;
            default -> CompletionItem.Kind.CLASS;
        };
        return CompletionItem.builder(simpleName, k)
                .detail(packageName)
                .importClass(importClass)
                .commitCharacters(TYPE_COMMIT)
                .sortText((packageName.startsWith("java.lang") || packageName.startsWith("java.util") ? "0" : "1") + simpleName)
                .data(data)
                .build();
    }

    /** HTML summary of a JDK class from reflection (the JDK ships no Javadoc at runtime). */
    static String classDoc(Class<?> c) {
        StringBuilder sb = new StringBuilder("<html><body>");
        sb.append("<b>").append(esc(Modifier.toString(c.getModifiers() & ~Modifier.INTERFACE & ~Modifier.ABSTRACT)))
                .append(' ').append(c.isInterface() ? (c.isAnnotation() ? "@interface" : "interface")
                        : c.isEnum() ? "enum" : c.isRecord() ? "record" : "class")
                .append(' ').append(esc(c.getSimpleName())).append("</b><br>");
        sb.append("<i>").append(esc(c.getPackageName())).append("</i>");
        if (c.getSuperclass() != null && c.getSuperclass() != Object.class) {
            sb.append("<br>extends ").append(esc(JavaTypeResolver.simplify(c.getGenericSuperclass().getTypeName())));
        }
        if (c.getInterfaces().length > 0) {
            sb.append("<br>").append(c.isInterface() ? "extends " : "implements ");
            java.lang.reflect.Type[] is = c.getGenericInterfaces();
            for (int i = 0; i < is.length && i < 6; i++) {
                sb.append(i > 0 ? ", " : "").append(esc(JavaTypeResolver.simplify(is[i].getTypeName())));
            }
        }
        if (c.isAnnotationPresent(Deprecated.class)) {
            sb.append("<br><b>Deprecated</b>");
        }
        sb.append("<br><br>").append(c.getConstructors().length).append(" public constructors, ")
                .append(c.getMethods().length).append(" public methods");
        return sb.append("</body></html>").toString();
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
