package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Java keywords, chosen for the syntactic position: top level, class body, statement,
 * expression, class header ({@code extends}/{@code implements}) and switch blocks
 * ({@code case}/{@code default}); primitive types where a type can appear.
 */
public final class KeywordProvider implements CompletionProvider {

    private static final List<String> PRIMITIVES = List.of("int", "long", "boolean", "double", "float", "char",
            "byte", "short");
    private static final List<String> TOP = List.of("package", "import", "public", "abstract", "final", "sealed",
            "non-sealed", "class", "interface", "enum", "record");
    private static final List<String> CLASS_BODY = List.of("public", "private", "protected", "static", "final",
            "abstract", "synchronized", "native", "transient", "volatile", "default", "strictfp", "sealed",
            "non-sealed", "class", "interface", "enum", "record", "void");
    private static final List<String> STATEMENT = List.of("if", "else", "for", "while", "do", "switch", "try",
            "catch", "finally", "throw", "return", "break", "continue", "yield", "new", "final", "var", "this",
            "super", "null", "true", "false", "assert", "synchronized", "class", "record");
    private static final List<String> EXPRESSION = List.of("new", "this", "super", "null", "true", "false",
            "switch", "instanceof");
    private static final Set<String> EXPRESSION_AFTER = Set.of("=", "(", ",", "return", "?", ":", "+", "-", "*",
            "/", "!", "&", "|", "<", ">", "[", "%", "^", "yield", "throw");

    private final JavaAnalysis analysis;

    /**
     * Creates the provider.
     *
     * @param analysis shared parse cache
     */
    public KeywordProvider(JavaAnalysis analysis) {
        this.analysis = analysis;
    }

    @Override
    public String id() {
        return "java-keywords";
    }

    @Override
    public int priority() {
        return 20;
    }

    @Override
    public Set<String> languages() {
        return Set.of("Java");
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return !ctx.afterDot() && !ctx.afterAt() && !ctx.insideStringOrComment();
    }

    /** Syntactic positions that select the keyword set. */
    enum Position { TOP, CLASS_BODY, STATEMENT, EXPRESSION, CLASS_HEADER, SWITCH }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        JavaSourceModel model = analysis.model(ctx.text());
        Set<String> words = new LinkedHashSet<>();
        switch (position(model, ctx.prefixStart())) {
            case CLASS_HEADER -> words.addAll(List.of(classHeader(model, ctx.prefixStart()).orElse("extends").split(",")));
            case SWITCH -> {
                words.add("case");
                words.add("default");
                words.addAll(STATEMENT);
                words.addAll(PRIMITIVES);
            }
            case EXPRESSION -> {
                words.addAll(EXPRESSION);
                words.addAll(PRIMITIVES);
            }
            case STATEMENT -> {
                words.addAll(STATEMENT);
                words.addAll(PRIMITIVES);
            }
            case CLASS_BODY -> {
                words.addAll(CLASS_BODY);
                words.addAll(PRIMITIVES);
            }
            default -> words.addAll(TOP);
        }
        List<CompletionItem> out = new ArrayList<>();
        for (String w : words) {
            out.add(CompletionItem.builder(w, CompletionItem.Kind.KEYWORD)
                    .detail(PRIMITIVES.contains(w) || w.equals("void") ? "type" : "keyword")
                    .build());
        }
        return CompletableFuture.completedFuture(out);
    }

    /**
     * Determines the syntactic position at an offset.
     *
     * @param model the parsed file
     * @param pos   offset (start of the typed prefix)
     * @return the position
     */
    static Position position(JavaSourceModel model, int pos) {
        List<JavaSourceModel.Tok> toks = model.tokens();
        int idx = model.tokenIndexBefore(pos);
        String prev = idx >= 0 ? toks.get(idx).text() : "";
        if (classHeader(model, pos).isPresent()) {
            return Position.CLASS_HEADER;
        }
        Optional<JavaSourceModel.TypeInfo> type = model.typeAt(pos);
        int brace = innermostOpenBrace(toks, idx);
        boolean inMethod = model.methodAt(pos).isPresent()
                || type.isPresent() && brace >= 0 && toks.get(brace).start() != type.get().bodyStart();
        if (inMethod) {
            if (EXPRESSION_AFTER.contains(prev) && !prev.equals(">")) {
                return Position.EXPRESSION;
            }
            return insideSwitch(toks, idx) ? Position.SWITCH : Position.STATEMENT;
        }
        if (type.isPresent()) {
            return prev.equals("=") ? Position.EXPRESSION : Position.CLASS_BODY;
        }
        return Position.TOP;
    }

    /** "class Foo |", "class Foo extends Bar |", "interface Foo |": the keywords allowed next. */
    static Optional<String> classHeader(JavaSourceModel model, int pos) {
        List<JavaSourceModel.Tok> toks = model.tokens();
        int i = model.tokenIndexBefore(pos);
        String kind = null;
        boolean extended = false;
        boolean implemented = false;
        for (int k = i; k >= 0 && k > i - 40; k--) {
            String x = toks.get(k).text();
            if (x.equals("{") || x.equals("}") || x.equals(";") || x.equals("=") || x.equals("(")) {
                return Optional.empty();
            }
            if (x.equals("extends")) {
                extended = true;
            } else if (x.equals("implements")) {
                implemented = true;
            } else if (x.equals("class") || x.equals("interface") || x.equals("enum") || x.equals("record")) {
                if (k > 0 && toks.get(k - 1).text().equals(".")) {
                    return Optional.empty();
                }
                kind = x;
                break;
            }
        }
        if (kind == null || i < 0) {
            return Optional.empty();
        }
        String prevText = toks.get(i).text();
        if (prevText.equals("extends") || prevText.equals("implements") || prevText.equals(",")) {
            return Optional.empty(); // a type name is expected, not a keyword
        }
        return switch (kind) {
            case "interface" -> extended ? Optional.empty() : Optional.of("extends");
            case "enum", "record" -> implemented ? Optional.empty() : Optional.of("implements");
            default -> implemented ? Optional.empty()
                    : extended ? Optional.of("implements") : Optional.of("extends,implements");
        };
    }

    /** Index of the innermost unclosed '{' at or before token {@code idx}, or -1. */
    private static int innermostOpenBrace(List<JavaSourceModel.Tok> toks, int idx) {
        int depth = 0;
        for (int k = idx; k >= 0; k--) {
            String x = toks.get(k).text();
            if (x.equals("}")) {
                depth++;
            } else if (x.equals("{")) {
                if (depth == 0) {
                    return k;
                }
                depth--;
            }
        }
        return -1;
    }

    /** Whether the innermost open '{' before token {@code idx} belongs to a switch. */
    private static boolean insideSwitch(List<JavaSourceModel.Tok> toks, int idx) {
        int depth = 0;
        for (int k = idx; k >= 0; k--) {
            String x = toks.get(k).text();
            if (x.equals("}")) {
                depth++;
            } else if (x.equals("{")) {
                if (depth == 0) {
                    if (k > 0 && toks.get(k - 1).text().equals(")")) {
                        int parens = 0;
                        for (int j = k - 1; j >= 0; j--) {
                            String y = toks.get(j).text();
                            if (y.equals(")")) {
                                parens++;
                            } else if (y.equals("(")) {
                                parens--;
                                if (parens == 0) {
                                    return j > 0 && toks.get(j - 1).text().equals("switch");
                                }
                            }
                        }
                    }
                    return false;
                }
                depth--;
            }
        }
        return false;
    }
}
