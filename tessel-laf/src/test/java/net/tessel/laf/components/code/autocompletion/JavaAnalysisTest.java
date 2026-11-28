package net.tessel.laf.components.code.autocompletion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Tests for the lightweight Java analysis: {@link JavaSourceParser}, {@link JavaTypeResolver},
 * {@link ActiveParameter} and {@link ImportInserter}.
 */
class JavaAnalysisTest {

    /** A tiny stand-in for the JDK index. */
    private static final JavaTypeResolver.ClassIndex INDEX = new JavaTypeResolver.ClassIndex() {
        @Override
        public List<String> fqcnsForSimpleName(String simpleName) {
            return switch (simpleName) {
                case "Path" -> List.of("java.nio.file.Path");
                case "List" -> List.of("java.util.List", "java.awt.List");
                default -> List.of();
            };
        }

        @Override
        public boolean isClass(String fqcn) {
            return fqcn.equals("java.util.ArrayList") || fqcn.equals("java.util.List") || fqcn.equals("java.util.Map");
        }

        @Override
        public boolean isPackage(String pkg) {
            return pkg.equals("java") || pkg.equals("java.util");
        }
    };

    private static final String SRC = """
            package demo;
            import java.util.*;
            import java.nio.file.Path;
            public class Shop {
                private final List<String> names = new ArrayList<>();
                private Map<String, Integer> stock;
                static int COUNT;
                record Item(String name, int qty) { }
                enum Color { RED, GREEN }
                Item first() { return null; }
                public Shop(int size) { }
                void run(Path p, int limit) {
                    var sb = new StringBuilder();
                    var item = new Item("a", 1);
                    String s = "x";
                    for (String n : names) { int inner = 1; }
                    @@
                }
            }
            """;

    private static String at(String expr) {
        return SRC.replace("@@", expr + ".");
    }

    private static Optional<JavaTypeResolver.JavaType> resolve(String expr) {
        String text = at(expr);
        int dot = text.indexOf(expr + ".") + expr.length();
        return new JavaTypeResolver(JavaSourceParser.parse(text), INDEX).resolveReceiver(text, dot);
    }

    private static String typeOf(String expr) {
        return resolve(expr).map(t -> t.name() + (t.staticRef() ? " static" : "")).orElse("?");
    }

    // ------------------------------------------------------------------ symbol extraction

    @Test
    void extractsPackageImportsAndTypes() {
        JavaSourceModel m = JavaSourceParser.parse(SRC);
        assertEquals("demo", m.packageName());
        assertEquals(List.of("java.util.*", "java.nio.file.Path"), m.imports().stream().map(JavaSourceModel.Import::name).toList());
        assertEquals(List.of("Shop", "Item", "Color"), m.types().stream().map(JavaSourceModel.TypeInfo::name).toList());
        JavaSourceModel.TypeInfo shop = m.findType("Shop").orElseThrow();
        assertEquals(List.of("names", "stock", "COUNT"), shop.fields().stream().map(JavaSourceModel.FieldInfo::name).toList());
        assertTrue(shop.fields().get(2).isStatic());
        assertEquals("List<String>", shop.fields().get(0).type());
        assertEquals(List.of("first", "Shop", "run"), shop.methods().stream().map(JavaSourceModel.MethodInfo::name).toList());
        assertTrue(shop.methods().get(1).constructor());
        assertEquals(List.of("RED", "GREEN"),
                m.findType("Color").orElseThrow().fields().stream().map(JavaSourceModel.FieldInfo::name).toList());
        assertEquals(JavaSourceModel.TypeKind.RECORD, m.findType("Item").orElseThrow().kind());
    }

    @Test
    void localsAndParametersInScope() {
        String text = at("x");
        JavaSourceModel m = JavaSourceParser.parse(text);
        int caret = text.indexOf("x.");
        List<String> names = m.localsAt(caret).stream().map(JavaSourceModel.LocalVar::name).toList();
        assertTrue(names.containsAll(List.of("sb", "item", "s", "n", "p", "limit")), names.toString());
        assertFalse(names.contains("inner"), "declared in a closed block");
        assertEquals("run", m.methodAt(caret).orElseThrow().name());
    }

