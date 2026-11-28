package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.JavaLexer;
import net.tessel.laf.components.code.LexResult;
import net.tessel.laf.components.code.Lexer;
import net.tessel.laf.components.code.Token;
import net.tessel.laf.components.code.TokenType;
import java.nio.CharBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/**
 * A lightweight, error-tolerant Java declaration parser (no compiler). It tokenizes with
 * {@link JavaLexer} and recognises declarations by brace structure and token patterns, so it
 * copes with incomplete code while typing (unclosed braces extend to the end of the text).
 * No Swing dependency.
 */
public final class JavaSourceParser {

    private static final Set<String> MODIFIERS = Set.of("public", "protected", "private", "static", "final",
            "abstract", "native", "synchronized", "transient", "volatile", "strictfp", "default", "sealed",
            "non-sealed");
    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "interface", "enum", "record");
    private static final Set<String> LOCAL_TERMINATORS = Set.of("=", ";", ",", ":", ")");

    private enum FrameKind { TYPE, METHOD, BLOCK }

    private static final class TypeBuilder {
        String name;
        JavaSourceModel.TypeKind kind;
        String outer;
        int offset;
        int bodyStart;
        int bodyEnd = -1;
        String superclass;
        final List<String> interfaces = new ArrayList<>();
        final List<JavaSourceModel.FieldInfo> fields = new ArrayList<>();
        final List<JavaSourceModel.MethodInfo> methods = new ArrayList<>();
        final List<JavaSourceModel.Param> components = new ArrayList<>();
        boolean isStatic;
        int index;
    }

    private static final class MethodBuilder {
        String name;
        String returnType;
        List<JavaSourceModel.Param> params;
        boolean isStatic;
        boolean constructor;
        int offset;
        int bodyStart = -1;
        TypeBuilder owner;
        int index;
    }

    private static final class Frame {
        final FrameKind kind;
        final TypeBuilder type;
        final MethodBuilder method;
        final List<int[]> localIdx = new ArrayList<>();

        Frame(FrameKind kind, TypeBuilder type, MethodBuilder method) {
            this.kind = kind;
            this.type = type;
            this.method = method;
        }
    }

    private record PendingLocal(String type, String name, int offset, String init) {
    }

    private final String text;
    private final List<JavaSourceModel.Tok> t;
    private final int n;
    private String packageName = "";
    private final List<JavaSourceModel.Import> imports = new ArrayList<>();
    private final List<TypeBuilder> types = new ArrayList<>();
    private final List<MethodBuilder> methods = new ArrayList<>();
    private final List<PendingLocal> pendingLocals = new ArrayList<>();
    private final List<Integer> localScopeEnd = new ArrayList<>();
    private final Deque<Frame> stack = new ArrayDeque<>();
    private TypeBuilder pendingType;
    private MethodBuilder pendingMethod;

    private JavaSourceParser(String text) {
        this.text = text;
        this.t = tokenize(text);
        this.n = t.size();
    }

    /**
     * Parses a source text.
     *
     * @param text the Java source
     * @return the extracted symbols
     */
    public static JavaSourceModel parse(String text) {
        JavaSourceParser p = new JavaSourceParser(text);
        p.run();
        return p.build();
    }

    /**
     * Tokenizes a text into significant tokens (no whitespace or comments, operators split
     * into single characters).
     *
     * @param text the source
     * @return the tokens
     */
    public static List<JavaSourceModel.Tok> tokenize(String text) {
        JavaLexer lexer = new JavaLexer();
        List<JavaSourceModel.Tok> out = new ArrayList<>(text.length() / 4);
        int state = Lexer.INITIAL_STATE;
        int lineStart = 0;
        int len = text.length();
        while (lineStart <= len) {
            int nl = text.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? len : nl;
            LexResult r = lexer.tokenizeLine(CharBuffer.wrap(text, lineStart, lineEnd), state);
            state = r.endState();
            for (Token tok : r.tokens()) {
                TokenType type = tok.type();
                if (type == TokenType.WHITESPACE || type.isComment()) {
                    continue;
                }
                int s = lineStart + tok.start();
                if (type == TokenType.OPERATOR) {
                    for (int k = 0; k < tok.length(); k++) {
                        out.add(new JavaSourceModel.Tok(type, String.valueOf(text.charAt(s + k)), s + k));
                    }
                } else {
                    out.add(new JavaSourceModel.Tok(type, text.substring(s, s + tok.length()), s));
                }
            }
            if (nl < 0) {
                break;
            }
            lineStart = nl + 1;
        }
        return out;
    }

    // ------------------------------------------------------------------ token helpers

    private String tx(int i) {
        return i >= 0 && i < n ? t.get(i).text() : "";
    }

    private boolean is(int i, String s) {
        return tx(i).equals(s);
    }

    private boolean isName(int i) {
        if (i < 0 || i >= n) {
            return false;
        }
        JavaSourceModel.Tok k = t.get(i);
        return (k.type() == TokenType.IDENTIFIER || k.type() == TokenType.TYPE)
                && Character.isJavaIdentifierStart(k.text().charAt(0));
    }

    private boolean isPrimitive(int i) {
        return i >= 0 && i < n && t.get(i).type() == TokenType.TYPE
                && Character.isLowerCase(t.get(i).text().charAt(0));
    }

    private boolean isKeyword(int i, String s) {
        return i >= 0 && i < n && t.get(i).type() == TokenType.KEYWORD && t.get(i).text().equals(s);
    }

    // ------------------------------------------------------------------ main loop

    private void run() {
        for (int i = 0; i < n; i++) {
            JavaSourceModel.Tok k = t.get(i);
            String x = k.text();
            if (stack.isEmpty() && isKeyword(i, "package")) {
                StringBuilder sb = new StringBuilder();
                int j = i + 1;
                while (j < n && !is(j, ";")) {
                    sb.append(tx(j));
                    j++;
                }
                packageName = sb.toString();
                i = j;
                continue;
            }
            if (stack.isEmpty() && isKeyword(i, "import")) {
                int j = i + 1;
                boolean st = false;
                if (isKeyword(j, "static")) {
                    st = true;
                    j++;
                }
                StringBuilder sb = new StringBuilder();
                while (j < n && !is(j, ";")) {
                    sb.append(tx(j));
                    j++;
                }
                imports.add(new JavaSourceModel.Import(sb.toString(), st));
                i = j;
                continue;
            }
            if (isTypeDeclStart(i)) {
                int brace = parseTypeHeader(i);
                if (brace > i) {
                    i = brace - 1;
                }
                continue;
            }
            if (k.type() == TokenType.BRACKET && x.equals("{")) {
                openBrace(i);
                continue;
            }
            if (k.type() == TokenType.BRACKET && x.equals("}")) {
                closeBrace(k.start());
                continue;
            }
            Frame top = stack.peek();
            if (top == null) {
                continue;
            }
            if (top.kind == FrameKind.TYPE && atStatementStart(i)) {
                int r = parseMember(i, top.type);
                if (r > i) {
                    i = r - 1;
                }
                continue;
            }
            if (top.kind != FrameKind.TYPE) {
                if (isKeyword(i, "instanceof")) {
                    patternVariable(i);
                } else if (is(i, "-") && is(i + 1, ">") && t.get(i + 1).start() == k.start() + 1) {
                    lambdaParams(i);
                } else if (localStart(i)) {
                    localDeclaration(i);
                }
            }
        }
        while (!stack.isEmpty()) {
            closeBrace(text.length());
        }
    }

    private boolean isTypeDeclStart(int i) {
        JavaSourceModel.Tok k = t.get(i);
        boolean kw = k.type() == TokenType.KEYWORD && TYPE_KEYWORDS.contains(k.text());
        boolean annotation = k.type() == TokenType.ANNOTATION && k.text().equals("@interface");
        if (!kw && !annotation) {
            return false;
        }
        if (is(i - 1, ".")) {
            return false; // Foo.class
        }
        if (k.text().equals("record") && !(isName(i + 1) && is(i + 2, "(") || isName(i + 1) && is(i + 2, "<"))) {
            return false; // "record" used as an identifier
        }
        return isName(i + 1);
    }

    /** Parses "class Name<T> extends A implements B, C" up to the '{'; returns its index. */
    private int parseTypeHeader(int i) {
        TypeBuilder b = new TypeBuilder();
        String kw = tx(i);
        b.kind = switch (kw) {
            case "interface" -> JavaSourceModel.TypeKind.INTERFACE;
            case "enum" -> JavaSourceModel.TypeKind.ENUM;
            case "record" -> JavaSourceModel.TypeKind.RECORD;
            case "@interface" -> JavaSourceModel.TypeKind.ANNOTATION;
            default -> JavaSourceModel.TypeKind.CLASS;
        };
        b.name = tx(i + 1);
        b.offset = t.get(i + 1).start();
        b.isStatic = modifiersBefore(i).contains("static");
        Frame top = stack.peek();
        if (top != null && top.type != null) {
            b.outer = top.type.name;
        }
        int j = i + 2;
        if (is(j, "<")) {
            j = skipAngles(j);
        }
        if (b.kind == JavaSourceModel.TypeKind.RECORD && is(j, "(")) {
            int[] end = new int[1];
            b.components.addAll(parseParams(j, end));
            j = end[0];
        }
        String clause = null;
        while (j < n && !is(j, "{") && !is(j, ";")) {
            if (isKeyword(j, "extends") || isKeyword(j, "implements") || isKeyword(j, "permits")) {
                clause = tx(j);
                j++;
                continue;
            }
            int[] end = new int[1];
            String type = parseType(j, end);
            if (type != null) {
                if ("extends".equals(clause) && b.kind == JavaSourceModel.TypeKind.CLASS && b.superclass == null) {
                    b.superclass = type;
                } else if ("implements".equals(clause) || "extends".equals(clause)) {
                    b.interfaces.add(type);
                }
                j = end[0];
            } else {
                j++;
            }
        }
        b.index = types.size();
        types.add(b);
        if (is(j, "{")) {
            pendingType = b;
            return j;
        }
        b.bodyStart = j < n ? t.get(j).start() : text.length();
        b.bodyEnd = b.bodyStart;
        return j;
    }

    private Set<String> modifiersBefore(int i) {
        Set<String> out = new java.util.HashSet<>();
        int j = i - 1;
        while (j >= 0 && (MODIFIERS.contains(tx(j)) || t.get(j).type() == TokenType.ANNOTATION)) {
            out.add(tx(j));
            j--;
        }
        return out;
    }

    private void openBrace(int i) {
        Frame f;
        if (pendingType != null) {
            pendingType.bodyStart = t.get(i).start();
            f = new Frame(FrameKind.TYPE, pendingType, null);
            pendingType = null;
            if (f.type.kind == JavaSourceModel.TypeKind.ENUM) {
                enumConstants(i, f.type);
            }
            for (JavaSourceModel.Param p : f.type.components) {
                f.type.fields.add(new JavaSourceModel.FieldInfo(p.type(), p.name(), false, f.type.offset));
                f.type.methods.add(new JavaSourceModel.MethodInfo(p.name(), p.type(), List.of(), false, false,
                        f.type.offset, -1, -1));
            }
        } else if (pendingMethod != null) {
            pendingMethod.bodyStart = t.get(i).start();
            f = new Frame(FrameKind.METHOD, null, pendingMethod);
            pendingMethod = null;
        } else {
            f = new Frame(FrameKind.BLOCK, null, null);
        }
        stack.push(f);
    }

    private void closeBrace(int offset) {
        if (stack.isEmpty()) {
            return;
        }
        Frame f = stack.pop();
        for (int[] li : f.localIdx) {
            localScopeEnd.set(li[0], offset);
        }
        if (f.kind == FrameKind.TYPE) {
            f.type.bodyEnd = offset;
        } else if (f.kind == FrameKind.METHOD) {
            MethodBuilder m = f.method;
            m.owner.methods.set(m.index, new JavaSourceModel.MethodInfo(m.name, m.returnType, m.params, m.isStatic,
                    m.constructor, m.offset, m.bodyStart, offset));
        }
    }

    private void enumConstants(int brace, TypeBuilder type) {
        int depth = 0;
        boolean expectName = true;
        for (int j = brace + 1; j < n; j++) {
            String x = tx(j);
            if (depth == 0 && (x.equals(";") || x.equals("}"))) {
                return;
            }
            if (x.equals("(") || x.equals("{")) {
                depth++;
            } else if (x.equals(")") || x.equals("}")) {
                depth--;
            } else if (depth == 0 && x.equals(",")) {
                expectName = true;
            } else if (depth == 0 && expectName && isName(j)) {
                type.fields.add(new JavaSourceModel.FieldInfo(type.name, x, true, t.get(j).start()));
                expectName = false;
            }
        }
    }

    private boolean atStatementStart(int i) {
        if (i == 0) {
            return true;
        }
        String p = tx(i - 1);
        return p.equals("{") || p.equals("}") || p.equals(";");
    }

    // ------------------------------------------------------------------ members

    /** Parses a member declaration starting at {@code i}; returns where to continue. */
    private int parseMember(int i, TypeBuilder owner) {
        int j = i;
        boolean isStatic = false;
        while (j < n) {
            if (t.get(j).type() == TokenType.ANNOTATION && !is(j, "@interface")) {
                j++;
                if (is(j, "(")) {
                    j = skipParens(j);
                }
            } else if (MODIFIERS.contains(tx(j)) && t.get(j).type() == TokenType.KEYWORD) {
                isStatic |= is(j, "static");
                j++;
            } else {
                break;
            }
        }
        if (j >= n || isTypeDeclStart(j) || is(j, "{")) {
            return j > i ? j : i;
        }
        if (is(j, "<")) {
            j = skipAngles(j);
        }
        if (isName(j) && tx(j).equals(owner.name) && is(j + 1, "(")) {
            int[] end = new int[1];
            List<JavaSourceModel.Param> params = parseParams(j + 1, end);
            return finishMethod(owner, tx(j), null, params, isStatic, true, t.get(j).start(), end[0]);
        }
        if (owner.kind == JavaSourceModel.TypeKind.RECORD && isName(j) && tx(j).equals(owner.name) && is(j + 1, "{")) {
            MethodBuilder m = newMethod(owner, owner.name, null, List.of(), false, true, t.get(j).start());
            pendingMethod = m;
            return j + 1; // compact constructor
        }
        int[] end = new int[1];
        String type = parseType(j, end);
        if (type == null || !isName(end[0])) {
            return i;
        }
        int nameIdx = end[0];
        if (is(nameIdx + 1, "(")) {
            int[] pend = new int[1];
            List<JavaSourceModel.Param> params = parseParams(nameIdx + 1, pend);
            return finishMethod(owner, tx(nameIdx), type, params, isStatic, false, t.get(nameIdx).start(), pend[0]);
        }
        // one or more fields
        int k = nameIdx;
        boolean interfaceConstant = owner.kind == JavaSourceModel.TypeKind.INTERFACE;
        while (k < n && isName(k)) {
            String fieldType = type;
            owner.fields.add(new JavaSourceModel.FieldInfo(fieldType, tx(k), isStatic || interfaceConstant, t.get(k).start()));
            k++;
            while (is(k, "[") && is(k + 1, "]")) {
                k += 2;
            }
            if (is(k, "=")) {
                k = skipExpression(k + 1);
            }
            if (is(k, ",")) {
                k++;
                continue;
            }
            break;
        }
        return is(k, ";") ? k + 1 : Math.max(k, i + 1);
    }

    private MethodBuilder newMethod(TypeBuilder owner, String name, String ret, List<JavaSourceModel.Param> params,
                                    boolean isStatic, boolean ctor, int offset) {
        MethodBuilder m = new MethodBuilder();
        m.name = name;
        m.returnType = ret;
        m.params = List.copyOf(params);
        m.isStatic = isStatic;
        m.constructor = ctor;
        m.offset = offset;
        m.owner = owner;
        m.index = owner.methods.size();
        owner.methods.add(new JavaSourceModel.MethodInfo(name, ret, m.params, isStatic, ctor, offset, -1, -1));
        methods.add(m);
        return m;
    }

    /** After the parameter list: skips throws / default value; registers the method. */
    private int finishMethod(TypeBuilder owner, String name, String ret, List<JavaSourceModel.Param> params,
                             boolean isStatic, boolean ctor, int offset, int afterParams) {
        MethodBuilder m = newMethod(owner, name, ret, params, isStatic, ctor, offset);
        int j = afterParams;
        while (j < n && !is(j, "{") && !is(j, ";") && !is(j, "}")) {
            j++;
        }
        if (is(j, "{")) {
            pendingMethod = m;
            return j;
        }
        return is(j, ";") ? j + 1 : j;
    }

    // ------------------------------------------------------------------ types, params, expressions

    /** Parses a type at {@code j}; stores the index after it in {@code end[0]}. */
    String parseType(int j, int[] end) {
        if (isKeyword(j, "var")) {
            end[0] = j + 1;
            return "var";
        }
        if (!isName(j) && !isPrimitive(j)) {
            return null;
        }
        StringBuilder sb = new StringBuilder(tx(j));
        j++;
        while (is(j, ".") && isName(j + 1)) {
            sb.append('.').append(tx(j + 1));
            j += 2;
        }
        if (is(j, "<")) {
            int close = skipAngles(j);
            if (close < 0) {
                return null;
            }
            for (int k = j; k < close; k++) {
                sb.append(tx(k));
                if (is(k, ",")) {
                    sb.append(' ');
                }
            }
            j = close;
            while (is(j, ".") && isName(j + 1)) {
                sb.append('.').append(tx(j + 1));
                j += 2;
            }
        }
        while (is(j, "[") && is(j + 1, "]")) {
            sb.append("[]");
            j += 2;
        }
        if (is(j, ".") && is(j + 1, ".") && is(j + 2, ".")) {
            sb.append("...");
            j += 3;
        }
        end[0] = j;
        return sb.toString();
    }

    /** Skips a balanced {@code <...>} of type arguments; returns the index after it, or -1. */
    private int skipAngles(int j) {
        int depth = 0;
        int limit = Math.min(n, j + 60);
        for (int k = j; k < limit; k++) {
            String x = tx(k);
            if (x.equals("<")) {
                depth++;
            } else if (x.equals(">")) {
                depth--;
                if (depth == 0) {
                    return k + 1;
                }
            } else if (!(isName(k) || isPrimitive(k) || x.equals(",") || x.equals(".") || x.equals("?")
                    || x.equals("[") || x.equals("]") || x.equals("&") || isKeyword(k, "extends")
                    || isKeyword(k, "super") || t.get(k).type() == TokenType.ANNOTATION)) {
                return -1;
            }
        }
        return -1;
    }

    private int skipParens(int open) {
        int depth = 0;
        for (int k = open; k < n; k++) {
            if (is(k, "(")) {
                depth++;
            } else if (is(k, ")")) {
                depth--;
                if (depth == 0) {
                    return k + 1;
                }
            }
        }
        return n;
    }

    /** Skips an initializer up to ',' or ';' at nesting depth 0; returns that token's index. */
    private int skipExpression(int j) {
        int depth = 0;
        for (int k = j; k < n; k++) {
            String x = tx(k);
            if (x.equals("(") || x.equals("[") || x.equals("{")) {
                depth++;
            } else if (x.equals(")") || x.equals("]") || x.equals("}")) {
                if (depth == 0) {
                    return k;
                }
                depth--;
            } else if (depth == 0 && (x.equals(",") || x.equals(";"))) {
                return k;
            }
        }
        return n;
    }

    /** Parses "(Type a, final Type b)" at {@code open}; stores the index after ')' in {@code end[0]}. */
    private List<JavaSourceModel.Param> parseParams(int open, int[] end) {
        List<JavaSourceModel.Param> out = new ArrayList<>();
        int j = open + 1;
        while (j < n && !is(j, ")")) {
            while (t.get(j).type() == TokenType.ANNOTATION || isKeyword(j, "final")) {
                j++;
                if (is(j, "(")) {
                    j = skipParens(j);
                }
                if (j >= n) {
                    break;
                }
            }
            int[] te = new int[1];
            String type = parseType(j, te);
            if (type != null && isName(te[0])) {
                out.add(new JavaSourceModel.Param(type, tx(te[0])));
                j = te[0] + 1;
            }
            int depth = 0;
            while (j < n) {
                if (is(j, "(") || is(j, "<")) {
                    depth++;
                } else if (is(j, ">") && depth > 0) {
                    depth--;
                } else if (is(j, ")")) {
                    if (depth == 0) {
                        break;
                    }
                    depth--;
                } else if (is(j, ",") && depth == 0) {
                    j++;
                    break;
                } else if (is(j, "{") || is(j, ";")) {
                    end[0] = j;
                    return out;
                }
                j++;
            }
        }
        end[0] = Math.min(n, j + 1);
        return out;
    }

    // ------------------------------------------------------------------ locals

    private boolean localStart(int i) {
        String p = tx(i - 1);
        if (p.equals("{") || p.equals("}") || p.equals(";")) {
            return true;
        }
        if (p.equals("(")) {
            String before = tx(i - 2);
            return before.equals("for") || before.equals("catch") || before.equals("try");
        }
        return p.equals(":") && tx(i - 2).equals("default") || p.equals(">") && is(i - 2, "-");
    }

    private void addLocal(String type, String name, int offset, String init) {
        Frame f = stack.peek();
        if (f == null) {
            return;
        }
        pendingLocals.add(new PendingLocal(type, name, offset, init));
        localScopeEnd.add(text.length());
        f.localIdx.add(new int[] {pendingLocals.size() - 1});
    }

    private void localDeclaration(int i) {
        int j = i;
        while (isKeyword(j, "final") || (j < n && t.get(j).type() == TokenType.ANNOTATION)) {
            j++;
        }
        if (isKeyword(j, "return") || isKeyword(j, "new") || isKeyword(j, "throw")) {
            return;
        }
        int[] end = new int[1];
        String type = parseType(j, end);
        if (type == null) {
            return;
        }
        int k = end[0];
        while (isName(k)) {
            String after = tx(k + 1);
            if (!LOCAL_TERMINATORS.contains(after) && !after.equals("[")) {
                return;
            }
            String init = null;
            int next = k + 1;
            while (is(next, "[") && is(next + 1, "]")) {
                next += 2;
            }
            if (is(next, "=")) {
                int stop = skipExpression(next + 1);
                int from = next + 1 < n ? t.get(next + 1).start() : text.length();
                int to = stop < n ? t.get(stop).start() : text.length();
                init = from < to ? text.substring(from, to).strip() : null;
                next = stop;
            }
            addLocal(type, tx(k), t.get(k).start(), init);
            if (is(next, ",") && !is(i - 1, "(")) {
                k = next + 1;
                continue;
            }
            return;
        }
    }

    private void patternVariable(int i) {
        int[] end = new int[1];
        String type = parseType(i + 1, end);
        if (type != null && isName(end[0])) {
            addLocal(type, tx(end[0]), t.get(end[0]).start(), null);
        }
    }

    /** Lambda parameters are visible until the end of the lambda expression only. */
    private void addLambdaParam(String type, String name, int offset, int scopeEnd) {
        pendingLocals.add(new PendingLocal(type, name, offset, null));
        localScopeEnd.add(scopeEnd);
    }

    private void lambdaParams(int arrow) {
        int stop = skipExpression(arrow + 2);
        int scopeEnd = stop < n ? t.get(stop).start() : text.length();
        int j = arrow - 1;
        if (isName(j) && !is(j - 1, ".")) {
            addLambdaParam(null, tx(j), t.get(j).start(), scopeEnd);
            return;
        }
        if (is(j, ")")) {
            int depth = 0;
            for (int k = j; k >= 0; k--) {
                if (is(k, ")")) {
                    depth++;
                } else if (is(k, "(")) {
                    depth--;
                    if (depth == 0) {
                        for (int m = k + 1; m < j; m++) {
                            if (isName(m) && (is(m + 1, ",") || is(m + 1, ")"))) {
                                String type = m - 1 > k && !is(m - 1, ",") ? tx(m - 1) : null;
                                addLambdaParam(type, tx(m), t.get(m).start(), scopeEnd);
                            }
                        }
                        return;
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ result

    private JavaSourceModel build() {
        List<JavaSourceModel.TypeInfo> out = new ArrayList<>();
        for (TypeBuilder b : types) {
            out.add(new JavaSourceModel.TypeInfo(b.name, b.kind, b.outer, b.offset, b.bodyStart,
                    b.bodyEnd < 0 ? text.length() : b.bodyEnd, b.superclass, List.copyOf(b.interfaces),
                    List.copyOf(b.fields), List.copyOf(b.methods), b.isStatic));
        }
        List<JavaSourceModel.LocalVar> locals = new ArrayList<>();
        for (int i = 0; i < pendingLocals.size(); i++) {
            PendingLocal p = pendingLocals.get(i);
            locals.add(new JavaSourceModel.LocalVar(p.type(), p.name(), p.offset(), localScopeEnd.get(i), p.init()));
        }
        return new JavaSourceModel(packageName, imports, out, locals, t);
    }
}
