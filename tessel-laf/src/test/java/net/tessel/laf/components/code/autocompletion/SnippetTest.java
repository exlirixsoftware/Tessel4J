package net.tessel.laf.components.code.autocompletion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/** Tests for {@link SnippetParser}, {@link SnippetFields} and {@link SnippetEngine}. */
class SnippetTest {

    private static String text(SnippetParser.ParsedSnippet p, SnippetParser.Placeholder ph) {
        return p.text().substring(ph.start(), ph.end());
    }

    @Test
    void tabStopsDefaultsAndFinalCaret() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("if (${1:cond}) {$2} $0");
        assertEquals("if (cond) {} ", p.text());
        assertEquals(3, p.placeholders().size());
        assertEquals("cond", text(p, p.placeholders().get(0)));
        SnippetParser.Placeholder last = p.placeholders().get(2);
        assertEquals(0, last.index());
        assertEquals(p.text().length(), last.start());
    }

    @Test
    void finalCaretDefaultsToTheEnd() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("foo($1)");
        assertEquals(0, p.placeholders().get(p.placeholders().size() - 1).index());
        assertEquals("foo()".length(), p.placeholders().get(p.placeholders().size() - 1).start());
        assertTrue(p.hasTabStops());
        assertFalse(SnippetParser.parse("plain").hasTabStops());
    }

    @Test
    void linkedPlaceholdersShareTheDefault() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("for (int ${1:i} = 0; $1 < n; $1++)");
        assertEquals("for (int i = 0; i < n; i++)", p.text());
        assertEquals(3, p.placeholders().stream().filter(x -> x.index() == 1).count());
    }

    @Test
    void choicesUseTheFirstAsDefault() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("${1|public,private|} void f()");
        assertEquals("public void f()", p.text());
        assertEquals(List.of("public", "private"), p.placeholders().get(0).choices());
    }

    @Test
    void escapesAreLiteral() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("cost: \\$5 \\} ${1:a\\}b}");
        assertEquals("cost: $5 } a}b", p.text());
        assertEquals("a}b", text(p, p.placeholders().get(0)));
    }

    @Test
    void nestedPlaceholders() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("${1:new ${2:Type}()}");
        assertEquals("new Type()", p.text());
        SnippetParser.Placeholder inner = p.placeholders().stream().filter(x -> x.index() == 2).findFirst().orElseThrow();
        assertEquals("Type", text(p, inner));
    }

    @Test
    void reindentsToTheInsertionLine() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("if (x) {\n\t$0\n}", "    ", "  ");
        assertEquals("if (x) {\n      \n    }", p.text());
        assertEquals("if (x) {\n      ".length(), p.placeholders().get(0).start());
    }

    @Test
    void navigationVisitsTabStopsInOrderThenZero() {
        SnippetParser.ParsedSnippet p = SnippetParser.parse("${2:b} ${1:a} $0");
        SnippetFields f = new SnippetFields(p, 100);
        assertEquals(1, f.currentIndex());
        assertEquals(102, f.primary().start());
        assertTrue(f.next());
        assertEquals(2, f.currentIndex());
        assertEquals(100, f.primary().start());
        assertTrue(f.next());
        assertTrue(f.atEnd());
        assertFalse(f.next());
        assertTrue(f.previous());
        assertEquals(2, f.currentIndex());
    }

    @Test
    void editsInsideTheFieldGrowItAndShiftLaterFields() {
        SnippetFields f = new SnippetFields(SnippetParser.parse("${1:ab} ${2:cd}"), 0);
        assertTrue(f.inserted(1, 3)); // typed inside $1
        assertEquals(0, f.primary().start());
        assertEquals(5, f.primary().end());
        SnippetFields.Range second = f.all().stream().filter(r -> r.index() == 2).findFirst().orElseThrow();
        assertEquals(6, second.start());
        assertTrue(f.removed(0, 5)); // replaced the whole field
        assertEquals(0, f.primary().end());
        assertTrue(f.inserted(0, 2)); // typing into the empty field
        assertEquals(2, f.primary().end());
        assertFalse(f.inserted(10, 1), "an edit outside the current field ends the session");
    }

    @Test
    void mirrorsOfTheCurrentGroup() {
        SnippetFields f = new SnippetFields(SnippetParser.parse("${1:i} = $1 + $1"), 0);
        assertEquals(2, f.mirrors().size());
    }

    @Test
    void javaBuiltInsAndPropertiesFiles() {
        List<String> prefixes = SnippetEngine.javaBuiltIns().stream().map(SnippetEngine.Snippet::prefix).toList();
        assertTrue(prefixes.containsAll(List.of("main", "sout", "fori", "foreach", "if", "ifelse", "while", "try",
                "trycatch", "switch", "class", "record", "interface", "lambda", "method", "getter", "setter", "test")));
        for (SnippetEngine.Snippet s : SnippetEngine.javaBuiltIns()) {
            SnippetParser.parse(s.body()); // every built-in parses
        }
        SnippetEngine e = new SnippetEngine();
        Properties p = new Properties();
        p.setProperty("log.prefix", "log");
        p.setProperty("log.body", "LOG.info(\"$1\");");
        p.setProperty("log.description", "log a message");
        assertEquals(1, e.addAll("Java", p));
        assertTrue(e.snippets("Java").stream().anyMatch(s -> s.prefix().equals("log")));
    }
}