    @Test
    void toleratesUnfinishedCode() {
        JavaSourceModel m = JavaSourceParser.parse("class A { void f() { int x = 1; String y = \"");
        assertEquals(1, m.types().size());
        assertTrue(m.localsAt(m.tokens().get(m.tokens().size() - 1).end()).stream().anyMatch(v -> v.name().equals("x")));
    }

    // ------------------------------------------------------------------ type inference

    @Test
    void infersDeclaredAndVarTypes() {
        assertEquals("java.lang.StringBuilder", typeOf("sb"));
        assertEquals("java.util.List", typeOf("names"));
        assertEquals("java.util.Map", typeOf("stock"));
        assertEquals("java.lang.String", typeOf("s"));
        assertEquals("java.nio.file.Path", typeOf("p"));
        assertEquals("Item", typeOf("item"));
        assertEquals("int", typeOf("limit"));
        assertTrue(resolve("limit").orElseThrow().primitive(), "primitives have no members");
    }

    @Test
    void infersLiteralsThisCastsAndStatics() {
        assertEquals("java.lang.String", typeOf("\"text\""));
        assertEquals("Shop", typeOf("this"));
        assertEquals("java.lang.CharSequence", typeOf("((CharSequence) s)"));
        assertEquals("java.lang.Math static", typeOf("Math"));
        assertEquals("Shop static", typeOf("Shop"));
        assertEquals("java.util.Map$Entry static", typeOf("Map.Entry"));
    }

    @Test
    void infersCallChainsAndGenerics() {
        assertEquals("java.lang.String", typeOf("s.trim()"));
        assertEquals("java.lang.StringBuilder", typeOf("sb.append(1).reverse()"));
        assertEquals("java.lang.String", typeOf("names.get(0)"), "type argument substituted");
        assertEquals("java.lang.Integer", typeOf("stock.get(\"k\")"));
        assertEquals("Item", typeOf("first()"));
        assertEquals("java.lang.String", typeOf("item.name()"));
        assertEquals("java.util.ArrayList", typeOf("new ArrayList<String>()"));
        assertEquals("java.io.PrintStream", typeOf("System.out"));
        assertEquals("?", typeOf("unknownThing"));
    }

    @Test
    void packagesResolveToSubPackagesAndTypes() {
        JavaTypeResolver.JavaType t = resolve("java.util").orElseThrow();
        assertTrue(t.isPackage());
        assertEquals("java.util", t.name());
    }

    @Test
    void membersRespectStaticAccess() {
        String text = at("x");
        JavaTypeResolver r = new JavaTypeResolver(JavaSourceParser.parse(text), INDEX);
        List<String> statics = r.members(r.resolveTypeName("Math").orElseThrow()).stream()
                .map(JavaTypeResolver.Member::name).toList();
        assertTrue(statics.containsAll(List.of("max", "abs", "PI")));
        List<String> inst = r.members(r.resolveTypeName("String").orElseThrow().asInstance()).stream()
                .map(JavaTypeResolver.Member::name).toList();
        assertTrue(inst.containsAll(List.of("length", "substring", "trim")));
        assertFalse(inst.contains("valueOf"), "static methods are not offered on instances");
        JavaTypeResolver.Member substring = r.members(r.resolveTypeName("String").orElseThrow().asInstance()).stream()
                .filter(x -> x.name().equals("substring")).findFirst().orElseThrow();
        assertEquals(2, substring.overloads());
        List<String> local = r.members(new JavaTypeResolver.JavaType("Item", true, false, 0, false)).stream()
                .map(JavaTypeResolver.Member::name).toList();
        assertTrue(local.containsAll(List.of("name", "qty", "equals")));
    }

    // ------------------------------------------------------------------ active parameter

    private static ActiveParameter.Call call(String withCaret) {
        int caret = withCaret.indexOf('|');
        return ActiveParameter.find(withCaret.replace("|", ""), caret).orElse(null);
    }

