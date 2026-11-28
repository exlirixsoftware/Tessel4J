package net.tessel.laf.components.code.autocompletion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import javax.swing.text.BadLocationException;
import javax.swing.text.PlainDocument;
import org.junit.jupiter.api.Test;

/** Tests for the built-in providers that do not need a running editor. */
class ProvidersTest {

    private static final JavaAnalysis ANALYSIS = new JavaAnalysis(new JdkIndex(null));

    private static CompletionContext ctx(String withCaret) {
        int caret = withCaret.indexOf('|');
        String text = withCaret.replace("|", "");
        CompletionContext.TriggerKind kind = caret > 0 && text.charAt(caret - 1) == '.'
                ? CompletionContext.TriggerKind.TRIGGER_CHARACTER : CompletionContext.TriggerKind.INVOKED;
        return CompletionContext.of(text, caret, "Java", kind);
    }

    private static List<String> labels(CompletionProvider p, String withCaret) {
        return p.complete(ctx(withCaret), new CancellationToken()).join().stream().map(CompletionItem::label).toList();
    }

    @Test
    void keywordsDependOnPosition() {
        KeywordProvider k = new KeywordProvider(ANALYSIS);
        assertTrue(labels(k, "|").contains("package"));
        assertTrue(labels(k, "class A { | }").contains("private"));
        List<String> stmt = labels(k, "class A { void f() { | } }");
        assertTrue(stmt.containsAll(List.of("return", "if", "int")));
        assertFalse(stmt.contains("case"));
        assertTrue(labels(k, "class A { void f(int x) { switch (x) { | } } }").containsAll(List.of("case", "default")));
        assertEquals(List.of("extends", "implements"), labels(k, "class A |"));
        assertEquals(List.of("implements"), labels(k, "class A extends B |"));
        assertEquals(List.of("extends"), labels(k, "interface A |"));
        assertTrue(labels(k, "class A { void f() { int x = | } }").containsAll(List.of("new", "null", "true")));
    }

    @Test
    void localSymbolsInScope() {
        LocalSymbolProvider p = new LocalSymbolProvider(ANALYSIS);
        List<String> l = labels(p, "class A { int field; void m() {} void f(int arg) { int local = 1; | } }");
        assertTrue(l.containsAll(List.of("local", "arg", "field", "m", "f", "A")), l.toString());
    }

    @Test
    void membersAfterDotWithWordFallback() throws BadLocationException {
        DocumentWordProvider words = new DocumentWordProvider();
        PlainDocument doc = new PlainDocument();
        doc.insertString(0, "class A { void f() { mystery.| } } mysteryWord", null);
        words.attach(doc);
        MemberProvider p = new MemberProvider(ANALYSIS, words);
        List<String> l = labels(p, "class A { void f() { String s = \"\"; s.| } }");
        assertTrue(l.containsAll(List.of("length", "substring", "isEmpty")), l.toString());
        List<CompletionItem> unknown = p.complete(ctx("class A { void f() { mystery.| } } mysteryWord"),
                new CancellationToken()).join();
        assertTrue(unknown.stream().allMatch(i -> i.detail().startsWith("type not resolved")));
        assertTrue(unknown.stream().anyMatch(i -> i.label().equals("mysteryWord")));
    }

    @Test
    void documentWordsAreIndexedIncrementally() throws BadLocationException {
        DocumentWordProvider w = new DocumentWordProvider();
        PlainDocument doc = new PlainDocument();
        doc.insertString(0, "alpha beta\ngamma alpha\n", null);
        w.attach(doc);
        assertEquals(2, w.count("alpha"));
        doc.insertString(doc.getLength(), "delta\n", null);
        assertEquals(1, w.count("delta"));
        doc.remove(0, "alpha beta\n".length());
        assertEquals(1, w.count("alpha"));
        assertEquals(0, w.count("beta"));
        doc.insertString(0, "x", null); // edit inside a line: "xgamma"
        assertEquals(0, w.count("gamma"));
        assertEquals(1, w.count("xgamma"));
    }

    @Test
    void wordBeingTypedIsExcluded() throws BadLocationException {
        DocumentWordProvider w = new DocumentWordProvider();
        PlainDocument doc = new PlainDocument();
        doc.insertString(0, "counter count", null);
        w.attach(doc);
        List<String> l = w.complete(CompletionContext.of("counter count", 13, "Java",
                CompletionContext.TriggerKind.TYPING), new CancellationToken()).join().stream().map(CompletionItem::label).toList();
        assertEquals(List.of("counter"), l);
    }

    @Test
    void snippetsCarryTheirImport() {
        SnippetProvider p = new SnippetProvider(new SnippetEngine());
        CompletionItem test = p.complete(ctx("class A { | }"), new CancellationToken()).join().stream()
                .filter(i -> i.label().equals("test")).findFirst().orElseThrow();
        assertEquals("org.junit.jupiter.api.Test", test.importClass());
        assertEquals(CompletionItem.InsertFormat.SNIPPET, test.insertFormat());
    }
}