    @Test
    void activeParameterCountsTopLevelCommasOnly() {
        assertEquals(0, call("foo(|").activeParameter());
        assertEquals(2, call("foo(a, b, |").activeParameter());
        assertEquals(1, call("foo(bar(1, 2), |").activeParameter(), "nested call commas ignored");
        assertEquals(2, call("foo(\"a,b\", 'c', |").activeParameter(), "commas in string and char literals ignored");
        assertEquals(1, call("foo(new int[] {1, 2}, |").activeParameter(), "array initializer commas ignored");
        assertEquals(1, call("foo(x -> { a(1, 2); }, |").activeParameter(), "lambda body commas ignored");
        assertEquals(0, call("foo(a /* , */|").activeParameter(), "comment commas ignored");
        assertEquals("bar", call("foo(1, bar(2, |").name(), "innermost call");
    }

    @Test
    void activeParameterRecognisesCallsOnly() {
        assertEquals(null, call("if (a, |"));
        assertEquals(null, call("foo(a); |"));
        assertEquals(null, call("foo(\"abc|"));
        ActiveParameter.Call ctor = call("new StringBuilder(|");
        assertTrue(ctor.constructor());
        assertEquals("StringBuilder", ctor.name());
        assertFalse(call("x.append(|").constructor());
    }

    @Test
    void signatureHelpForJdkMethodsAndConstructors() {
        JavaAnalysis analysis = new JavaAnalysis(new JdkIndex(null));
        JavaSignatureHelpProvider p = new JavaSignatureHelpProvider(analysis);
        String text = "class A { void f() { String s = \"\"; s.substring(1, ";
        SignatureHelp h = p.compute(text, text.length()).orElseThrow();
        assertEquals(1, h.activeParameter());
        assertEquals(2, h.signatures().get(h.activeSignature()).parameters().size());
        String ctor = "class A { void f() { new StringBuilder(";
        assertTrue(p.compute(ctor, ctor.length()).orElseThrow().signatures().size() >= 3);
    }

    // ------------------------------------------------------------------ imports

    private static String applyImport(String text, String fqcn) {
        return ImportInserter.importEdit(text, fqcn)
                .map(e -> text.substring(0, e.start()) + e.text() + text.substring(e.end()))
                .orElse(text);
    }

    @Test
    void importIsInsertedInSortedPosition() {
        String src = "package p;\n\nimport java.io.File;\nimport java.util.Map;\n\nclass A {}\n";
        assertEquals("package p;\n\nimport java.io.File;\nimport java.util.List;\nimport java.util.Map;\n\nclass A {}\n",
                applyImport(src, "java.util.List"));
        assertEquals("package p;\n\nimport java.io.File;\nimport java.util.Map;\nimport java.util.function.Function;\n\nclass A {}\n",
                applyImport(src, "java.util.function.Function"));
        assertEquals("package p;\n\nimport java.awt.Color;\nimport java.io.File;\nimport java.util.Map;\n\nclass A {}\n",
                applyImport(src, "java.awt.Color"));
    }

    @Test
    void importIsSkippedWhenNotNeeded() {
        String src = "package p;\nimport java.util.*;\nimport java.io.File;\nclass A {}\n";
        assertTrue(ImportInserter.importEdit(src, "java.util.List").isEmpty(), "wildcard covers it");
        assertTrue(ImportInserter.importEdit(src, "java.io.File").isEmpty(), "already imported");
        assertTrue(ImportInserter.importEdit(src, "java.lang.String").isEmpty(), "java.lang");
        assertTrue(ImportInserter.importEdit(src, "p.Other").isEmpty(), "same package");
        assertTrue(ImportInserter.importEdit(src, "org.other.File").isEmpty(), "name clash");
    }

    @Test
    void importWithoutExistingImports() {
        assertEquals("package p;\n\nimport java.util.List;\n\nclass A {}", applyImport("package p;\n\nclass A {}", "java.util.List"));
        assertEquals("import java.util.List;\n\nclass A {}", applyImport("class A {}", "java.util.List"));
    }
}
